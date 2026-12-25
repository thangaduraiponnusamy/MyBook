package com.mybook.app.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mybook.app.AppContainer
import com.mybook.app.data.BookMember
import com.mybook.app.data.BookRole
import com.mybook.app.data.CategoryEntity
import com.mybook.app.data.CategoryKind
import com.mybook.app.data.CloudBook
import com.mybook.app.data.CloudMapping
import com.mybook.app.data.MemberEntity
import com.mybook.app.domain.CategoryPalette
import com.mybook.app.domain.MAX_NAME
import com.mybook.app.ui.common.ActionViewModel
import com.mybook.app.ui.common.BackButton
import com.mybook.app.ui.common.CategoryBadge
import com.mybook.app.ui.common.CategoryDialog
import com.mybook.app.ui.common.Hint
import com.mybook.app.ui.common.MessageEffect
import com.mybook.app.ui.common.ScreenHeader
import com.mybook.app.ui.common.SectionHeader
import com.mybook.app.ui.common.appViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import java.util.UUID

class AdminViewModel(private val bookId: String, private val container: AppContainer) : ActionViewModel() {
    private val repo = container.repository
    private val started = SharingStarted.WhileSubscribed(5_000)

    val book = repo.observeCloudBook(bookId).stateIn(viewModelScope, started, null)
    val categories = repo.observeCategories(bookId).stateIn(viewModelScope, started, emptyList())
    val notifyHour = container.prefs.notifyHour
    val myUid: String? get() = container.auth.ready?.uid

    fun roleOf(book: CloudBook?): BookRole = repo.roleOf(book)

    fun setReminderDaysBefore(input: String) = action {
        val days = input.toIntOrNull()?.takeIf { it in 0..365 } ?: error("Days before must be 0 to 365")
        repo.setReminderDaysBefore(bookId, days)
        message = "Saved"
    }

    /** Phone setting: notifications are shown by this phone. */
    fun setNotifyHour(input: String) {
        val hour = input.toIntOrNull()?.takeIf { it in 0..23 } ?: return
        if (hour == notifyHour.value) return
        container.prefs.setNotifyHour(hour)
        container.reminderNotifier.schedule(replace = true)
    }

    fun saveCategory(existing: CategoryEntity?, kind: CategoryKind, name: String, emoji: String, color: Long) = action {
        val saved = repo.upsertCategory(bookId, existing, kind, name, emoji, color)
        message = if (existing == null) "Added ${saved.name}" else "Updated ${saved.name}"
    }

    fun deleteCategory(category: CategoryEntity) = action {
        repo.deleteCategory(bookId, category)
        message = "Deleted ${category.name}"
    }

    fun addMember(name: String) = action {
        val clean = name.trim().take(MAX_NAME)
        require(clean.isNotEmpty()) { "Enter a name" }
        repo.addMember(bookId, clean)
        message = "Added $clean"
    }

    fun removeMember(member: MemberEntity) = action {
        repo.removeMember(member)
        message = "Removed ${member.name}"
    }

    fun addLogin(login: String, name: String, tempPassword: String, admin: Boolean, onDone: () -> Unit) = action {
        message = repo.addBookMember(bookId, login, name, tempPassword, if (admin) "admin" else "user")
        onDone()
    }

    fun setLoginRole(member: BookMember, admin: Boolean) = action {
        repo.setBookMemberRole(bookId, member.uid, if (admin) "admin" else "user")
    }

    fun removeLogin(member: BookMember) = action {
        repo.removeBookMember(bookId, member.uid)
        message = "Removed ${member.name}"
    }
}

/** Target of the category dialog: an existing category to edit, or a new one of [kind]. */
private data class CategoryEdit(val kind: CategoryKind, val existing: CategoryEntity?)

