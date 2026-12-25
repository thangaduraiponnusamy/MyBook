package com.mybook.app

import android.app.Application
import android.content.Context
import androidx.work.WorkManager
import com.mybook.app.data.AuthManager
import com.mybook.app.data.BookRepository
import com.mybook.app.data.Cloud
import com.mybook.app.data.LocalUploader
import com.mybook.app.data.MyBookDatabase
import com.mybook.app.data.Prefs
import com.mybook.app.data.ReminderNotifier
import com.mybook.app.data.Session
import com.mybook.app.data.backup.BackupManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class MyBookApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val prefs = Prefs(appContext)

    /** Null when the app was built without Firebase settings (see README). */
    val cloud: Cloud? = Cloud.create(appContext)
    val auth = AuthManager(appContext, cloud, appScope)

    // Old (pre-Firebase) phone data, only read to upload it once.
    private val database by lazy { MyBookDatabase.create(appContext) }

    /** Only used after sign-in, which needs Firebase. */
    val repository: BookRepository by lazy {
        BookRepository(
            context = appContext,
            cloud = cloud ?: error("Firebase is not set up in this app build"),
            authManager = auth,
            prefs = prefs,
            receiptsDir = File(appContext.filesDir, "receipts"),
        )
    }
    val uploader by lazy { LocalUploader(database, repository, prefs) }
    val backupManager by lazy { BackupManager(appContext, database, prefs) }
    val reminderNotifier = ReminderNotifier(appContext, prefs)

    init {
        WorkManager.getInstance(appContext).cancelUniqueWork("mybook-backup")
        reminderNotifier.schedule()
        appScope.launch {
            // A different login on this phone must not open the previous login's last book.
            auth.session.collect { if (it is Session.SignedOut) prefs.setActiveBook(null) }
        }
    }
}
