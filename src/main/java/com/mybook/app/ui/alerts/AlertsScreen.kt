package com.mybook.app.ui.alerts

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mybook.app.AppContainer
import com.mybook.app.data.CategoryEntity
import com.mybook.app.data.CategoryKind
import com.mybook.app.data.ReminderEntity
import com.mybook.app.data.ReminderNotifier
import com.mybook.app.data.RepeatRule
import com.mybook.app.domain.MAX_NOTE
import com.mybook.app.domain.MAX_TITLE
import com.mybook.app.domain.Money
import com.mybook.app.ui.common.ActionViewModel
import com.mybook.app.ui.common.BackButton
import com.mybook.app.ui.common.CategoryBadge
import com.mybook.app.ui.common.Hint
import com.mybook.app.ui.common.MessageEffect
import com.mybook.app.ui.common.ScreenHeader
import com.mybook.app.ui.common.SectionHeader
import com.mybook.app.ui.common.appViewModel
import com.mybook.app.ui.common.display
import com.mybook.app.ui.theme.ExpenseRed
import com.mybook.app.data.CloudMapping
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class AlertsViewModel(private val bookId: String, container: AppContainer) : ActionViewModel() {
    private val repo = container.repository
    private val started = SharingStarted.WhileSubscribed(5_000)

    val reminders = repo.observeReminders(bookId).stateIn(viewModelScope, started, emptyList())
    val categories = repo.observeCategories(bookId).stateIn(viewModelScope, started, emptyList())
    val defaultDaysBefore = repo.observeCloudBook(bookId)
        .map { it?.reminderDaysBefore ?: CloudMapping.DEFAULT_DAYS_BEFORE }
        .stateIn(viewModelScope, started, CloudMapping.DEFAULT_DAYS_BEFORE)

    fun save(existing: ReminderEntity?, form: ReminderForm) = action {
        require(form.title.isNotBlank()) { if (form.renewal) "Enter what expires" else "Enter what the payment is for" }
        val minor = if (form.renewal && form.amount.isBlank()) {
            0L
        } else {
            Money.parse(form.amount) ?: throw IllegalArgumentException("Enter a valid amount in ₹")
        }
        require(form.categoryId.isNotEmpty()) { "Choose a type" }
        val days = form.daysBefore.toIntOrNull()?.takeIf { it in 0..MAX_DAYS_BEFORE }
            ?: throw IllegalArgumentException("Remind days before must be 0 to $MAX_DAYS_BEFORE")
        repo.saveReminder(
            ReminderEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                bookId = bookId,
                title = form.title.trim().take(MAX_TITLE),
                amountMinor = minor,
                categoryId = form.categoryId,
                dueDate = form.dueDate,
                repeat = form.repeat,
                remindDaysBefore = days,
                note = form.note.trim().take(MAX_NOTE),
            ),
        )
        message = if (existing == null) "Reminder added" else "Reminder updated"
    }

    fun pay(reminder: ReminderEntity) = action {
        repo.payReminder(reminder)
        message = "Recorded ${reminder.title} as paid"
    }

    fun delete(reminder: ReminderEntity) = action {
        repo.deleteReminder(reminder)
        message = "Reminder deleted"
    }
}

/** Target of the reminder dialog; [existing] is null when adding. */
private data class ReminderEdit(val existing: ReminderEntity?)

data class ReminderForm(
    val renewal: Boolean,
    val title: String,
    val amount: String,
    val dueDate: LocalDate,
    val repeat: RepeatRule,
    val categoryId: String,
    val daysBefore: String,
    val note: String,
)

