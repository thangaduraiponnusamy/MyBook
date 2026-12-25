package com.mybook.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.mybook.app.data.BookRole
import com.mybook.app.data.ExpenseEntity
import com.mybook.app.data.ExpenseType
import com.mybook.app.data.Login
import com.mybook.app.data.ReminderEntity
import com.mybook.app.data.RepeatRule
import com.mybook.app.data.Session
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

/**
 * End-to-end test of the app's data layer against the Firebase emulators (auth + Firestore with the real
 * web/firestore.rules). Run by CI with FIREBASE_EMULATOR_HOST=10.0.2.2.
 */
@RunWith(AndroidJUnit4::class)
class CloudFlowTest {
    private val container = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MyBookApp).container
    private val cloud = checkNotNull(container.cloud) { "Build with FIREBASE_* settings to run this test" }
    private val auth = container.auth
    private val repo = container.repository

    private suspend fun signIn(login: String, password: String): Session.Ready {
        auth.signIn(login, password)
        return withTimeoutOrNull(60_000) {
            auth.session.first { it is Session.Ready && it.user.email == Login.toEmail(login) } as Session.Ready
        } ?: error("Sign-in of $login not ready: ${auth.session.value}")
    }

    private suspend fun signOut() {
        auth.signOut()
        withTimeoutOrNull(30_000) { auth.session.first { it is Session.SignedOut } }
            ?: error("Sign-out not done: ${auth.session.value}")
    }

    private fun entry(bookId: String, title: String, paidBy: String, categoryId: String) = ExpenseEntity(
        id = UUID.randomUUID().toString(), bookId = bookId, title = title, amountMinor = 12_345, categoryId = categoryId,
        date = LocalDate.now(), paidBy = paidBy, splitWith = listOf(paidBy), type = ExpenseType.EXPENSE, note = "",
        receiptPath = null, createdAt = 0, updatedAt = 0,
    )

    @Test
    fun masterAndUserFlow() = runBlocking {
        val masterPassword = "master-pass-123"
        try {
            cloud.auth.createUserWithEmailAndPassword(Login.MASTER_EMAIL, masterPassword).await()
        } catch (_: FirebaseAuthUserCollisionException) {
            // Created by an earlier run.
        }
        signOut()

        // Master: first login creates the profile; book with default categories and people.
        val master = signIn("admin2", masterPassword)
        assertTrue("admin2 is master", master.master)
        val name = "Test ${System.currentTimeMillis()}"
        repo.createBook(name, listOf("Durai", "Thanga"))
        val book = repo.listMyBooks().first { it.book.name == name }
        val bookId = book.book.id
        assertEquals(listOf("Durai", "Thanga"), book.people.map { it.name })
        val food = repo.listCategories(bookId).firstOrNull { it.name == "Food" }?.id
        assertNotNull("default category Food", food)
        assertEquals(BookRole.MASTER, repo.roleOf(book))

        // Master entry, reminder, settings.
        val payer = book.people.first().id
        val masterEntry = entry(bookId, "Milk", payer, food!!)
        repo.saveExpense(masterEntry)
        val saved = repo.getExpense(bookId, masterEntry.id)
        assertEquals(master.uid, saved?.createdBy)
        val reminder = ReminderEntity(UUID.randomUUID().toString(), bookId, "Rent", 500_00, food, LocalDate.now(), RepeatRule.MONTHLY, 3)
        repo.saveReminder(reminder)
        repo.payReminder(reminder)
        assertEquals(LocalDate.now().plusMonths(1), repo.listReminders(bookId).first().dueDate)
        repo.setReminderDaysBefore(bookId, 10)
        assertEquals(10, repo.getCloudBook(bookId)?.reminderDaysBefore)

        // New login (mobile number) as book user, created without signing the master out.
        val phone = "9" + (100_000_000L + (System.currentTimeMillis() % 899_999_999L)).toString()
        repo.addBookMember(bookId, phone, "Thanga", "temp-pass-123", "user")
        assertEquals(master.uid, auth.ready?.uid)
        assertEquals(listOf("Thanga"), repo.getCloudBook(bookId)?.members?.map { it.name })
        signOut()

        // User: must change password, sees the book, can add / edit own entries only.
        val user = signIn(phone, "temp-pass-123")
        assertTrue("new user must change password", user.profile.mustChangePassword)
        auth.changePassword("temp-pass-123", "user-pass-456")
        assertFalse("password changed", auth.ready!!.profile.mustChangePassword)
        val visible = repo.listMyBooks()
        assertEquals(listOf(bookId), visible.map { it.book.id })
        assertEquals(BookRole.USER, repo.roleOf(visible.first()))
        val own = entry(bookId, "Bread", payer, food)
        repo.saveExpense(own)
        repo.saveExpense(repo.getExpense(bookId, own.id)!!.copy(title = "Bread 2"))
        assertEquals("Bread 2", repo.getExpense(bookId, own.id)?.title)
        expectDenied { repo.saveExpense(saved!!.copy(title = "Hacked")) }
        expectDenied { repo.deleteExpense(saved!!) }
        expectDenied { repo.setReminderDaysBefore(bookId, 1) }
        expectDenied { repo.addMember(bookId, "Someone") }
        expectFails { repo.createBook("Not allowed", listOf("Me")) }
        signOut()

        // Master: sees the user's entry, removes the user, deletes the book.
        signIn("admin2", masterPassword)
        val entries = repo.observeExpenses(bookId).first { list -> list.any { it.id == own.id } }
        assertEquals(user.uid, entries.first { it.id == own.id }.createdBy)
        repo.removeBookMember(bookId, user.uid)
        repo.deleteBook(bookId)
        assertTrue("book deleted", repo.listMyBooks().none { it.book.id == bookId })
        signOut()

        // Wrong password gives a plain message.
        try {
            auth.signIn("admin2", "wrong-password")
            fail("Wrong password must fail")
        } catch (e: Exception) {
            assertEquals("Wrong login or password", e.message)
        }
        assertNotNull(auth.session.value as? Session.SignedOut)
    }

    private suspend fun expectDenied(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected permission denied")
        } catch (e: AssertionError) {
            throw e
        } catch (e: Exception) {
            assertEquals("You do not have permission for this", e.message)
        }
    }

    private suspend fun expectFails(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected failure")
        } catch (e: AssertionError) {
            throw e
        } catch (_: Exception) {
        }
    }
}
