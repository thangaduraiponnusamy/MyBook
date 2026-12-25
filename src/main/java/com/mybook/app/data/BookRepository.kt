package com.mybook.app.data

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.WriteBatch
import com.mybook.app.domain.CsvExporter
import com.mybook.app.domain.DefaultCategories
import com.mybook.app.domain.MAX_NAME
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * All data operations on Firebase Firestore (same database as the web app). Firestore keeps an offline copy on
 * the phone: reads work offline and writes are synced when the phone is online again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookRepository(
    private val context: Context,
    private val cloud: Cloud,
    private val authManager: AuthManager,
    private val prefs: Prefs,
    private val receiptsDir: File,
) {
    private val db: FirebaseFirestore get() = cloud.db
    private val session: Session.Ready get() = authManager.ready ?: error("Please sign in again")
    private val books get() = db.collection("books")
    private fun bookRef(id: String) = books.document(id)
    private fun sub(bookId: String, name: String) = bookRef(id = bookId).collection(name)

    val isMaster: Boolean get() = authManager.ready?.master == true

    // ---------- observe ----------

    /** Books of the signed-in login (all books for the master); follows sign-in changes. */
    fun observeCloudBooks(): Flow<List<CloudBook>> = authManager.session
        .map { it as? Session.Ready }
        .distinctUntilChanged { a, b -> a?.uid == b?.uid }
        .flatMapLatest { ready ->
            when {
                ready == null -> flowOf(emptyList())
                ready.master -> books.listen { it.toBooks() }
                else -> books.whereArrayContains("memberIds", ready.uid).listen { it.toBooks() }
            }
        }

    fun observeBooks(): Flow<List<BookEntity>> = observeCloudBooks().map { list -> list.map { it.book } }

    fun observeCloudBook(id: String): Flow<CloudBook?> = callbackFlow {
        val registration = bookRef(id).addSnapshotListener { snap, error ->
            // Deleted books or removed access come back as an error: treat as "no book".
            trySend(if (error != null || snap == null || !snap.exists()) null else CloudMapping.book(snap.id, snap.data.orEmpty()))
        }
        awaitClose { registration.remove() }
    }

    fun observeBook(id: String): Flow<BookEntity?> = observeCloudBook(id).map { it?.book }

    fun observeMembers(bookId: String): Flow<List<MemberEntity>> = observeCloudBook(bookId).map { it?.people.orEmpty() }

    fun observeRole(bookId: String): Flow<BookRole> = observeCloudBook(bookId).map { roleOf(it) }

    fun observeCategories(bookId: String): Flow<List<CategoryEntity>> = sub(bookId, "categories").listen { snap ->
        snap.documents.map { CloudMapping.category(it.id, it.data.orEmpty()) }.sortedWith(categoryOrder)
    }

    fun observeExpenses(bookId: String): Flow<List<ExpenseEntity>> = sub(bookId, "entries").listen { snap ->
        snap.documents.map { CloudMapping.expense(bookId, it.id, it.data.orEmpty(), receiptsDir) }
            .sortedWith(compareByDescending<ExpenseEntity> { it.date }.thenByDescending { it.createdAt })
    }

    fun observeReminders(bookId: String): Flow<List<ReminderEntity>> = sub(bookId, "reminders").listen { snap ->
        snap.documents.map { CloudMapping.reminder(bookId, it.id, it.data.orEmpty()) }.sortedBy { it.dueDate }
    }

    // ---------- read once ----------

    suspend fun getCloudBook(id: String): CloudBook? = try {
        bookRef(id).get().await().takeIf { it.exists() }?.let { CloudMapping.book(it.id, it.data.orEmpty()) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    suspend fun getBook(id: String): BookEntity? = getCloudBook(id)?.book

    suspend fun listMyBooks(): List<CloudBook> {
        val ready = authManager.ready ?: return emptyList()
        val query: Query = if (ready.master) books else books.whereArrayContains("memberIds", ready.uid)
        return read { query.get().await() }.toBooks()
    }

    suspend fun listMembers(bookId: String): List<MemberEntity> = getCloudBook(bookId)?.people.orEmpty()

    suspend fun listCategories(bookId: String): List<CategoryEntity> =
        read { sub(bookId, "categories").get().await() }.documents
            .map { CloudMapping.category(it.id, it.data.orEmpty()) }.sortedWith(categoryOrder)

    suspend fun getExpense(bookId: String, id: String): ExpenseEntity? =
        read { sub(bookId, "entries").document(id).get().await() }
            .takeIf { it.exists() }?.let { CloudMapping.expense(bookId, it.id, it.data.orEmpty(), receiptsDir) }

    suspend fun listReminders(bookId: String): List<ReminderEntity> =
        read { sub(bookId, "reminders").get().await() }.documents.map { CloudMapping.reminder(bookId, it.id, it.data.orEmpty()) }

    private suspend fun listExpenses(bookId: String): List<ExpenseEntity> =
        read { sub(bookId, "entries").get().await() }.documents
            .map { CloudMapping.expense(bookId, it.id, it.data.orEmpty(), receiptsDir) }.sortedBy { it.date }

    fun roleOf(book: CloudBook?): BookRole {
        val ready = authManager.ready ?: return BookRole.NONE
        return book?.roleOf(ready.uid, ready.master) ?: if (ready.master) BookRole.MASTER else BookRole.NONE
    }

    // ---------- books (create / rename / delete = master) ----------

    suspend fun createBook(name: String, memberNames: List<String>) {
        require(isMaster) { "Only the master (admin2) can create books" }
        val clean = name.trim().take(60)
        requireUniqueBookName(null, clean)
        val ref = books.document()
        val people = memberNames.map { MemberEntity(UUID.randomUUID().toString(), ref.id, it) }
        commitBatches(
            listOf<(WriteBatch) -> Unit> { batch ->
                batch.set(
                    ref,
                    mapOf(
                        "name" to clean,
                        "members" to emptyMap<String, Any>(),
                        "memberIds" to emptyList<String>(),
                        "people" to CloudMapping.peopleData(people),
                        "settings" to mapOf("reminderDaysBefore" to CloudMapping.DEFAULT_DAYS_BEFORE),
                        "createdAt" to FieldValue.serverTimestamp(),
                    ),
                )
            } + DefaultCategories.all().map { c -> { batch: WriteBatch -> batch.set(sub(ref.id, "categories").document(c.id), CloudMapping.categoryData(c)) } },
        )
        prefs.setActiveBook(ref.id)
    }

    /** Renames a book; names must be unique so books are easy to tell apart. */
    suspend fun renameBook(id: String, name: String) {
        val clean = name.trim().take(60)
        require(clean.isNotEmpty()) { "Enter a book name" }
        require(isMaster) { "Only the master (admin2) can rename books" }
        requireUniqueBookName(id, clean)
        bookRef(id).update("name", clean).commit()
    }

    private suspend fun requireUniqueBookName(id: String?, name: String) {
        require(name.isNotEmpty()) { "Enter a book name" }
        val others = listMyBooks().filter { it.book.id != id }
        require(others.none { it.book.name.equals(name, ignoreCase = true) }) { "A book named $name already exists" }
    }

    suspend fun deleteBook(id: String) {
        require(isMaster) { "Only the master (admin2) can delete books" }
        val receipts = listExpenses(id).mapNotNull { it.receiptPath }
        for (name in listOf("entries", "reminders", "categories")) {
            val refs = read { sub(id, name).get().await() }.documents.map { it.reference }
            commitBatches(refs.map { ref -> { batch: WriteBatch -> batch.delete(ref) } })
        }
        bookRef(id).delete().commit()
        deleteFiles(receipts)
        if (prefs.activeBookId.value == id) prefs.setActiveBook(null)
    }

    // ---------- people (names used for splitting; book admin) ----------

    suspend fun addMember(bookId: String, name: String) {
        val book = getCloudBook(bookId) ?: error("Book not found")
        require(book.people.none { it.name.equals(name, ignoreCase = true) }) { "$name is already a member" }
        val people = book.people + MemberEntity(UUID.randomUUID().toString(), bookId, name)
        bookRef(bookId).update("people", CloudMapping.peopleData(people)).commit()
    }

    suspend fun removeMember(member: MemberEntity) {
        val entries = sub(member.bookId, "entries")
        val used = !read { entries.whereEqualTo("paidBy", member.id).limit(1).get().await() }.isEmpty ||
            !read { entries.whereArrayContains("splitWith", member.id).limit(1).get().await() }.isEmpty
        require(!used) { "${member.name} has entries in this book and can't be removed" }
        val book = getCloudBook(member.bookId) ?: error("Book not found")
        bookRef(member.bookId).update("people", CloudMapping.peopleData(book.people.filter { it.id != member.id })).commit()
    }

    // ---------- logins with access (book admin) ----------

    /**
     * Gives [login] access to the book. Creates the account first when it does not exist yet and a
     * [tempPassword] is given (the user must change it at first login).
     */
    suspend fun addBookMember(bookId: String, login: String, name: String, tempPassword: String, role: String): String {
        val email = Login.toEmail(login)
        var account = authManager.findLogin(login)
        var created = false
        if (account == null) {
            require(name.isNotBlank() && tempPassword.length >= 8) {
                "No account for this login yet. Enter a name and a temporary password (min 8) to create it."
            }
            val uid = authManager.createAccount(login, name, tempPassword)
            account = uid to name.trim().take(60)
            created = true
        }
        val book = getCloudBook(bookId) ?: error("Book not found")
        require(book.members.none { it.uid == account.first }) { "Already a member of this book" }
        saveBookMembers(bookId, book.members + BookMember(account.first, account.second, Login.display(email), role))
        return if (created) "Account created. Share the temporary password; it must be changed at first login." else "Member added"
    }

    suspend fun setBookMemberRole(bookId: String, uid: String, role: String) {
        val book = getCloudBook(bookId) ?: error("Book not found")
        saveBookMembers(bookId, book.members.map { if (it.uid == uid) it.copy(role = role) else it })
    }

    suspend fun removeBookMember(bookId: String, uid: String) {
        val book = getCloudBook(bookId) ?: error("Book not found")
        saveBookMembers(bookId, book.members.filter { it.uid != uid })
    }

    private suspend fun saveBookMembers(bookId: String, members: List<BookMember>) {
        bookRef(bookId).update(
            mapOf("members" to CloudMapping.membersData(members), "memberIds" to members.map { it.uid }),
        ).commit()
    }

    suspend fun setReminderDaysBefore(bookId: String, days: Int) {
        require(days in 0..365) { "Days before must be 0 to 365" }
        bookRef(bookId).update("settings.reminderDaysBefore", days).commit()
    }

    // ---------- categories (book admin) ----------

    /** Creates a category (when [existing] is null) or updates it; names must be unique per kind. */
    suspend fun upsertCategory(
        bookId: String,
        existing: CategoryEntity?,
        kind: CategoryKind,
        name: String,
        emoji: String,
        color: Long,
    ): CategoryEntity {
        val cleanName = name.trim().take(MAX_NAME)
        require(cleanName.isNotEmpty()) { "Enter a category name" }
        val all = listCategories(bookId)
        require(all.none { it.kind == kind && it.id != existing?.id && it.name.equals(cleanName, ignoreCase = true) }) {
            "$cleanName already exists"
        }
        val order = existing?.sortOrder ?: ((all.filter { it.kind == kind }.maxOfOrNull { it.sortOrder } ?: 0) + 1)
        val category = CategoryEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = cleanName,
            emoji = emoji.trim().ifEmpty { "📌" },
            color = color,
            kind = kind,
            sortOrder = order,
        )
        sub(bookId, "categories").document(category.id).set(CloudMapping.categoryData(category)).commit()
        return category
    }

    suspend fun deleteCategory(bookId: String, category: CategoryEntity) {
        val used = listOf("entries", "reminders").any { name ->
            !read { sub(bookId, name).whereEqualTo("categoryId", category.id).limit(1).get().await() }.isEmpty
        }
        require(!used) { "${category.name} is used and can't be deleted" }
        sub(bookId, "categories").document(category.id).delete().commit()
    }

    // ---------- entries ----------

    /** New entries have an empty createdBy; existing ones keep their creator (checked by the rules). */
    suspend fun saveExpense(expense: ExpenseEntity) {
        val ref = sub(expense.bookId, "entries").document(expense.id)
        val data = CloudMapping.expenseData(expense) + ("updatedAt" to FieldValue.serverTimestamp())
        if (expense.createdBy.isEmpty()) {
            ref.set(data + newEntryFields()).commit()
        } else {
            val previous = getExpense(expense.bookId, expense.id)
            ref.set(data, SetOptions.merge()).commit()
            val oldReceipt = previous?.receiptPath
            if (oldReceipt != null && oldReceipt != expense.receiptPath) deleteFiles(listOf(oldReceipt))
        }
    }

    private fun newEntryFields(): Map<String, Any?> = mapOf(
        "createdBy" to session.uid,
        "createdByName" to session.profile.name,
        "createdAt" to FieldValue.serverTimestamp(),
    )

    suspend fun deleteExpense(expense: ExpenseEntity) {
        sub(expense.bookId, "entries").document(expense.id).delete().commit()
        expense.receiptPath?.let { deleteFiles(listOf(it)) }
    }

    suspend fun settle(bookId: String, from: String, to: String, amountMinor: Long) {
        saveExpense(
            ExpenseEntity(
                id = UUID.randomUUID().toString(),
                bookId = bookId,
                title = "Settlement",
                amountMinor = amountMinor,
                categoryId = "",
                date = LocalDate.now(),
                paidBy = from,
                splitWith = listOf(to),
                type = ExpenseType.SETTLEMENT,
                note = "",
                receiptPath = null,
                createdAt = 0,
                updatedAt = 0,
            ),
        )
    }

    // ---------- reminders ----------

    suspend fun saveReminder(reminder: ReminderEntity) =
        sub(reminder.bookId, "reminders").document(reminder.id).set(CloudMapping.reminderData(reminder)).commit()

    suspend fun deleteReminder(reminder: ReminderEntity) =
        sub(reminder.bookId, "reminders").document(reminder.id).delete().commit()

    /** Records the reminder as an expense paid by the first member, then moves it to its next due date. */
    suspend fun payReminder(reminder: ReminderEntity) {
        val payer = listMembers(reminder.bookId).firstOrNull()?.id.orEmpty()
        val entry = ExpenseEntity(
            id = UUID.randomUUID().toString(),
            bookId = reminder.bookId,
            title = reminder.title,
            amountMinor = reminder.amountMinor,
            categoryId = reminder.categoryId,
            date = LocalDate.now(),
            paidBy = payer,
            splitWith = listOf(payer).filter { it.isNotEmpty() },
            type = ExpenseType.EXPENSE,
            note = "Paid from reminder",
            receiptPath = null,
            createdAt = 0,
            updatedAt = 0,
        )
        val batch = db.batch()
        batch.set(
            sub(reminder.bookId, "entries").document(entry.id),
            CloudMapping.expenseData(entry) + newEntryFields() + ("updatedAt" to FieldValue.serverTimestamp()),
        )
        val ref = sub(reminder.bookId, "reminders").document(reminder.id)
        if (reminder.repeat == RepeatRule.NONE) batch.delete(ref) else batch.update(ref, "dueDate", reminder.repeat.next(reminder.dueDate).toString())
        batch.commit().commit()
    }

    // ---------- one-time upload of old phone data (master) ----------

    /** Writes a local (Room) book to the cloud with the same ids, so running it twice does not duplicate data. */
    suspend fun uploadLocalBook(
        book: BookEntity,
        people: List<MemberEntity>,
        categories: List<CategoryEntity>,
        expenses: List<ExpenseEntity>,
        reminders: List<ReminderEntity>,
    ) {
        require(isMaster) { "Only the master (admin2) can upload phone data" }
        val existing = listMyBooks().filter { it.book.id != book.id }.map { it.book.name.lowercase() }.toSet()
        var name = book.name.trim().take(60).ifEmpty { "Book" }
        if (name.lowercase() in existing) name = "${name.take(52)} (phone)"
        val ref = bookRef(book.id)
        val uploadedBefore = getCloudBook(book.id) != null
        val writes = mutableListOf<(WriteBatch) -> Unit>()
        writes += { batch ->
            if (uploadedBefore) {
                // Keep the logins that were given access since the first upload.
                batch.update(ref, mapOf("name" to name, "people" to CloudMapping.peopleData(people)))
            } else {
                batch.set(
                    ref,
                    mapOf(
                        "name" to name,
                        "members" to emptyMap<String, Any>(),
                        "memberIds" to emptyList<String>(),
                        "people" to CloudMapping.peopleData(people),
                        "settings" to mapOf("reminderDaysBefore" to CloudMapping.DEFAULT_DAYS_BEFORE),
                        "createdAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
        }
        categories.forEach { c -> writes += { it.set(sub(book.id, "categories").document(c.id), CloudMapping.categoryData(c)) } }
        expenses.forEach { e ->
            writes += {
                it.set(
                    sub(book.id, "entries").document(e.id),
                    CloudMapping.expenseData(e) + newEntryFields() + ("updatedAt" to FieldValue.serverTimestamp()),
                )
            }
        }
        reminders.forEach { r -> writes += { it.set(sub(book.id, "reminders").document(r.id), CloudMapping.reminderData(r)) } }
        commitBatches(writes)
    }

    // ---------- files ----------

    /** Copies a picked image into private app storage (receipts stay on this phone). */
    suspend fun importReceipt(uri: Uri): String = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri)
        val extension = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "jpg"
        receiptsDir.mkdirs()
        val target = File(receiptsDir, "${UUID.randomUUID()}.$extension")
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot read the selected image")
        input.use { source -> target.outputStream().use { source.copyTo(it) } }
        target.absolutePath
    }

    suspend fun exportCsv(bookId: String, uri: Uri) {
        val names = listMembers(bookId).associate { it.id to it.name }
        val categoryNames = listCategories(bookId).associate { it.id to it.name }
        val all = listExpenses(bookId)
        withContext(Dispatchers.IO) {
            val output = context.contentResolver.openOutputStream(uri) ?: error("Cannot open the export file")
            output.use { CsvExporter.write(it, all, names, categoryNames) }
        }
    }

    private suspend fun deleteFiles(paths: List<String>) = withContext(Dispatchers.IO) {
        paths.forEach { File(it).delete() }
    }

    // ---------- helpers ----------

    private fun QuerySnapshot.toBooks(): List<CloudBook> =
        documents.map { CloudMapping.book(it.id, it.data.orEmpty()) }.sortedBy { it.book.name.lowercase() }

    private fun <T> Query.listen(map: (QuerySnapshot) -> T): Flow<T> = callbackFlow {
        val registration = addSnapshotListener { snap, error ->
            if (error != null) cloud.report(error) else if (snap != null) trySend(map(snap))
        }
        awaitClose { registration.remove() }
    }

    private suspend fun <T> read(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw friendlyError(e)
    }

    /**
     * Waits briefly for the server. Offline, Firestore keeps the write and syncs it later, so the app does not
     * block; a later rejection is shown as a message (Cloud.errors).
     */
    private suspend fun Task<*>.commit() {
        val done = CompletableDeferred<Exception?>()
        addOnCompleteListener { task -> if (!done.complete(task.exception)) task.exception?.let(cloud::report) }
        val outcome = withTimeoutOrNull(WRITE_WAIT_MS) { done.await() ?: NO_ERROR }
        // Still pending: mark it done here, so a later failure goes to cloud.report instead.
        if (outcome == null && done.complete(null)) return
        val error = if (outcome == null) done.await() else outcome.takeIf { it !== NO_ERROR }
        if (error != null) throw friendlyError(error)
    }

    private suspend fun commitBatches(writes: List<(WriteBatch) -> Unit>) {
        writes.chunked(BATCH_SIZE).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { it(batch) }
            batch.commit().commit()
        }
    }

    private companion object {
        const val WRITE_WAIT_MS = 4_000L
        const val BATCH_SIZE = 400
        val NO_ERROR = Exception("ok")
        val categoryOrder = compareBy<CategoryEntity>({ it.sortOrder }, { it.name.lowercase() })
    }
}