private const val MAX_DAYS_BEFORE = 365

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(bookId: String, onBack: () -> Unit) {
    val vm = appViewModel { AlertsViewModel(bookId, it) }
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val defaultDays by vm.defaultDaysBefore.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<ReminderEdit?>(null) }
    var deleting by remember { mutableStateOf<ReminderEntity?>(null) }
    MessageEffect(vm, snackbar)
    AskNotificationPermission()

    val today = LocalDate.now()
    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val due = reminders.filter { it.needsAttention(today) }
    val upcoming = reminders.filterNot { it.needsAttention(today) }

    Scaffold(
        topBar = { ScreenHeader("Reminders", "Payments, renewals & expiry dates", navigation = { BackButton(onBack) }) },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = ReminderEdit(null) }, shape = CircleShape, containerColor = MaterialTheme.colorScheme.primary) {
                Icon(Icons.Filled.Add, contentDescription = "Add reminder", tint = Color.White)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            item { SectionHeader("Needs attention") }
            if (due.isEmpty()) item { Hint("Nothing due or expiring soon 🎉") }
            items(due, key = { it.id }) { reminder ->
                ReminderCard(reminder, categoryMap[reminder.categoryId], today, isDue = true, onPay = { vm.pay(reminder) }, onEdit = { editing = ReminderEdit(reminder) }, onDelete = { deleting = reminder })
            }
            item { SectionHeader("Upcoming") }
            if (upcoming.isEmpty()) item { Hint("Tap + to add rent, EMI, bills, or expiry dates like ATM card, driving licence, passport and insurance.") }
            items(upcoming, key = { it.id }) { reminder ->
                ReminderCard(reminder, categoryMap[reminder.categoryId], today, isDue = false, onPay = { vm.pay(reminder) }, onEdit = { editing = ReminderEdit(reminder) }, onDelete = { deleting = reminder })
            }
        }
    }

    editing?.let { edit ->
        ReminderDialog(
            edit = edit,
            categories = categories,
            defaultDaysBefore = defaultDays,
            onDismiss = { editing = null },
            onSave = { form ->
                vm.save(edit.existing, form)
                editing = null
            },
        )
    }
    deleting?.let { reminder ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete reminder?") },
            text = { Text("\"${reminder.title}\" will no longer show up in alerts.") },
            confirmButton = { TextButton(onClick = { vm.delete(reminder); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ReminderCard(
    reminder: ReminderEntity,
    category: CategoryEntity?,
    today: LocalDate,
    isDue: Boolean,
    onPay: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val renewal = category?.kind == CategoryKind.REMINDER
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onEdit)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryBadge(category?.emoji ?: "📌", Color(category?.color ?: 0xFF94A3B8))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(reminder.title, fontWeight = FontWeight.SemiBold)
                Text(
                    "${ReminderNotifier.dueText(reminder.dueDate, today, renewal)} · ${reminder.repeat.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isDue) ExpenseRed else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (reminder.note.isNotBlank()) {
                    Text(reminder.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (reminder.amountMinor > 0) Text(Money.format(reminder.amountMinor), fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (renewal) {
                TextButton(onClick = onEdit) { Text("Renewed · set new date") }
            } else {
                TextButton(onClick = onPay) { Text("Mark paid") }
            }
            TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ReminderDialog(
    edit: ReminderEdit,
    categories: List<CategoryEntity>,
    defaultDaysBefore: Int,
    onDismiss: () -> Unit,
    onSave: (ReminderForm) -> Unit,
) {
    val existing = edit.existing
    val existingKind = categories.firstOrNull { it.id == existing?.categoryId }?.kind
    var renewal by rememberSaveable { mutableStateOf(existingKind == CategoryKind.REMINDER) }
    val kindCategories = categories.filter { it.kind == if (renewal) CategoryKind.REMINDER else CategoryKind.EXPENSE }
    var title by rememberSaveable { mutableStateOf(existing?.title.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(existing?.amountMinor?.takeIf { it > 0 }?.let { Money.toPlain(it) }.orEmpty()) }
    var dueDate by rememberSaveable { mutableStateOf(existing?.dueDate ?: LocalDate.now()) }
    var repeat by rememberSaveable { mutableStateOf(existing?.repeat ?: RepeatRule.MONTHLY) }
    var categoryId by rememberSaveable { mutableStateOf(existing?.categoryId ?: kindCategories.firstOrNull()?.id.orEmpty()) }
    var daysBefore by rememberSaveable { mutableStateOf((existing?.remindDaysBefore ?: defaultDaysBefore).toString()) }
    var note by rememberSaveable { mutableStateOf(existing?.note.orEmpty()) }
    var pickDate by remember { mutableStateOf(false) }

    fun switchKind(toRenewal: Boolean) {
        if (renewal == toRenewal) return
        renewal = toRenewal
        val kind = if (toRenewal) CategoryKind.REMINDER else CategoryKind.EXPENSE
        categoryId = categories.firstOrNull { it.kind == kind }?.id.orEmpty()
        repeat = if (toRenewal) RepeatRule.NONE else RepeatRule.MONTHLY
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "New reminder" else "Edit reminder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existing == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !renewal, onClick = { switchKind(false) }, label = { Text("💸 Payment") })
                        FilterChip(selected = renewal, onClick = { switchKind(true) }, label = { Text("🪪 Renewal / expiry") })
                    }
                }
                Text("Type", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kindCategories.forEach { category ->
                        FilterChip(
                            selected = categoryId == category.id,
                            onClick = { categoryId = category.id },
                            label = { Text("${category.emoji} ${category.name}") },
                        )
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(MAX_TITLE) },
                    label = { Text(if (renewal) "Name (e.g. SBI debit card)" else "Payment (e.g. House rent)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { input -> amount = input.filter { it.isDigit() || it == '.' }.take(12) },
                    label = { Text(if (renewal) "Renewal fee (optional)" else "Amount") },
                    prefix = { Text("₹ ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedButton(onClick = { pickDate = true }) {
                    Icon(Icons.Filled.DateRange, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("${if (renewal) "Expires" else "Due"} ${dueDate.display()}")
                }
                OutlinedTextField(
                    value = daysBefore,
                    onValueChange = { input -> daysBefore = input.filter { it.isDigit() }.take(3) },
                    label = { Text("Remind me days before") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text("Repeat", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RepeatRule.entries.forEach { rule ->
                        FilterChip(selected = repeat == rule, onClick = { repeat = rule }, label = { Text(rule.label) })
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(MAX_NOTE) },
                    label = { Text("Note (optional)") },
                    supportingText = { Text("Never store card numbers, PIN or CVV") },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(ReminderForm(renewal, title, amount, dueDate, repeat, categoryId, daysBefore, note)) },
                enabled = title.isNotBlank() && (renewal || amount.isNotBlank()) && daysBefore.isNotBlank(),
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = dueDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { dueDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    pickDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state = state) }
    }
}

/** Android 13+ needs runtime permission for the daily reminder notifications; asked once per screen visit. */
@Composable
private fun AskNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted && !asked) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
