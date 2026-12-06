package app.hushtype.keyboard

import app.hushtype.keyboard.model.DownloadException
import app.hushtype.keyboard.model.HttpDownloader
import app.hushtype.keyboard.model.InstallCancelledException
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class HttpDownloaderTest {

    private lateinit var server: HttpServer
    private lateinit var dir: File
    private val payload = ByteArray(300_000) { (it * 7 % 256).toByte() }
    private val rangeRequests = AtomicInteger()
    private var supportRange = true
    private var failWith = 0

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("hushtype-dl").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file") { ex ->
            if (failWith != 0) {
                ex.sendResponseHeaders(failWith, -1)
                ex.close()
                return@createContext
            }
            val range = ex.requestHeaders.getFirst("Range")
            if (range != null && supportRange) {
                rangeRequests.incrementAndGet()
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                ex.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                ex.sendResponseHeaders(206, (payload.size - start).toLong())
                ex.responseBody.use { it.write(payload, start, payload.size - start) }
            } else {
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
        }
        server.createContext("/redirect") { ex ->
            ex.responseHeaders.add("Location", "/file")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"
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
