package com.mybook.app.data

import com.google.firebase.Timestamp
import java.io.File
import java.time.LocalDate
import java.util.Date

/** Login names, same rules as the web app (web/public/js/fb.js). */
object Login {
    // Keep in sync with isMaster() in web/firestore.rules.
    const val MASTER_EMAIL = "admin2@mybook.local"
    private const val PHONE_DOMAIN = "phone.mybook.local"
    private val EMAIL = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    private val PHONE = Regex("^\\d{10,15}$")

    /** "admin2", an email, or a mobile number (10 digits = India +91) -> Firebase login email. */
    fun toEmail(input: String): String {
        val value = input.trim().lowercase()
        require(value.isNotEmpty()) { "Enter email or mobile number" }
        if (value == "admin2") return MASTER_EMAIL
        if ('@' in value) {
            require(EMAIL.matches(value)) { "Enter a valid email" }
            return value
        }
        var digits = value.replace(Regex("[\\s\\-()+]"), "")
        require(PHONE.matches(digits)) { "Enter a valid email or mobile number" }
        if (digits.length == 10) digits = "91$digits"
        return "$digits@$PHONE_DOMAIN"
    }

    fun display(email: String): String = when {
        email == MASTER_EMAIL -> "admin2"
        email.endsWith("@$PHONE_DOMAIN") -> "+" + email.substringBefore('@')
        else -> email
    }
}

enum class BookRole(val label: String) {
    MASTER("Master"),
    ADMIN("Admin"),
    USER("User"),
    NONE("");

    val isAdmin: Boolean get() = this == MASTER || this == ADMIN
}

/** A login with access to a book (web "Members"). [role] is "admin" or "user". */
data class BookMember(val uid: String, val name: String, val login: String, val role: String)

/**
 * A book as stored in Firestore. [people] are the names used to split costs (the app's "members");
 * [members] are the logins that can open the book.
 */
data class CloudBook(
    val book: BookEntity,
    val people: List<MemberEntity>,
    val members: List<BookMember>,
    val reminderDaysBefore: Int,
) {
    fun roleOf(uid: String?, master: Boolean): BookRole = when {
        master -> BookRole.MASTER
        else -> when (members.firstOrNull { it.uid == uid }?.role) {
            "admin" -> BookRole.ADMIN
            "user" -> BookRole.USER
            else -> BookRole.NONE
        }
    }
}

/** Firestore document <-> app model. Field names are shared with the web app. */
object CloudMapping {
    const val DEFAULT_DAYS_BEFORE = 7
    private const val GREY = 0xFF94A3B8

    fun hex(color: Long): String = "#%06X".format(color and 0xFFFFFF)

    fun color(value: Any?): Long {
        val text = (value as? String)?.removePrefix("#") ?: return GREY
        if (text.length != 6) return GREY
        return text.toLongOrNull(16)?.let { it or 0xFF000000 } ?: GREY
    }

    fun millis(value: Any?): Long = when (value) {
        is Timestamp -> value.toDate().time
        is Date -> value.time
        is Number -> value.toLong()
        else -> 0L
    }

    private fun Map<String, Any?>.text(key: String): String = this[key] as? String ?: ""
    private fun Map<String, Any?>.long(key: String): Long = (this[key] as? Number)?.toLong() ?: 0L
    private fun Map<String, Any?>.strings(key: String): List<String> =
        (this[key] as? List<*>)?.filterIsInstance<String>().orEmpty()

