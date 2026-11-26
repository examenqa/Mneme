package com.mneme.android.backup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mneme.android.data.BackupFormatException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream

internal data class BackupUiState(
    val busy: String? = null,
    val message: String? = null,
    val error: Boolean = false,
    val recoveryUnavailable: Boolean = false,
    val preview: RestorePreview? = null,
    val recoveryCopies: List<RecoveryCopy> = emptyList(),
    val libraryReplaced: Boolean = false,
)

internal class BackupViewModel(private val repository: BackupRepository) : ViewModel() {
    var state by mutableStateOf(BackupUiState())
        private set

    fun refreshRecovery() = run("Checking recovery copies", "Recovery copies could not be read.") {
        readRecoveryCopies()
    }

    fun export(open: () -> OutputStream) = run("Writing backup", "Backup could not be saved. Choose a writable location and try again.") {
        repository.export(open)
        state = state.copy(message = "Backup saved.")
    }

    fun preview(open: () -> InputStream) = run("Checking backup", "Backup could not be opened. Choose it again or try another file.") {
        state = state.copy(preview = repository.preview(open))
    }

    fun previewRecovery(copy: RecoveryCopy) = run("Checking recovery copy", "Recovery copy could not be read. Refresh the list and try again.") {
        state = state.copy(preview = repository.previewRecovery(copy))
    }

    fun cancelPreview() {
        if (state.busy == null) state = state.copy(preview = null)
    }

    fun confirmRestore() {
        val preview = state.preview ?: return
        run("Replacing learning data", "Restore failed. Your previous learning data was kept.") {
            val result = repository.restore(preview)
            val message = when (result) {
                RestoreResult.REPLACED -> "Backup restored. Check your Library before removing the recovery copy."
                RestoreResult.ALREADY_CURRENT -> "This backup already matches your learning data."
            }
            state = state.copy(
                preview = null,
                message = message,
                libraryReplaced = result == RestoreResult.REPLACED,
            )
            readRecoveryCopies()
        }
    }

    fun deleteRecovery(copy: RecoveryCopy) = run("Removing recovery copy", "Recovery copy could not be removed. Try again.") {
        repository.deleteRecovery(copy)
        state = state.copy(recoveryCopies = state.recoveryCopies.filterNot { it == copy })
        readRecoveryCopies()
    }

    fun acknowledgeReplacement() {
        state = state.copy(libraryReplaced = false)
    }

    fun pickerUnavailable() {
        state = state.copy(message = "The system file picker is unavailable.", error = true)
    }

    private suspend fun readRecoveryCopies() {
        state = try {
            state.copy(recoveryCopies = repository.recoveryCopies(), recoveryUnavailable = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            state.copy(recoveryUnavailable = true)
        }
    }

    private fun run(progress: String, fallback: String, action: suspend () -> Unit) {
        if (state.busy != null) return
        state = state.copy(busy = progress, message = null, error = false)
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RestoreConflict) {
                state = state.copy(
                    preview = null,
                    message = "Learning data changed after the preview. Check the backup again before replacing it.",
                    error = true,
                )
            } catch (invalid: BackupFormatException) {
                state = state.copy(preview = null, message = invalid.message, error = true)
            } catch (_: RecoveryUnavailable) {
                state = state.copy(
                    preview = null,
                    message = "The recovery copy expired or was removed. Choose another backup.",
                    error = true,
                )
                readRecoveryCopies()
            } catch (_: Exception) {
                state = state.copy(preview = null, message = fallback, error = true)
            } finally {
                state = state.copy(busy = null)
            }
        }
    }
}
