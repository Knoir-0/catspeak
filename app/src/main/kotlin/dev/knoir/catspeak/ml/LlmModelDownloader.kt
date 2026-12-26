package dev.knoir.catspeak.ml

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class ModelDownloadProgress(
    val modelId: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val downloadedMb: Int
        get() = (bytesDownloaded / (1024L * 1024L)).toInt()

    val totalMb: Int
        get() = (totalBytes / (1024L * 1024L)).toInt()
}

object LlmModelDownloader {
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 6
    private const val BUFFER_BYTES = 64 * 1024

    /**
     * Downloads a `.litertlm` model into app-private storage using a `.part` temp file
     * and atomic rename upon completion. Supports coroutine cancellation cleanly.
     */
    suspend fun downloadModel(
        context: Context,
        spec: LlmModelSpec,
        onProgress: (ModelDownloadProgress) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val destFile = LlmModelCatalog.modelFile(context, spec)
        val partFile = File(destFile.parentFile, "${spec.fileName}.part")

        try {
            // Check available disk space (require model size + 100 MB headroom)
            val neededBytes = (spec.downloadSizeMb.toLong() + 100L) * 1024L * 1024L
            val freeBytes = runCatching { StatFs(destFile.parentFile!!.absolutePath).availableBytes }
                .getOrDefault(Long.MAX_VALUE)
            if (freeBytes < neededBytes) {
                return@withContext Result.failure(
                    IOException("Not enough free storage (need ~${spec.downloadSizeMb + 100} MB free)."),
                )
            }

            if (partFile.exists()) partFile.delete()

            val conn = openFollowingRedirects(spec.downloadUrl)
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext Result.failure(
                        IOException("Download failed (HTTP $code). Check your internet connection."),
                    )
                }

                val contentLength = conn.contentLengthLong.takeIf { it > 0L }
                    ?: (spec.downloadSizeMb.toLong() * 1024L * 1024L)

                var downloaded = 0L
                var lastReportMs = 0L
                onProgress(ModelDownloadProgress(spec.id, 0L, contentLength))

                conn.inputStream.buffered(BUFFER_BYTES).use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 120L || downloaded >= contentLength) {
                                lastReportMs = now
                                onProgress(ModelDownloadProgress(spec.id, downloaded, contentLength))
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded < 1_000_000L) {
                    partFile.delete()
                    return@withContext Result.failure(
                        IOException("Downloaded file was unexpectedly small (${downloaded / 1024} KB)."),
                    )
                }

                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }

                onProgress(ModelDownloadProgress(spec.id, downloaded, downloaded))
                Result.success(destFile)
            } finally {
                conn.disconnect()
            }
        } catch (ce: CancellationException) {
            partFile.delete()
            throw ce
        } catch (t: Throwable) {
            partFile.delete()
            Result.failure(t)
        }
    }

    fun deleteModel(context: Context, spec: LlmModelSpec): Boolean {
        val file = LlmModelCatalog.modelFile(context, spec)
        val partFile = File(file.parentFile, "${spec.fileName}.part")
        partFile.delete()
        return !file.exists() || file.delete()
    }

    private fun openFollowingRedirects(startUrl: String): HttpURLConnection {
        var currentUrl = startUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "CatSpeak-Android/1.0")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect without Location header (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects while downloading model")
    }
}
