package com.mneme.android.data

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.CodingErrorAction

@Serializable
data class BackupSnapshot(
    @Required val formatVersion: Int = 1,
    val sources: List<SourceEntity>,
    val captures: List<CaptureEntity>,
    val drafts: List<DraftEntity>,
    val draftQuestions: List<DraftQuestionEntity>,
    val concepts: List<ConceptEntity>,
    val conceptRevisions: List<ConceptRevisionEntity>,
    val revisionSources: List<RevisionSourceEntity>,
    val questions: List<QuestionEntity>,
    val questionRevisions: List<QuestionRevisionEntity>,
    val schedules: List<QuestionScheduleEntity>,
    val reviewEvents: List<ReviewEventEntity>,
    val sessions: List<ReviewSessionEntity>,
    val sessionQuestions: List<ReviewSessionQuestionEntity>,
    val conceptTags: List<ConceptTagEntity>,
    val settings: List<SettingEntity>,
)

class BackupFormatException(message: String) : IllegalArgumentException(message)

internal const val BACKUP_RECORD_LIMIT = 50_000
internal const val BACKUP_FIELD_LIMIT = MAX_LEARNING_TEXT_LENGTH
internal const val BACKUP_VERSION = 1
internal const val INVALID_DOCUMENT = "Choose a complete Mneme JSON backup."
internal const val UNSUPPORTED_BACKUP = "This version of Mneme cannot open that backup format."
internal const val TOO_MANY_RECORDS = "This backup has too many records for the pilot."
private const val OVERSIZED_FIELD = "This backup has an oversized field."

@OptIn(ExperimentalSerializationApi::class)
object BackupFormat {
    const val MAX_BYTES = 25 * 1024 * 1024
    val portableSettingKeys: Set<String> = setOf("session-size")

    private val json = Json { encodeDefaults = true }

    fun encode(snapshot: BackupSnapshot): ByteArray {
        validateBackup(snapshot, portableSettingKeys)
        return BoundedBackupBytes().apply { json.encodeToStream(snapshot, this) }.toByteArray()
    }

    fun decode(input: InputStream): BackupSnapshot {
        val bytes = try {
            BoundedBackupBytes().apply { input.copyTo(this) }.toByteArray()
        } catch (_: IOException) {
            throw BackupFormatException("Mneme could not read that file. Select the backup again.")
        }
        val snapshot = try {
            BackupDocumentCheck().validate(bytes)
            json.decodeFromStream<BackupSnapshot>(bytes.inputStream())
        } catch (_: IOException) {
            throw BackupFormatException(INVALID_DOCUMENT)
        } catch (_: SerializationException) {
            throw BackupFormatException(INVALID_DOCUMENT)
        } catch (_: IllegalStateException) {
            throw BackupFormatException(INVALID_DOCUMENT)
        }
        validateBackup(snapshot, portableSettingKeys)
        return snapshot
    }
}

private class BoundedBackupBytes : ByteArrayOutputStream() {
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        requireBackup(length <= BackupFormat.MAX_BYTES - size(), "The backup exceeds the 25 MiB pilot limit.")
        super.write(bytes, offset, length)
    }

    override fun write(value: Int) {
        requireBackup(size() < BackupFormat.MAX_BYTES, "The backup exceeds the 25 MiB pilot limit.")
        super.write(value)
    }
}

// Check key uniqueness and the document's resource bounds before the typed decoder allocates records.
private class BackupDocumentCheck {
    private var records = 0

    fun validate(bytes: ByteArray) {
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        val input = BackupCharacterReader(InputStreamReader(bytes.inputStream(), utf8))
        JsonReader(input).use { reader ->
            var version: Int? = null
            readObject(reader) { key ->
                if (key == "formatVersion") {
                    requireBackup(reader.peek() == JsonToken.NUMBER, INVALID_DOCUMENT)
                    version = reader.nextString().toIntOrNull() ?: throw BackupFormatException(INVALID_DOCUMENT)
                } else {
                    scanValue(reader, depth = 1)
                }
            }
            requireBackup(reader.peek() == JsonToken.END_DOCUMENT && version != null, INVALID_DOCUMENT)
            requireBackup(version == BACKUP_VERSION, UNSUPPORTED_BACKUP)
        }
    }

    private fun scanValue(reader: JsonReader, depth: Int) {
        requireBackup(depth <= 6, INVALID_DOCUMENT)
        when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> readObject(reader) { scanValue(reader, depth + 1) }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                while (reader.hasNext()) {
                    if (depth == 1) {
                        records++
                        requireBackup(records <= BACKUP_RECORD_LIMIT, TOO_MANY_RECORDS)
                    }
                    scanValue(reader, depth + 1)
                }
                reader.endArray()
            }
            JsonToken.STRING, JsonToken.NUMBER ->
                requireBackup(reader.nextString().length <= BACKUP_FIELD_LIMIT, OVERSIZED_FIELD)
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.NULL -> reader.nextNull()
            else -> throw BackupFormatException(INVALID_DOCUMENT)
        }
    }

    private fun readObject(reader: JsonReader, readMember: (String) -> Unit) {
        val keys = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            requireBackup(key.length <= 64 && keys.size < 24, INVALID_DOCUMENT)
            requireBackup(keys.add(key), "This backup contains a repeated JSON property.")
            readMember(key)
        }
        reader.endObject()
    }
}

// Stop an oversized token before JsonReader builds a large string from its input buffer.
private class BackupCharacterReader(private val reader: Reader) : Reader() {
    private var quoted = false
    private var escaped = false
    private var tokenLength = 0

    override fun read(chars: CharArray, offset: Int, length: Int): Int {
        val read = reader.read(chars, offset, length)
        for (index in offset until offset + read) {
            val character = chars[index]
            if (quoted) {
                if (character == '"' && !escaped) {
                    quoted = false
                    tokenLength = 0
                } else {
                    // The longest JSON escape of a UTF-16 code unit is six characters.
                    requireBackup(++tokenLength <= BACKUP_FIELD_LIMIT * 6, OVERSIZED_FIELD)
                    escaped = character == '\\' && !escaped
                }
            } else {
                when (character) {
                    '"' -> {
                        quoted = true
                        tokenLength = 0
                    }
                    '{', '}', '[', ']', ',', ':', ' ', '\t', '\r', '\n' -> tokenLength = 0
                    else -> requireBackup(++tokenLength <= 64, OVERSIZED_FIELD)
                }
            }
        }
        return read
    }

    override fun close() = reader.close()
}

internal fun requireBackup(condition: Boolean, message: String) {
    if (!condition) throw BackupFormatException(message)
}
