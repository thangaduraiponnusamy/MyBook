package com.mybook.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings of this phone only. Book settings (e.g. reminder days) are in Firestore. */
class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("mybook_prefs", Context.MODE_PRIVATE)

    // Excluded from Android backup (see res/xml).
    private val device = context.getSharedPreferences("mybook_device", Context.MODE_PRIVATE)

    private val _activeBookId = MutableStateFlow(prefs.getString(KEY_ACTIVE_BOOK, null))
    val activeBookId: StateFlow<String?> = _activeBookId.asStateFlow()

    private val _notifyHour = MutableStateFlow(prefs.getInt(KEY_NOTIFY_HOUR, 9))
    val notifyHour: StateFlow<Int> = _notifyHour.asStateFlow()

    /** Local (pre-Firebase) books already uploaded to the cloud. */
    val uploadedBooks: Set<String> get() = device.getStringSet(KEY_UPLOADED, emptySet()).orEmpty()

    fun setNotifyHour(hour: Int) {
        prefs.edit().putInt(KEY_NOTIFY_HOUR, hour).apply()
        _notifyHour.value = hour
    }

    fun setActiveBook(id: String?) {
        prefs.edit().putString(KEY_ACTIVE_BOOK, id).apply()
        _activeBookId.value = id
    }

    fun markUploaded(bookId: String) {
        device.edit().putStringSet(KEY_UPLOADED, uploadedBooks + bookId).apply()
    }

    // commit() because the app restarts right after a restore of an old backup file.
    fun clearUploaded() {
        device.edit().remove(KEY_UPLOADED).commit()
    }

    private companion object {
        const val KEY_ACTIVE_BOOK = "active_book"
        const val KEY_NOTIFY_HOUR = "notify_hour"
        const val KEY_UPLOADED = "uploaded_books"
    }
}
