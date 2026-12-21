package io.edgepulse.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.edgepulse.data.ExportFormat
import io.edgepulse.data.SessionEntity
import io.edgepulse.data.SessionRepository
import io.edgepulse.model.Metric
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

class ExportManager(
    private val context: Context,
    private val repository: SessionRepository,
    private val appVersion: String,
) {
    private val exportDir: File get() = File(context.cacheDir, "exports").apply { mkdirs() }

    /** Writes the session to a private file and returns it. [metrics] selects CSV columns and report rows. */
    suspend fun export(sessionId: Long, format: ExportFormat, metrics: List<Metric>): File = withContext(Dispatchers.IO) {
        val session = repository.session(sessionId) ?: throw IOException("Session no longer exists")
        // Each export gets its own folder, so two exports of one session never share a file.
        val folder = File(exportDir, UUID.randomUUID().toString()).apply { mkdirs() }
        val file = File(folder, fileName(session, format))
        try {
            when (format) {
                ExportFormat.CSV -> file.bufferedWriter().use { out ->
                    out.write(Csv.header(metrics))
                    out.write("\r\n")
                    repository.forEachSample(sessionId) { sample ->
                        out.write(Csv.row(sample, metrics))
                        out.write("\r\n")
                    }
                }
                ExportFormat.JSON -> file.bufferedWriter().use { out ->
                    val writer = JsonSessionWriter(out)
                    writer.begin(session, appVersion)
                    repository.forEachSample(sessionId) { writer.sample(it) }
                    writer.end()
                }
                ExportFormat.PDF -> {
                    val stats = SessionStats(session.sampleCount)
                    repository.forEachSample(sessionId) { stats.add(it) }
                    file.outputStream().use { PdfReport(session, stats, metrics, appVersion).writeTo(it) }
                }
            }
        } catch (e: Exception) {
            discard(file)
            throw e
        }
        file
    }

    /** Removes a finished export and the folder made for it. */
    fun discard(file: File) {
        file.delete()
        file.parentFile?.takeIf { it.parentFile == exportDir }?.delete()
    }

    suspend fun summarise(session: SessionEntity): SessionStats = withContext(Dispatchers.IO) {
        SessionStats(session.sampleCount).also { stats -> repository.forEachSample(session.id) { stats.add(it) } }
    }

    /** Copies an export into Downloads/EdgePulse and returns the name it was saved under. */
    suspend fun saveToDownloads(file: File, format: ExportFormat): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, format.mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/EdgePulse")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create a file in Downloads")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("Could not open the file in Downloads")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: file.name
    }

    fun shareIntent(file: File, format: ExportFormat): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null)
    }

    /** Removes exports left in the cache by earlier runs. */
    fun clearCache() {
        exportDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    companion object {
        fun fileName(session: SessionEntity, format: ExportFormat): String =
            safeName(session.name) + "." + format.extension

        /** Keeps letters, digits, space, dot, dash and underscore; everything else becomes an underscore. */
        fun safeName(name: String): String {
            val cleaned = name.trim().map { if (it.isLetterOrDigit() || it in " .-_") it else '_' }.joinToString("")
            return cleaned.trim('.', ' ').take(80).ifEmpty { "session" }
        }
    }
}
