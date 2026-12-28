package com.pianotrainer.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.pianotrainer.app.data.SongSound

/** Asks for a tempo in beats per minute; only numbers in [range] can be set. */
@Composable
fun TempoDialog(current: Int, range: IntRange, note: String, onDismiss: () -> Unit, onSet: (Int) -> Unit) {
    // The old number is selected, so typing replaces it.
    var text by remember { mutableStateOf(TextFieldValue("$current", TextRange(0, "$current".length))) }
    val value = text.text.toIntOrNull()?.takeIf { it in range }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val set = { value?.let(onSet); Unit }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tempo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    text, { new -> if (new.text.length <= 3 && new.text.all(Char::isDigit)) text = new },
                    Modifier.focusRequester(focus), singleLine = true, isError = value == null,
                    label = { Text("Beats per minute") }, supportingText = { Text("${range.first} to ${range.last}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { set() }),
                )
                Text(note, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = set, enabled = value != null) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Phone, piano or both. */
@Composable
fun SongSoundPicker(selected: SongSound, onPick: (SongSound) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SongSound.entries.forEach { s -> FilterChip(selected == s, { onPick(s) }, { Text(s.label) }) }
    }
}
