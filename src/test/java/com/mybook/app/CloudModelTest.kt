package com.mybook.app

import com.mybook.app.data.BookMember
import com.mybook.app.data.BookRole
import com.mybook.app.data.CategoryEntity
import com.mybook.app.data.CategoryKind
import com.mybook.app.data.CloudMapping
import com.mybook.app.data.ExpenseEntity
import com.mybook.app.data.ExpenseType
import com.mybook.app.data.Login
import com.mybook.app.data.MemberEntity
import com.mybook.app.data.ReminderEntity
import com.mybook.app.data.RepeatRule
import com.mybook.app.domain.Balances
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.time.LocalDate

class CloudModelTest {

    @Test
    fun loginMatchesWebRules() {
        assertEquals(Login.MASTER_EMAIL, Login.toEmail(" Admin2 "))
        assertEquals("a@b.com", Login.toEmail("A@B.com"))
        assertEquals("919876543210@phone.mybook.local", Login.toEmail("98765 43210"))
        assertEquals("919876543210@phone.mybook.local", Login.toEmail("+91 98765-43210"))
        assertThrows(IllegalArgumentException::class.java) { Login.toEmail("") }
        assertThrows(IllegalArgumentException::class.java) { Login.toEmail("12345") }
        assertThrows(IllegalArgumentException::class.java) { Login.toEmail("a@b") }
        assertEquals("admin2", Login.display(Login.MASTER_EMAIL))
        assertEquals("+919876543210", Login.display("919876543210@phone.mybook.local"))
        assertEquals("a@b.com", Login.display("a@b.com"))
    }

    @Test
    fun colorRoundTrip() {
        assertEquals("#16A34A", CloudMapping.hex(0xFF16A34A))
        assertEquals(0xFF16A34A, CloudMapping.color("#16A34A"))
        assertEquals(0xFF94A3B8, CloudMapping.color("bad"))
        assertEquals(0xFF94A3B8, CloudMapping.color(null))
    }

    @Test
    fun bookRolesAndPeople() {
        val book = CloudMapping.book(
            "b1",
            mapOf(
                "name" to "Home",
                "createdAt" to 5L,
                "people" to listOf(mapOf("id" to "p1", "name" to "Durai"), "junk"),
                "members" to mapOf(
                    "u1" to mapOf("role" to "admin", "name" to "Durai", "login" to "a@b.com"),
                    "u2" to mapOf("role" to "user", "name" to "Thanga", "login" to "+919876543210"),
                ),
                "settings" to mapOf("reminderDaysBefore" to 3L),
            ),
        )
        assertEquals("Home", book.book.name)
        assertEquals(listOf(MemberEntity("p1", "b1", "Durai")), book.people)
        assertEquals(3, book.reminderDaysBefore)
        assertEquals(BookRole.ADMIN, book.roleOf("u1", master = false))
        assertEquals(BookRole.USER, book.roleOf("u2", master = false))
        assertEquals(BookRole.NONE, book.roleOf("x", master = false))
        assertEquals(BookRole.MASTER, book.roleOf("x", master = true))
        assertEquals(
            mapOf("u1" to mapOf("role" to "admin", "name" to "D", "login" to "l")),
            CloudMapping.membersData(listOf(BookMember("u1", "D", "l", "admin"))),
        )
        assertEquals(CloudMapping.DEFAULT_DAYS_BEFORE, CloudMapping.book("b2", mapOf("name" to "X")).reminderDaysBefore)
    }

    @Test
    fun expenseRoundTripKeepsOnlyReceiptFileName() {
        val dir = File("receipts")
        val expense = ExpenseEntity(
            id = "e1", bookId = "b1", title = "Milk", amountMinor = 4500, categoryId = "c1",
            date = LocalDate.of(2026, 1, 2), paidBy = "p1", splitWith = listOf("p1", "p2"), type = ExpenseType.EXPENSE,
            note = "n", receiptPath = File(dir, "r.jpg").absolutePath, createdAt = 0, updatedAt = 0,
        )
        val data = CloudMapping.expenseData(expense)
        assertEquals("r.jpg", data["receipt"])
        assertEquals("2026-01-02", data["date"])
        assertEquals(4500L, data["amount"])
        val back = CloudMapping.expense("b1", "e1", data + ("createdBy" to "u1"), dir)
        assertEquals(expense.copy(createdBy = "u1"), back)
        val noReceipt = CloudMapping.expense("b1", "e2", mapOf("type" to "INCOME", "amount" to 1L, "date" to "2026-01-02"), dir)
        assertNull(noReceipt.receiptPath)
        assertEquals(ExpenseType.INCOME, noReceipt.type)
    }

    @Test
    fun categoryAndReminderRoundTrip() {
        val category = CategoryEntity("c1", "Food", "🍔", 0xFFEA580C, CategoryKind.EXPENSE, 2)
        assertEquals(category, CloudMapping.category("c1", CloudMapping.categoryData(category)))
        val reminder = ReminderEntity("r1", "b1", "Rent", 100, "c1", LocalDate.of(2026, 3, 1), RepeatRule.MONTHLY, 5, "x")
        assertEquals(reminder, CloudMapping.reminder("b1", "r1", CloudMapping.reminderData(reminder)))
    }

    @Test
    fun balancesSkipEntriesWithoutPayer() {
        fun entry(paidBy: String, split: List<String>, amount: Long) = ExpenseEntity(
            id = paidBy + amount, bookId = "b", title = "t", amountMinor = amount, categoryId = "c", date = LocalDate.now(),
            paidBy = paidBy, splitWith = split, type = ExpenseType.EXPENSE, note = "", receiptPath = null, createdAt = 0, updatedAt = 0,
        )
        val balances = Balances.compute(listOf(entry("a", listOf("a", "b"), 100), entry("", emptyList(), 500)))
        assertEquals(mapOf("a" to 50L, "b" to -50L), balances)
    }
}
