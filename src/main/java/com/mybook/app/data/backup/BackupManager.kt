package com.mybook.app.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.WorkManager
import com.mybook.app.data.MyBookDatabase
import com.mybook.app.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlin.system.exitProcess

/**
 * Reads an old MyBook backup zip (from the version before Firebase) into the phone database, so it can then be
 * uploaded to the cloud. The data itself now lives in Firestore, so there are no more backup files.
 */
class BackupManager(
    private val context: Context,
    private val db: MyBookDatabase,
    private val prefs: Prefs,
) {
    private val mutex = Mutex()
    private val dbFile get() = context.getDatabasePath(DB_NAME)
    private val receiptsDir get() = File(context.filesDir, "receipts")

    /** Stops the automatic backup job of the old version. */
    fun cancelOldSchedule() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    /** Replaces the local (not yet uploaded) data with the backup in [source]. Call [restartApp] afterwards. */
    suspend fun restore(source: Uri): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            val zipFile = File(context.cacheDir, "restore.zip")
            val staging = File(context.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
            try {
                val input = context.contentResolver.openInputStream(source) ?: throw IOException("Cannot open the backup file")
                input.use { src -> zipFile.outputStream().use { src.copyTo(it) } }
                unzipValidated(zipFile, staging)
                val restoredDb = File(staging, "db/$DB_NAME")
                if (!restoredDb.exists()) throw IOException("This is not a MyBook backup file")
                db.close()
                listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm")).forEach { it.delete() }
                restoredDb.copyTo(dbFile, overwrite = true)
                // Receipts of cloud entries are in the same folder, so only add files.
                File(staging, "receipts").takeIf { it.exists() }?.copyRecursively(receiptsDir, overwrite = true)
                prefs.clearUploaded()
                Unit
            } finally {
                staging.deleteRecursively()
                zipFile.delete()
            }
        }
    }

    fun restartApp() {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (intent != null) context.startActivity(intent)
        exitProcess(0)
    }

    // Only accepts the exact layout written by the old backup, which also blocks zip-slip paths.
    private fun unzipValidated(zipFile: File, target: File) {
        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                val name = entry.name
                val receiptName = name.removePrefix("receipts/")
                val allowed = !entry.isDirectory && !name.contains("..") && !name.contains('\\') &&
                    (name == "db/$DB_NAME" || (name.startsWith("receipts/") && receiptName.isNotEmpty() && '/' !in receiptName))
                if (!allowed) throw IOException("This is not a MyBook backup file")
                val out = File(target, name)
                out.parentFile?.mkdirs()
                out.outputStream().use { zip.copyTo(it) }
            }
        }
    }

    private companion object {
        const val DB_NAME = "mybook.db"
        const val WORK_NAME = "mybook-backup"
    }
}
