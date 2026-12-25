package com.mybook.app.ui.books

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mybook.app.AppContainer
import com.mybook.app.R
import com.mybook.app.data.BookEntity
import com.mybook.app.data.BookRole
import com.mybook.app.data.LocalUploader
import com.mybook.app.data.Login
import com.mybook.app.domain.MAX_NAME
import com.mybook.app.ui.auth.AuthViewModel
import com.mybook.app.ui.auth.ChangePasswordScreen
import com.mybook.app.ui.common.ActionViewModel
import com.mybook.app.ui.common.Hint
import com.mybook.app.ui.common.MessageEffect
import com.mybook.app.ui.common.ScreenHeader
import com.mybook.app.ui.common.SectionHeader
import com.mybook.app.ui.common.SquareIconButton
import com.mybook.app.ui.common.appViewModel
import com.mybook.app.ui.theme.BrandGradient
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BookItem(val book: BookEntity, val role: BookRole)

class BooksViewModel(container: AppContainer) : ActionViewModel() {
    private val repo = container.repository
    private val prefs = container.prefs
    private val uploader = container.uploader
    private val backup = container.backupManager
    val auth = container.auth

    val books = repo.observeCloudBooks()
        .map { list -> list.map { BookItem(it.book, repo.roleOf(it)) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isMaster: Boolean get() = repo.isMaster
    val userName: String get() = auth.ready?.let { "${it.profile.name} · ${Login.display(it.user.email.orEmpty())}" }.orEmpty()

    /** Old phone data (before Firebase) that is not uploaded yet. */
    var localBooks by mutableStateOf<List<LocalUploader.LocalBook>>(emptyList())
        private set

    init {
        refreshLocal()
    }

    private fun refreshLocal() {
        viewModelScope.launch {
            localBooks = runCatching { uploader.localBooks().filterNot { it.uploaded } }.getOrDefault(emptyList())
        }
    }

    fun open(id: String) = prefs.setActiveBook(id)

    fun create(name: String, membersText: String) = action {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Enter a book name" }
        val names = membersText.split(',')
            .map { it.trim().take(MAX_NAME) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .ifEmpty { listOf("Me") }
        repo.createBook(cleanName.take(60), names)
    }

    fun rename(book: BookEntity, name: String) = action {
        repo.renameBook(book.id, name)
        message = "Renamed to ${name.trim()}"
    }

    fun upload() = action {
        val count = uploader.uploadAll()
        refreshLocal()
        message = "$count book(s) uploaded to the cloud"
    }

    /** Reads an old MyBook-backup.zip into the phone, then the app restarts and offers the upload. */
    fun restoreOldBackup(uri: Uri) = action {
        backup.restore(uri)
        backup.restartApp()
    }

    fun signOut() = auth.signOut()
}

@Composable
fun BooksScreen() {
    val vm = appViewModel { BooksViewModel(it) }
    val books by vm.books.collectAsStateWithLifecycle()
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var changingPassword by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<BookEntity?>(null) }
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)

    if (changingPassword) {
        val authVm = appViewModel { AuthViewModel(it) }
        BackHandler { changingPassword = false }
        ChangePasswordScreen(authVm, forced = false, onDone = { changingPassword = false })
        return
    }

    Scaffold(
        topBar = {
            ScreenHeader(title = "MyBook", subtitle = vm.userName) {
                AccountMenu(onChangePassword = { changingPassword = true }, onSignOut = vm::signOut)
            }
        },
        floatingActionButton = {
            if (vm.isMaster) {
                FloatingActionButton(
                    onClick = { showCreate = true },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                ) { Icon(Icons.Filled.Add, contentDescription = "New book", tint = Color.White) }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item { Hero() }
            if (vm.isMaster) item { PhoneDataCard(vm) }
            item { SectionHeader("Your books") }
            if (books.isEmpty()) {
                item {
                    Hint(
                        if (vm.isMaster) "No books yet. Tap + to create one for your home, flatmates or next trip."
                        else "No books yet. Ask the master (admin2) or a book admin to add you to a book.",
                    )
                }
            }
            items(books, key = { it.book.id }) { item ->
                BookRow(item, canRename = vm.isMaster, onRename = { renaming = item.book }) { vm.open(item.book.id) }
            }
        }
    }

    renaming?.let { book ->
        RenameBookDialog(
            currentName = book.name,
            onDismiss = { renaming = null },
            onSave = { name ->
                renaming = null
                vm.rename(book, name)
            },
        )
    }

    if (showCreate) {
        CreateBookDialog(
            onDismiss = { showCreate = false },
            onCreate = { name, members ->
                showCreate = false
                vm.create(name, members)
            },
        )
    }
}

@Composable
private fun Hero() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(BrandGradient)
            .padding(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(64.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text("Track every rupee", style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                Text(
                    "Expenses, income, reminders and settle-ups in one place.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.85f),
                )
            }
        }
    }
}

@Composable
private fun AccountMenu(onChangePassword: () -> Unit, onSignOut: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SquareIconButton(onClick = { open = true }) { Icon(Icons.Filled.AccountCircle, contentDescription = "Account") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Change password") }, onClick = { open = false; onChangePassword() })
            DropdownMenuItem(text = { Text("Sign out") }, onClick = { open = false; onSignOut() })
        }
    }
}

/** Master only: move data saved on this phone by the old app version into the cloud. */
@Composable
private fun PhoneDataCard(vm: BooksViewModel) {
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreOldBackup(uri)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Old phone data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (vm.localBooks.isEmpty()) {
            Text(
                "Nothing to upload. Have an old MyBook-backup.zip? Open it here, then upload it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                vm.localBooks.joinToString { "${it.book.name} (${it.entries} entries)" } + " saved only on this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = vm::upload, enabled = !vm.busy) { Text(if (vm.busy) "Uploading…" else "Upload to cloud") }
        }
        TextButton(
            onClick = { openFile.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
            enabled = !vm.busy,
        ) { Text("Open old backup file") }
    }
}

@Composable
private fun BookRow(item: BookItem, canRename: Boolean, onRename: () -> Unit, onClick: () -> Unit) {
    val book = item.book
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(BrandGradient, CircleShape), contentAlignment = Alignment.Center) {
            Text(book.name.take(1).uppercase(), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(book.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (item.role.label.isNotEmpty()) {
                Text(item.role.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (canRename) {
            IconButton(onClick = onRename) {
                Icon(Icons.Filled.Edit, contentDescription = "Rename ${book.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Shared by the book list and the book menu. */
@Composable
fun RenameBookDialog(currentName: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename book") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                label = { Text("Book name") },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank() && name.trim() != currentName) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CreateBookDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var members by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New book") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("Book name (e.g. Home, Goa trip)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = members,
                    onValueChange = { members = it.take(400) },
                    label = { Text("Members, comma separated") },
                    placeholder = { Text("Durai, Thanga") },
                    supportingText = { Text("e.g. Durai, Thanga · amounts are in ₹ INR") },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name, members) }, enabled = name.isNotBlank()) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
