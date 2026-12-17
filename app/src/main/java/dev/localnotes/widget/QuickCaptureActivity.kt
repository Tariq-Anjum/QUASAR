package dev.localnotes.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.localnotes.R
import dev.localnotes.app
import dev.localnotes.core.model.NoteType
import dev.localnotes.ui.theme.NotesTheme
import kotlinx.coroutines.launch

/** The small pop-up the widget opens: type, save, done. Saved notes are pinned and tagged "urgent". */
class QuickCaptureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val settings by remember { mutableStateOf(app.settings.state.value) }
            NotesTheme(settings.theme) {
                var text by remember { mutableStateOf("") }
                var urgent by remember { mutableStateOf(true) }
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text(getString(R.string.quick_note_title)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = text, onValueChange = { text = it },
                                placeholder = { Text(getString(R.string.quick_note_hint)) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).focusRequester(focus),
                            )
                            Row { FilterChip(selected = urgent, onClick = { urgent = !urgent }, label = { Text(getString(R.string.urgent)) }, modifier = Modifier.padding(end = 8.dp)) }
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = text.isNotBlank(), onClick = { save(text, urgent) }) { Text(getString(R.string.save)) }
                    },
                    dismissButton = { TextButton(onClick = { finish() }) { Text(getString(R.string.cancel)) } },
                )
            }
        }
    }

    private fun save(text: String, urgent: Boolean) {
        lifecycleScope.launch {
            val lines = text.trim().lines()
            val title = lines.first().take(60)
            val body = if (lines.size > 1 || lines.first().length > 60) text.trim() else ""
            app.repo.create(NoteType.TEXT, title = title, body = body,
                tags = if (urgent) listOf("urgent") else emptyList(), pinned = urgent)
            QuickNoteWidget.refresh(this@QuickCaptureActivity)
            finish()
        }
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_TEXT = "text"
    }
}
