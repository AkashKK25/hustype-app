package app.hushtype.keyboard

import app.hushtype.keyboard.model.DownloadException
import app.hushtype.keyboard.model.HttpDownloader
import app.hushtype.keyboard.model.InstallCancelledException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/**
 * A tiny HTTP/1.1 server on a plain socket. (The JDK's com.sun.net.httpserver is not visible to the Kotlin
 * compiler in Android unit tests, so the test server only uses java.net.)
 */
private class TinyHttpServer(private val handler: (path: String, range: String?) -> Reply) {

    class Reply(val status: Int, val headers: Map<String, String> = emptyMap(), val body: ByteArray = ByteArray(0))

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort

    init {
        Thread {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                Thread { serve(client) }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun serve(client: Socket) {
        client.use {
            try {
                val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val requestLine = input.readLine() ?: return
                val path = requestLine.split(" ").getOrElse(1) { "/" }
                var range: String? = null
                while (true) {
                    val line = input.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) range = line.substring(6).trim()
                }
                val reply = handler(path, range)
                val head = StringBuilder("HTTP/1.1 ${reply.status} ${reason(reply.status)}\r\n")
                reply.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
                head.append("Content-Length: ${reply.body.size}\r\nConnection: close\r\n\r\n")
                val out = client.getOutputStream()
                out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                out.write(reply.body)
                out.flush()
            } catch (e: IOException) {
                // the client may hang up early (cancellation tests); that is fine
            }
        }
    }

    private fun reason(status: Int) = when (status) {
        200 -> "OK"
        206 -> "Partial Content"
        302 -> "Found"
        404 -> "Not Found"
        503 -> "Service Unavailable"
        else -> "Status"
    }

    fun stop() {
        socket.close()
    }
}

class HttpDownloaderTest {

    private lateinit var server: TinyHttpServer
    private lateinit var dir: File
    private val payload = ByteArray(300_000) { (it * 7 % 256).toByte() }
    private val rangeRequests = AtomicInteger()

    @Volatile private var supportRange = true
    @Volatile private var failWith = 0

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("hushtype-dl").toFile()
        server = TinyHttpServer { path, range ->
            when {
                path == "/redirect" -> TinyHttpServer.Reply(302, mapOf("Location" to "/file"))
                path != "/file" -> TinyHttpServer.Reply(404)
                failWith != 0 -> TinyHttpServer.Reply(failWith)
                range != null && supportRange -> {
                    rangeRequests.incrementAndGet()
                    val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                    TinyHttpServer.Reply(
                        206,
                        mapOf("Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}"),
                        payload.copyOfRange(start, payload.size),
                    )
                }
                else -> TinyHttpServer.Reply(200, body = payload)
            }
        }
    }

    @After
    fun tearDown() {
        server.stop()
        dir.deleteRecursively()
    }

    private fun url(path: String) = "http://127.0.0.1:${server.port}$path"
    private val downloader get() = HttpDownloader(allowHttp = true)

    @Test
    fun downloadsAFile() {
        val dest = File(dir, "a.part")
        downloader.download(url("/file"), dest, payload.size.toLong(), { false }) { }
        assertArrayEquals(payload, dest.readBytes())
    }

    @Test
    fun followsRedirects() {
        val dest = File(dir, "a.part")
        downloader.download(url("/redirect"), dest, payload.size.toLong(), { false }) { }
        assertArrayEquals(payload, dest.readBytes())
    }

    @Test
    fun resumesAPartialDownload() {
        val dest = File(dir, "a.part")
        dest.writeBytes(payload.copyOf(100_000))
        var last = 0L
        downloader.download(url("/file"), dest, payload.size.toLong(), { false }) { last = it }
        assertArrayEquals(payload, dest.readBytes())
        assertEquals(1, rangeRequests.get())
        assertEquals(payload.size.toLong(), last)
    }

    @Test
    fun restartsWhenServerIgnoresRange() {
        supportRange = false
        val dest = File(dir, "a.part")
        dest.writeBytes(ByteArray(1000) { 1 })
        downloader.download(url("/file"), dest, payload.size.toLong(), { false }) { }
        assertArrayEquals(payload, dest.readBytes())
    }

    @Test
    fun alreadyCompleteFileIsNotDownloadedAgain() {
        val dest = File(dir, "a.part")
        dest.writeBytes(payload)
        downloader.download(url("/file"), dest, payload.size.toLong(), { false }) { }
        assertEquals(0, rangeRequests.get())
    }

    @Test
    fun cancellationStops() {
        val dest = File(dir, "a.part")
        try {
            downloader.download(url("/file"), dest, payload.size.toLong(), { true }) { }
            fail("expected cancellation")
        } catch (e: InstallCancelledException) {
            // expected
        }
    }

    @Test
    fun serverErrorIsRetryable() {
        failWith = 503
        try {
            downloader.download(url("/file"), File(dir, "a.part"), payload.size.toLong(), { false }) { }
            fail("expected an exception")
        } catch (e: DownloadException) {
            assertTrue(e.retryable)
        }
    }

    @Test
    fun notFoundIsNotRetryable() {
        failWith = 404
        try {
            downloader.download(url("/file"), File(dir, "a.part"), payload.size.toLong(), { false }) { }
            fail("expected an exception")
        } catch (e: DownloadException) {
            assertFalse(e.retryable)
        }
    }

    @Test
    fun wrongExpectedSizeIsReported() {
        val dest = File(dir, "a.part")
        try {
            downloader.download(url("/file"), dest, payload.size.toLong() + 10, { false }) { }
            fail("expected an exception")
        } catch (e: DownloadException) {
            assertTrue(e.retryable) // looks like an early close: a retry may complete it
        }
    }

    @Test
    fun httpIsRefusedByDefault() {
        try {
            HttpDownloader().download(url("/file"), File(dir, "a.part"), payload.size.toLong(), { false }) { }
            fail("expected an exception")
        } catch (e: DownloadException) {
            assertFalse(e.retryable)
        }
    }
}