    private fun date(value: Any?): LocalDate =
        (value as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()

    fun book(id: String, data: Map<String, Any?>): CloudBook {
        val people = (data["people"] as? List<*>).orEmpty().mapNotNull { item ->
            val person = item as? Map<*, *> ?: return@mapNotNull null
            val pid = person["id"] as? String ?: return@mapNotNull null
            MemberEntity(pid, id, person["name"] as? String ?: "")
        }
        val members = (data["members"] as? Map<*, *>).orEmpty().mapNotNull { (uid, value) ->
            val member = value as? Map<*, *> ?: return@mapNotNull null
            BookMember(
                uid = uid as? String ?: return@mapNotNull null,
                name = member["name"] as? String ?: "",
                login = member["login"] as? String ?: "",
                role = member["role"] as? String ?: "user",
            )
        }.sortedBy { it.name.lowercase() }
        val settings = data["settings"] as? Map<*, *>
        return CloudBook(
            book = BookEntity(id, data.text("name"), millis(data["createdAt"])),
            people = people,
            members = members,
            reminderDaysBefore = (settings?.get("reminderDaysBefore") as? Number)?.toInt() ?: DEFAULT_DAYS_BEFORE,
        )
    }

    fun peopleData(people: List<MemberEntity>): List<Map<String, Any?>> = people.map { mapOf("id" to it.id, "name" to it.name) }

    fun membersData(members: List<BookMember>): Map<String, Any?> =
        members.associate { it.uid to mapOf("role" to it.role, "name" to it.name, "login" to it.login) }

    fun category(id: String, data: Map<String, Any?>): CategoryEntity = CategoryEntity(
        id = id,
        name = data.text("name"),
        emoji = data.text("emoji").ifEmpty { "📌" },
        color = color(data["color"]),
        kind = CategoryKind.entries.firstOrNull { it.name == data["kind"] } ?: CategoryKind.EXPENSE,
        sortOrder = data.long("sortOrder").toInt(),
    )

    fun categoryData(c: CategoryEntity): Map<String, Any?> = mapOf(
        "name" to c.name,
        "emoji" to c.emoji,
        "color" to hex(c.color),
        "kind" to c.kind.name,
        "sortOrder" to c.sortOrder,
    )

    /** Receipts stay on the phone that added them (free plan has no file storage); only the file name is shared. */
    fun expense(bookId: String, id: String, data: Map<String, Any?>, receiptsDir: File?): ExpenseEntity = ExpenseEntity(
        id = id,
        bookId = bookId,
        title = data.text("title"),
        amountMinor = data.long("amount"),
        categoryId = data.text("categoryId"),
        date = date(data["date"]),
        paidBy = data.text("paidBy"),
        splitWith = data.strings("splitWith"),
        type = ExpenseType.entries.firstOrNull { it.name == data["type"] } ?: ExpenseType.EXPENSE,
        note = data.text("note"),
        receiptPath = (data["receipt"] as? String)?.takeIf { it.isNotEmpty() }?.let { name ->
            if (receiptsDir == null) name else File(receiptsDir, name).absolutePath
        },
        createdAt = millis(data["createdAt"]),
        updatedAt = millis(data["updatedAt"]),
        createdBy = data.text("createdBy"),
    )

    /** Editable fields only; createdBy / createdAt / updatedAt are set by the repository. */
    fun expenseData(e: ExpenseEntity): Map<String, Any?> = mapOf(
        "type" to e.type.name,
        "title" to e.title,
        "amount" to e.amountMinor,
        "categoryId" to e.categoryId,
        "date" to e.date.toString(),
        "paidBy" to e.paidBy,
        "splitWith" to e.splitWith,
        "note" to e.note,
        "receipt" to e.receiptPath?.let { File(it).name },
    )

    fun reminder(bookId: String, id: String, data: Map<String, Any?>): ReminderEntity = ReminderEntity(
        id = id,
        bookId = bookId,
        title = data.text("title"),
        amountMinor = data.long("amount"),
        categoryId = data.text("categoryId"),
        dueDate = date(data["dueDate"]),
        repeat = RepeatRule.entries.firstOrNull { it.name == data["repeat"] } ?: RepeatRule.NONE,
        remindDaysBefore = data.long("remindDaysBefore").toInt(),
        note = data.text("note"),
    )

    fun reminderData(r: ReminderEntity): Map<String, Any?> = mapOf(
        "title" to r.title,
        "amount" to r.amountMinor,
        "categoryId" to r.categoryId,
        "dueDate" to r.dueDate.toString(),
        "repeat" to r.repeat.name,
        "remindDaysBefore" to r.remindDaysBefore,
        "note" to r.note,
    )
}