@Composable
fun AdminScreen(bookId: String, onBack: () -> Unit) {
    val vm = appViewModel { AdminViewModel(bookId, it) }
    val book by vm.book.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val members = book?.people.orEmpty()
    val logins = book?.members.orEmpty()
    val role = vm.roleOf(book)
    val snackbar = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<CategoryEdit?>(null) }
    var deleting by remember { mutableStateOf<CategoryEntity?>(null) }
    var removing by remember { mutableStateOf<MemberEntity?>(null) }
    var removingLogin by remember { mutableStateOf<BookMember?>(null) }
    var addingLogin by rememberSaveable { mutableStateOf(false) }
    var memberName by rememberSaveable { mutableStateOf("") }
    val daysBefore = book?.reminderDaysBefore ?: CloudMapping.DEFAULT_DAYS_BEFORE
    val notifyHour by vm.notifyHour.collectAsStateWithLifecycle()
    var daysInput by rememberSaveable(daysBefore) { mutableStateOf(daysBefore.toString()) }
    var hourInput by rememberSaveable(notifyHour) { mutableStateOf(notifyHour.toString()) }
    MessageEffect(vm, snackbar)

    Scaffold(
        topBar = { ScreenHeader("Admin", book?.book?.name ?: "Logins, people & categories", navigation = { BackButton(onBack) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (book != null && !role.isAdmin) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Only book admins can change these settings.")
            }
        } else LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { SectionHeader("Logins with access", action = "Add", onAction = { addingLogin = true }) }
            if (logins.isEmpty()) {
                item { Hint("Only the master (admin2) can open this book. Tap Add to give someone access.") }
            }
            items(logins, key = { it.uid }) { member ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(member.name, fontWeight = FontWeight.SemiBold)
                        Text(member.login, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val isAdmin = member.role == "admin"
                    // Book admins can't take away their own admin role or access (the master can).
                    val self = member.uid == vm.myUid && role != BookRole.MASTER
                    TextButton(onClick = { vm.setLoginRole(member, !isAdmin) }, enabled = !self && !vm.busy) {
                        Text(if (isAdmin) "Admin" else "User")
                    }
                    IconButton(onClick = { removingLogin = member }, enabled = !self) {
                        Icon(Icons.Filled.Delete, contentDescription = "Remove ${member.name}")
                    }
                }
            }
            item { Hint("Tap Admin / User to switch. Admins manage logins, people and categories. Users add and edit their own entries.") }

            item { SectionHeader("Reminders") }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = daysInput,
                            onValueChange = { input -> daysInput = input.filter { it.isDigit() }.take(3) },
                            label = { Text("Default: remind days before (0-365)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { vm.setReminderDaysBefore(daysInput) },
                            enabled = daysInput != daysBefore.toString() && !vm.busy,
                        ) { Text("Save") }
                    }
                    OutlinedTextField(
                        value = hourInput,
                        onValueChange = { input -> hourInput = input.filter { it.isDigit() }.take(2); vm.setNotifyHour(hourInput) },
                        label = { Text("Daily notification hour on this phone (0-23)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            CategoryKind.entries.forEach { kind ->
                item {
                    SectionHeader(
                        when (kind) {
                            CategoryKind.EXPENSE -> "Expense categories"
                            CategoryKind.INCOME -> "Income categories"
                            CategoryKind.REMINDER -> "Renewal / expiry types"
                        },
                        action = "Add",
                        onAction = { editing = CategoryEdit(kind, null) },
                    )
                }
                items(categories.filter { it.kind == kind }, key = { it.id }) { category ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryBadge(category.emoji, Color(category.color))
                        Spacer(Modifier.width(14.dp))
                        Text(category.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { editing = CategoryEdit(kind, category) }) {
                            Icon(Icons.Filled.Edit, contentDescription = "Edit ${category.name}")
                        }
                        IconButton(onClick = { deleting = category }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete ${category.name}")
                        }
                    }
                }
            }

            item { SectionHeader("People for splitting costs") }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = memberName,
                        onValueChange = { memberName = it.take(MAX_NAME) },
                        label = { Text("Name (e.g. Durai)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { vm.addMember(memberName); memberName = "" }, enabled = memberName.isNotBlank()) { Text("Add") }
                }
            }
            items(members, key = { it.id }) { member ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(42.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text(member.name.take(1).uppercase(), fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.width(14.dp))
                    Text(member.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { removing = member }) { Icon(Icons.Filled.Delete, contentDescription = "Remove ${member.name}") }
                }
            }
        }
    }

    editing?.let { edit ->
        CategoryDialog(
            existing = edit.existing,
            onDismiss = { editing = null },
            onSave = { name, emoji, color ->
                vm.saveCategory(edit.existing, edit.kind, name, emoji, color)
                editing = null
            },
        )
    }
    deleting?.let { category ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${category.name}?") },
            text = { Text("Categories that are already used by entries or reminders can't be deleted.") },
            confirmButton = { TextButton(onClick = { vm.deleteCategory(category); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    removing?.let { member ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${member.name}?") },
            text = { Text("People who already have entries in this book can't be removed.") },
            confirmButton = { TextButton(onClick = { vm.removeMember(member); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    removingLogin?.let { member ->
        AlertDialog(
            onDismissRequest = { removingLogin = null },
            title = { Text("Remove ${member.name}?") },
            text = { Text("${member.login} can no longer open this book. Their entries stay.") },
            confirmButton = { TextButton(onClick = { vm.removeLogin(member); removingLogin = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removingLogin = null }) { Text("Cancel") } },
        )
    }
    if (addingLogin) {
        AddLoginDialog(
            busy = vm.busy,
            onDismiss = { addingLogin = false },
            onAdd = { login, name, password, admin -> vm.addLogin(login, name, password, admin) { addingLogin = false } },
        )
    }
}

@Composable
private fun AddLoginDialog(busy: Boolean, onDismiss: () -> Unit, onAdd: (String, String, String, Boolean) -> Unit) {
    var login by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var admin by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add login") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = login,
                    onValueChange = { login = it.take(80) },
                    label = { Text("Email or mobile number") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                Text(
                    "New person? Also enter a name and a temporary password (min 8). They change it at first login.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(128) },
                    label = { Text("Temporary password") },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = admin, onCheckedChange = { admin = it })
                    Text("Book admin")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(login, name, password, admin) }, enabled = login.isNotBlank() && !busy) {
                Text(if (busy) "Adding…" else "Add")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
