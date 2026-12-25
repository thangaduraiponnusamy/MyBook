package com.mybook.app.data

import kotlinx.coroutines.flow.first

/**
 * One-time move of the data saved on this phone (before the Firebase version) into the cloud.
 * Uses the same ids, so uploading again only updates; uploaded books are remembered in [Prefs].
 */
class LocalUploader(private val db: MyBookDatabase, private val repository: BookRepository, private val prefs: Prefs) {

    data class LocalBook(val book: BookEntity, val entries: Int, val uploaded: Boolean)

    suspend fun localBooks(): List<LocalBook> {
        val uploaded = prefs.uploadedBooks
        return db.bookDao().observeAll().first().map { book ->
            LocalBook(book, db.expenseDao().list(book.id).size, book.id in uploaded)
        }
    }

    /** Uploads every local book that is not uploaded yet. Returns the number of books uploaded. */
    suspend fun uploadAll(): Int {
        val categories = db.categoryDao().list()
        val reminders = db.reminderDao().listAll()
        var count = 0
        localBooks().filterNot { it.uploaded }.forEach { local ->
            val id = local.book.id
            repository.uploadLocalBook(
                book = local.book,
                people = db.memberDao().list(id),
                categories = categories,
                expenses = db.expenseDao().list(id),
                reminders = reminders.filter { it.bookId == id },
            )
            prefs.markUploaded(id)
            count++
        }
        return count
    }
}
