package com.mneme.android.backup

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.text.DateFormat
import java.util.Date

@Composable
internal fun BackupSettings(
    model: BackupViewModel,
    hasOpenEditor: Boolean,
    modifier: Modifier = Modifier,
) {
    val state = model.state
    val resolver = LocalContext.current.applicationContext.contentResolver
    val exportDocument = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        uri?.let { model.export { resolver.openOutputStream(it, "wt") ?: throw IOException() } }
    }
    val importDocument = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        uri?.let { model.preview { resolver.openInputStream(it) ?: throw IOException() } }
    }
    LaunchedEffect(model) { model.refreshRecovery() }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider()
        Text("Backup and restore", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text("Backups contain readable personal learning data. Choose a private location when exporting.")
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = {
                    try {
                        exportDocument.launch("mneme-backup.json")
                    } catch (_: ActivityNotFoundException) {
                        model.pickerUnavailable()
                    }
                },
                enabled = state.busy == null,
            ) { Text("Export backup") }
            OutlinedButton(
                onClick = {
                    try {
                        importDocument.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                    } catch (_: ActivityNotFoundException) {
                        model.pickerUnavailable()
                    }
                },
                enabled = state.busy == null,
            ) { Text("Restore backup") }
        }
        state.busy?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        state.message?.let {
            Text(
                it,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (state.recoveryUnavailable) {
            Text("Recovery copies could not be read.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = model::refreshRecovery, enabled = state.busy == null) { Text("Retry") }
        }
        if (state.recoveryCopies.isNotEmpty()) {
            Text("Private recovery copies", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Text("After checking the restored library, remove its recovery copy. Copies expire after seven days.")
        }
        for (copy in state.recoveryCopies) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(DateFormat.getDateTimeInstance().format(Date(copy.createdAtMillis)))
                TextButton(onClick = { model.previewRecovery(copy) }, enabled = state.busy == null) {
                    Text("Preview recovery")
                }
                TextButton(onClick = { model.deleteRecovery(copy) }, enabled = state.busy == null) {
                    Text("I checked my library · Remove copy")
                }
            }
        }
    }

    state.preview?.let { preview ->
        AlertDialog(
            onDismissRequest = model::cancelPreview,
            title = { Text("Replace learning data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Current library\n${preview.current.label()}")
                    Text("Backup\n${preview.incoming.label()}")
                    Text("Restoring replaces your learning data. Mneme saves a private copy of the current library first.")
                    if (hasOpenEditor) Text("Replacing the library also discards unsaved note edits.")
                    state.busy?.let { Text(it) }
                }
            },
            confirmButton = {
                Button(onClick = model::confirmRestore, enabled = state.busy == null) { Text("Replace library") }
            },
            dismissButton = {
                TextButton(onClick = model::cancelPreview, enabled = state.busy == null) { Text("Cancel") }
            },
        )
    }
}

private fun BackupCounts.label() =
    "$concepts notes · $drafts drafts · $questions questions · $reviews reviews"
