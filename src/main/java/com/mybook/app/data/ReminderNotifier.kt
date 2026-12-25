package com.mybook.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mybook.app.MyBookApp
import com.mybook.app.R
import com.mybook.app.domain.Money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** Posts one phone notification per reminder that needs attention, once a day at the admin-set hour. */
class ReminderNotifier(private val context: Context, private val prefs: Prefs) {

    /** [replace] = true after the hour changed, so the next run moves to the new time. */
    fun schedule(replace: Boolean = false) {
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(prefs.notifyHour.value, 0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
            .build()
        val policy = if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, policy, request)
    }

    @SuppressLint("MissingPermission") // checked in canNotify()
    suspend fun notifyDue(repository: BookRepository) {
        if (!canNotify()) return
        val today = LocalDate.now()
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val manager = NotificationManagerCompat.from(context)
        repository.listMyBooks().forEach { cloudBook ->
            val book = cloudBook.book
            val due = repository.listReminders(book.id).filter { it.needsAttention(today) }
            if (due.isEmpty()) return@forEach
            createChannel()
            val categories = repository.listCategories(book.id).associateBy { it.id }
            due.forEach { reminder ->
                val category = categories[reminder.categoryId]
                val renewal = category?.kind == CategoryKind.REMINDER
                val amount = if (reminder.amountMinor > 0) " · ${Money.format(reminder.amountMinor)}" else ""
                val text = "${dueText(reminder.dueDate, today, renewal)}$amount · ${book.name}"
                val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_monochrome)
                    .setContentTitle("${category?.emoji.orEmpty()} ${reminder.title}".trim())
                    .setContentText(text)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
                if (canNotify()) manager.notify(reminder.id.hashCode(), notification)
            }
        }
    }

    private fun canNotify(): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Payments, renewals and expiry dates" }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "reminders"
        private const val WORK_NAME = "mybook-reminders"
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy")

        /** "Expires in 12 days (5 Jan 2027)", "Due today", "Expired 3 days ago (...)". */
        fun dueText(date: LocalDate, today: LocalDate, renewal: Boolean): String {
            val days = ChronoUnit.DAYS.between(today, date)
            val verb = if (renewal) "Expires" else "Due"
            val past = if (renewal) "Expired" else "Overdue"
            val day = if (kotlin.math.abs(days) == 1L) "day" else "days"
            return when {
                days == 0L -> "$verb today"
                days > 0 -> "$verb in $days $day (${date.format(DATE)})"
                else -> "$past ${-days} $day ago (${date.format(DATE)})"
            }
        }
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as MyBookApp).container
        // Wait until the saved sign-in is loaded; nothing to do when signed out or Firebase is not set up.
        val session = withTimeoutOrNull(30_000) { container.auth.session.first { it !is Session.Loading } }
        if (session !is Session.Ready) return Result.success()
        return try {
            container.reminderNotifier.notifyDue(container.repository)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
