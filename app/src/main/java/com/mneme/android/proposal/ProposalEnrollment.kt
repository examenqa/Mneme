package com.mneme.android.proposal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ProposalEnrollment(client: ProposalClient) {
    if (!client.configured) return
    var token by remember { mutableStateOf("") }
    var enrolled by remember { mutableStateOf(client.available) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun changeEnrollment(operation: suspend () -> Unit) {
        saving = true
        error = false
        scope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = true
            } finally {
                enrolled = client.available
                saving = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Proposal access", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(if (enrolled) "This device has an installation code." else "Enter the private installation code to request proposals.")
        OutlinedTextField(
            value = token,
            onValueChange = { if (it.length <= 43) token = it },
            label = { Text("Installation code") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
            enabled = !saving,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                val submitted = token
                token = ""
                changeEnrollment { client.enroll(submitted) }
            },
            enabled = !saving && isInstallationToken(token),
        ) { Text(if (enrolled) "Replace code" else "Save code") }
        if (enrolled) {
            TextButton(onClick = { changeEnrollment { client.forget() } }, enabled = !saving) { Text("Remove code") }
        }
        if (error) Text("Couldn’t update the installation code.", color = MaterialTheme.colorScheme.error)
    }
}
