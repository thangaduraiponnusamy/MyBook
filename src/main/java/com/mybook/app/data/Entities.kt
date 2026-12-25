package com.mybook.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate

enum class ExpenseType { EXPENSE, SETTLEMENT, INCOME }

/** REMINDER = renewal / expiry types (ATM card, driving licence, insurance...). */
enum class CategoryKind { EXPENSE, INCOME, REMINDER }

enum class RepeatRule(val label: String) {
    NONE("Once"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly");

    fun next(date: LocalDate): LocalDate = when (this) {
        NONE -> date
        WEEKLY -> date.plusWeeks(1)
        MONTHLY -> date.plusMonths(1)
        YEARLY -> date.plusYears(1)
    }
}

/** A shared expense book, e.g. "Home" or "Goa trip". */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
)

@Entity(tableName = "members", indices = [Index("bookId")])
data class MemberEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val name: String,
)

/** Book categories, editable by book admins. */
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val emoji: String,
    val color: Long,
    val kind: CategoryKind,
    val sortOrder: Int,
)

@Entity(tableName = "expenses", indices = [Index("bookId", "date"), Index("categoryId")])
data class ExpenseEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val title: String,
    val amountMinor: Long,
    val categoryId: String,
    val date: LocalDate,
    val paidBy: String,
    val splitWith: List<String>,
    val type: ExpenseType,
    val note: String,
    val receiptPath: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** Firebase uid of the login that added the entry; empty for a new entry. */
    @ColumnInfo(defaultValue = "''") val createdBy: String = "",
)

/**
 * A payment (expense category) or renewal / expiry (reminder category) that shows up under the bell icon
 * from [remindDaysBefore] days before [dueDate]. Renewals may have amountMinor = 0.
 */
@Entity(tableName = "reminders", indices = [Index("bookId", "dueDate")])
data class ReminderEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val title: String,
    val amountMinor: Long,
    val categoryId: String,
    val dueDate: LocalDate,
    val repeat: RepeatRule,
    @ColumnInfo(defaultValue = "0") val remindDaysBefore: Int = 0,
    @ColumnInfo(defaultValue = "''") val note: String = "",
) {
    fun needsAttention(today: LocalDate): Boolean = !dueDate.minusDays(remindDaysBefore.toLong()).isAfter(today)
}
