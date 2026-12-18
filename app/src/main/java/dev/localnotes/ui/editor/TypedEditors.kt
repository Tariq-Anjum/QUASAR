package dev.localnotes.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.localnotes.core.content.Budget
import dev.localnotes.core.content.BudgetEntry
import dev.localnotes.core.content.Checklist
import dev.localnotes.core.content.ChecklistItem
import dev.localnotes.core.content.Diary
import dev.localnotes.core.content.EntryKind
import dev.localnotes.core.content.Itinerary
import dev.localnotes.core.content.Mood
import dev.localnotes.core.content.Stop
import dev.localnotes.core.model.Note
import dev.localnotes.ui.components.MarkdownView
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

// ---------- Markdown ----------

@Composable
fun MarkdownEditor(n: Note, vm: EditorViewModel) {
    var preview by remember { mutableStateOf(n.body.isNotBlank()) }
    SingleChoiceSegmentedButtonRow(Modifier.padding(vertical = 8.dp)) {
        SegmentedButton(!preview, { preview = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Write") }
        SegmentedButton(preview, { preview = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Read") }
    }
    if (preview) {
        MarkdownView(n.body, Modifier.fillMaxWidth().heightIn(min = 200.dp).padding(vertical = 8.dp), onToggleTask = { i ->
            vm.update { it.copy(body = toggleTaskLine(it.body, i)) }
        })
        if (n.body.isBlank()) TextButton({ preview = false }) { Text("Nothing yet. Tap Write to start.") }
    } else {
        TextField(
            value = n.body, onValueChange = { b -> vm.update { it.copy(body = b) } },
            placeholder = { Text("# Heading\n**bold**, *italic*, - list, - [ ] task") },
            colors = plainField(), modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
        )
        Text("Tip: # for a heading, ** for bold, - for a list, - [ ] for a tick box.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
}

/** Ticks or unticks the i-th "- [ ]" line in Markdown text. */
fun toggleTaskLine(body: String, index: Int): String {
    val re = Regex("^(\\s*[-*+] \\[)([ xX])(\\].*)$")
    var seen = -1
    return body.lines().joinToString("\n") { line ->
        val m = re.find(line)
        if (m != null && ++seen == index) m.groupValues[1] + (if (m.groupValues[2] == " ") "x" else " ") + m.groupValues[3] else line
    }
}

// ---------- Checklist and to-do ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChecklistEditor(n: Note, vm: EditorViewModel, withDue: Boolean) {
    val items = Checklist.parse(n.body)
    var newText by remember { mutableStateOf("") }
    var pickDate by remember { mutableStateOf(false) }
    var hideDone by remember { mutableStateOf(false) }
    fun set(list: List<ChecklistItem>) = vm.update { it.copy(body = Checklist.serialize(list)) }

    if (withDue) Row(verticalAlignment = Alignment.CenterVertically) {
        AssistChip(onClick = { pickDate = true }, leadingIcon = { Icon(Icons.Outlined.Event, null) },
            label = { Text(n.dueAt?.let { "Due " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) } ?: "Add a due date") })
        if (n.dueAt != null) IconButton({ vm.update { it.copy(dueAt = null) } }) { Icon(Icons.Outlined.Close, "Remove due date") }
    }
    val (done, total) = Checklist.progress(items)
    if (total > 0) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$done of $total done", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        TextButton({ hideDone = !hideDone }) { Text(if (hideDone) "Show done" else "Hide done") }
    }
    items.forEachIndexed { i, item ->
        if (hideDone && item.done) return@forEachIndexed
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(item.done, { c -> set(items.toMutableList().also { it[i] = item.copy(done = c) }) })
            TextField(
                value = item.text, onValueChange = { t -> set(items.toMutableList().also { it[i] = item.copy(text = t.replace("\n", " ")) }) },
                colors = plainField(), modifier = Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodyLarge.copy(textDecoration = if (item.done) TextDecoration.LineThrough else null),
            )
            IconButton({ set(items.toMutableList().also { it.removeAt(i) }) }) { Icon(Icons.Outlined.Close, "Remove") }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Add, null, Modifier.padding(12.dp))
        TextField(
            value = newText, onValueChange = { newText = it }, placeholder = { Text("Add an item") }, singleLine = true,
            colors = plainField(), modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { if (newText.isNotBlank()) { set(items + ChecklistItem(newText.trim())); newText = "" } }),
        )
    }
    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = n.dueAt ?: System.currentTimeMillis())
        DatePickerDialog(onDismissRequest = { pickDate = false },
            confirmButton = { TextButton({ state.selectedDateMillis?.let { d -> vm.update { it.copy(dueAt = d) } }; pickDate = false }) { Text("Set") } },
            dismissButton = { TextButton({ pickDate = false }) { Text("Cancel") } }) { DatePicker(state) }
    }
}

// ---------- Diary ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiaryEditor(n: Note, vm: EditorViewModel) {
    val day = Instant.ofEpochMilli(n.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
    Text(day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 4.dp))
    val mood = Diary.mood(n.data)
    Text("How was today?", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Mood.entries.forEach { m ->
            FilterChip(selected = mood == m, onClick = { vm.update { it.copy(data = Diary.withMood(it.data, if (mood == m) null else m)) } },
                label = { Text(moodEmoji(m) + " " + m.label) })
        }
    }
    TextField(
        value = n.body, onValueChange = { b -> vm.update { it.copy(body = b) } },
        placeholder = { Text("Dear diary…") }, colors = plainField(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 280.dp),
    )
}

