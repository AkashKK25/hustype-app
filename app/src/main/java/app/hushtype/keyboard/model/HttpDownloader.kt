package app.hushtype.keyboard.model

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** [retryable] = a later attempt (for example when the network is back) may succeed. */
class DownloadException(message: String, val retryable: Boolean, cause: Throwable? = null) :
    IOException(message, cause)

/**
 * Resumable HTTPS file download with cancellation. If [dest] already holds the first N bytes
 * (from an earlier interrupted attempt) only the rest is requested.
 */
class HttpDownloader(
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 30_000,
    private val allowHttp: Boolean = false, // only for tests with a local server
) {

    fun download(
        url: String,
        dest: File,
        expectedBytes: Long,
        isCancelled: () -> Boolean,
        onProgress: (downloadedBytes: Long) -> Unit,
    ) {
        dest.parentFile?.mkdirs()
        var offset = if (dest.exists()) dest.length() else 0L
        if (offset > expectedBytes) {
            dest.delete()
            offset = 0L
        }
        if (offset == expectedBytes) {
            onProgress(offset)
            return
        }

        val connection = open(url, offset)
        try {
            val code = connection.responseCode
            when {
                code == HttpURLConnection.HTTP_PARTIAL -> {
                    val range = connection.getHeaderField("Content-Range")
                    val start = range?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull()
                    if (start != null && start != offset) {
                        dest.delete()
                        throw DownloadException("The server answered with a different range", true)
                    }
                }
                code == HttpURLConnection.HTTP_OK -> offset = 0L // server ignored Range: start over
                code == 416 -> {
                    dest.delete()
                    throw DownloadException("The partial download was rejected; retrying from the start", true)
                }
                code == 429 || code in 500..599 ->
                    throw DownloadException("The server is busy (HTTP $code)", true)
                else -> throw DownloadException("Download failed (HTTP $code)", false)
            }

            val append = offset > 0L
            var downloaded = offset
            onProgress(downloaded)
            connection.inputStream.use { input ->
                FileOutputStream(dest, append).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw InstallCancelledException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        downloaded += n
                        onProgress(downloaded)
                    }
                }
            }
        } catch (e: InstallCancelledException) {
            throw e
        } catch (e: DownloadException) {
            throw e
        } catch (e: IOException) {
            throw DownloadException("Network error: ${e.message ?: e.javaClass.simpleName}", true, e)
        } finally {
            connection.disconnect()
        }

        val size = dest.length()
        when {
            size < expectedBytes ->
                throw DownloadException("The connection closed before the download finished", true)
            size > expectedBytes -> {
                dest.delete()
                throw DownloadException("The downloaded file is larger than expected", false)
            }
        }
    }

    private fun open(url: String, offset: Long): HttpURLConnection {
        var current = URL(url)
        for (hop in 0..MAX_REDIRECTS) {
            if (current.protocol != "https" && !(allowHttp && current.protocol == "http")) {
                throw DownloadException("Refusing a non-HTTPS download address", false)
            }
            val c = current.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = connectTimeoutMs
            c.readTimeout = readTimeoutMs
            c.setRequestProperty("User-Agent", "Hushtype")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0) c.setRequestProperty("Range", "bytes=$offset-")
            val code = try {
                c.responseCode
            } catch (e: IOException) {
                c.disconnect()
                throw DownloadException("Cannot connect: ${e.message ?: e.javaClass.simpleName}", true, e)
            }
            if (code in 301..308 && code != 304) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location.isNullOrBlank()) throw DownloadException("Bad redirect from the server", false)
                current = URL(current, location)
                continue
            }
            return c
        }
        throw DownloadException("Too many redirects", false)
    }

    private companion object {
        const val MAX_REDIRECTS = 6
    }
}
