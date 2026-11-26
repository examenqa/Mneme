package com.mneme.android.backup

import android.content.Context
import android.util.AtomicFile
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.time.Clock
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val COPY_ID = "copyId"
private val retentionMillis = TimeUnit.DAYS.toMillis(7)

internal data class RecoveryCopy(val id: String, val createdAtMillis: Long)

internal class RecoveryUnavailable : IOException()

internal class RecoveryStore(
    context: Context,
    private val clock: Clock = Clock.systemUTC(),
    private val scheduleCleanup: (String) -> Unit = { id ->
        val work = OneTimeWorkRequestBuilder<RecoveryCleanupWorker>()
            .setInputData(workDataOf(COPY_ID to id))
            .setInitialDelay(retentionMillis, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueue(work).result.get()
    },
) {
    private val directory = File(context.noBackupFilesDir, "learning-recovery")
    private val namePattern = Regex("([0-9]{1,19})-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json")

    fun save(bytes: ByteArray) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Recovery storage is unavailable")
        val createdAt = clock.millis()
        val copy = RecoveryCopy("$createdAt-${UUID.randomUUID()}.json", createdAt)
        // Queue expiration before creation so a process interruption cannot leave an unscheduled copy.
        scheduleCleanup(copy.id)
        val file = atomicFile(copy.id)
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
            if (file.baseFile.length() != bytes.size.toLong()) throw IOException("Recovery copy was incomplete")
        } catch (failure: Exception) {
            file.failWrite(output)
            file.delete()
            throw failure
        }
    }

    fun list(): List<RecoveryCopy> {
        if (!directory.exists()) return emptyList()
        val files = directory.listFiles() ?: throw IOException("Recovery copies could not be read")
        return files.mapNotNull { parse(it.name.removeSuffix(".new").removeSuffix(".bak")) }
            .distinctBy(RecoveryCopy::id)
            .filter { copy ->
                if (expired(copy)) {
                    atomicFile(copy.id).delete()
                    false
                } else {
                    atomicFile(copy.id).baseFile.isFile
                }
            }
            .sortedByDescending(RecoveryCopy::createdAtMillis)
    }

    fun open(copy: RecoveryCopy): InputStream = availableFile(copy).openRead()

    fun requireAvailable(copy: RecoveryCopy) {
        availableFile(copy)
    }

    private fun availableFile(copy: RecoveryCopy): AtomicFile {
        val stored = parse(copy.id) ?: throw RecoveryUnavailable()
        if (expired(stored)) throw RecoveryUnavailable()
        val file = atomicFile(stored.id)
        if (!file.baseFile.isFile) throw RecoveryUnavailable()
        return file
    }

    fun delete(copy: RecoveryCopy) {
        val file = atomicFile(copy.id)
        file.delete()
        if (exists(file.baseFile)) throw IOException("Recovery copy could not be removed")
    }

    fun expire(id: String): Boolean {
        val copy = parse(id) ?: return true
        if (!exists(atomicFile(copy.id).baseFile)) return true
        if (!expired(copy)) return false
        delete(copy)
        return true
    }

    private fun expired(copy: RecoveryCopy): Boolean = clock.millis() - copy.createdAtMillis >= retentionMillis

    private fun parse(id: String): RecoveryCopy? {
        val timestamp = namePattern.matchEntire(id)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return RecoveryCopy(id, timestamp)
    }

    private fun atomicFile(id: String): AtomicFile {
        requireNotNull(parse(id))
        return AtomicFile(File(directory, id))
    }

    private fun exists(file: File): Boolean = file.exists() ||
        File(directory, file.name + ".new").exists() ||
        File(directory, file.name + ".bak").exists()
}

class RecoveryCleanupWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val id = inputData.getString(COPY_ID) ?: return Result.failure()
        return try {
            if (RecoveryStore(applicationContext).expire(id)) Result.success() else Result.retry()
        } catch (_: IOException) {
            Result.retry()
        }
    }
}