fun moodEmoji(m: Mood) = when (m) { Mood.GREAT -> "😄"; Mood.GOOD -> "🙂"; Mood.OKAY -> "😐"; Mood.LOW -> "😕"; Mood.BAD -> "😞" }

// ---------- Budget ----------

@Composable
fun BudgetEditor(n: Note, vm: EditorViewModel) {
    val budget = Budget.fromJson(n.data)
    fun set(b: Budget) = vm.update { it.copy(data = b.toJson()) }
    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Total("Money in", budget.income.toPlainString(), Modifier.weight(1f))
            Total("Money out", budget.expenses.toPlainString(), Modifier.weight(1f))
            Total("Left", budget.balance.toPlainString(), Modifier.weight(1f), negative = budget.balance.signum() < 0)
        }
    }
    OutlinedTextField(budget.currency, { c -> set(budget.copy(currency = c.uppercase().take(4))) }, label = { Text("Currency") },
        singleLine = true, modifier = Modifier.width(140.dp))
    budget.entries.forEachIndexed { i, e ->
        fun put(x: BudgetEntry) = set(budget.copy(entries = budget.entries.toMutableList().also { it[i] = x }))
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(e.label, { put(e.copy(label = it)) }, label = { Text("What") }, singleLine = true, modifier = Modifier.weight(1.4f))
                OutlinedTextField(e.amount, { put(e.copy(amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' })) }, label = { Text("Amount") },
                    singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                IconButton({ set(budget.copy(entries = budget.entries.toMutableList().also { it.removeAt(i) })) }) { Icon(Icons.Outlined.Close, "Remove") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(e.kind == EntryKind.EXPENSE, { put(e.copy(kind = EntryKind.EXPENSE)) }, label = { Text("Out") })
                FilterChip(e.kind == EntryKind.INCOME, { put(e.copy(kind = EntryKind.INCOME)) }, label = { Text("In") })
                OutlinedTextField(e.category, { put(e.copy(category = it)) }, placeholder = { Text("Category") }, singleLine = true, modifier = Modifier.weight(1f))
            }
        }
        HorizontalDivider()
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        TextButton({ set(budget.copy(entries = budget.entries + BudgetEntry(kind = EntryKind.EXPENSE))) }) { Text("+ Money out") }
        TextButton({ set(budget.copy(entries = budget.entries + BudgetEntry(kind = EntryKind.INCOME))) }) { Text("+ Money in") }
    }
    val cats = budget.byCategory()
    if (cats.size > 1) {
        Text("Spending by category", style = MaterialTheme.typography.labelLarge)
        cats.forEach { (c, v) -> Text("$c: ${budget.currency} ${v.toPlainString()}", style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun Total(label: String, value: String, modifier: Modifier, negative: Boolean = false) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleLarge, color = if (negative) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
}

// ---------- Itinerary ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItineraryEditor(n: Note, vm: EditorViewModel) {
    val itin = Itinerary.fromJson(n.data)
    var editing by remember { mutableStateOf<Pair<Int, Stop>?>(null) }
    fun set(stops: List<Stop>) = vm.update { note -> note.copy(data = Itinerary(stops).toJson()) }

    itin.byDay().forEach { (day, stops) ->
        Text(prettyDay(day), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        stops.forEach { s ->
            val index = itin.stops.indexOf(s)
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), onClick = { editing = index to s }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.time.ifBlank { "—" }, Modifier.width(56.dp), style = MaterialTheme.typography.labelLarge)
                    Column(Modifier.weight(1f)) {
                        Text(s.place.ifBlank { "Somewhere" }, style = MaterialTheme.typography.bodyLarge)
                        if (s.notes.isNotBlank()) Text(s.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    TextButton({ editing = -1 to Stop(date = itin.sorted().lastOrNull()?.date ?: LocalDate.now().toString()) }, Modifier.padding(vertical = 8.dp)) { Text("+ Add a stop") }

    editing?.let { (index, stop) ->
        var s by remember(index) { mutableStateOf(stop) }
        var pickDate by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (index < 0) "New stop" else "Edit stop") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { pickDate = true }, leadingIcon = { Icon(Icons.Outlined.Event, null) }, label = { Text(if (s.date.isBlank()) "Pick a day" else prettyDay(s.date)) })
                    OutlinedTextField(s.time, { t -> s = s.copy(time = t.filter { c -> c.isDigit() || c == ':' }.take(5)) }, label = { Text("Time, like 09:30") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(s.place, { s = s.copy(place = it) }, label = { Text("Place") }, singleLine = true)
                    OutlinedTextField(s.notes, { s = s.copy(notes = it) }, label = { Text("Notes, bookings, tickets") })
                    if (index >= 0) TextButton({ set(itin.stops.toMutableList().also { l -> l.removeAt(index) }); editing = null }) {
                        Text("Remove this stop", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton({
                    set(if (index < 0) itin.stops + s else itin.stops.toMutableList().also { l -> l[index] = s }); editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
        if (pickDate) {
            val initial = runCatching { LocalDate.parse(s.date).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
            val state = rememberDatePickerState(initialSelectedDateMillis = initial ?: System.currentTimeMillis())
            DatePickerDialog(onDismissRequest = { pickDate = false },
                confirmButton = { TextButton({
                    state.selectedDateMillis?.let { ms -> s = s.copy(date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    pickDate = false
                }) { Text("Set") } },
                dismissButton = { TextButton({ pickDate = false }) { Text("Cancel") } }) { DatePicker(state) }
        }
    }
}

private fun prettyDay(iso: String): String = runCatching {
    LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
}.getOrDefault(iso)
