package app.hushtype.keyboard

import app.hushtype.keyboard.model.Hashing
import app.hushtype.keyboard.model.InstallCancelledException
import app.hushtype.keyboard.model.ModelArchive
import app.hushtype.keyboard.model.ModelInstallException
import app.hushtype.keyboard.model.ModelInstaller
import app.hushtype.keyboard.model.ModelStore
import app.hushtype.keyboard.model.TarReader
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

class ModelInstallTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("hushtype-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val files = mapOf(
        "encoder.onnx" to ByteArray(70_000) { (it % 251).toByte() },
        "tokens.txt" to "a 0\nb 1\n".toByteArray(),
    )
    private val spec = TestTar.spec("model-dir", files)

    private fun archive(
        base: String = "model-dir",
        extra: List<Pair<String, ByteArray?>> = emptyList(),
        prefix: String = "",
        omit: Set<String> = emptySet(),
    ): ByteArray {
        val entries = mutableListOf<Pair<String, ByteArray?>>(Pair("$prefix$base/", null))
        files.filterKeys { it !in omit }.forEach { (n, c) -> entries.add(Pair("$prefix$base/$n", c)) }
        entries.addAll(extra)
        return TestTar.bzip2(TestTar.build(entries))
    }

    @Test
    fun tarReaderReadsEntriesAndNormalizesNames() {
        val tar = TestTar.build(listOf(Pair("./top/", null), Pair("./top/a.txt", "hello".toByteArray()), Pair("top/b.txt", ByteArray(600))))
        val reader = TarReader(ByteArrayInputStream(tar))
        val dir = reader.nextEntry()!!
        assertTrue(dir.isDirectory)
        assertEquals("top", dir.path)
        val a = reader.nextEntry()!!
        assertEquals("top/a.txt", a.path)
        assertEquals(5, a.size)
        val buf = ByteArray(10)
        assertEquals(5, reader.readEntry(buf, 0, 10))
        assertEquals(-1, reader.readEntry(buf, 0, 10))
        val b = reader.nextEntry()!! // skips the rest of a and its padding
        assertEquals("top/b.txt", b.path)
        assertEquals(600, b.size)
        assertNull(reader.nextEntry())
    }

    @Test
    fun tarReaderHandlesGnuLongNames() {
        val longName = "top/" + "x".repeat(150) + ".txt"
        val tar = TestTar.build(listOf(Pair(longName, "data".toByteArray())), longNames = true)
        val entry = TarReader(ByteArrayInputStream(tar)).nextEntry()!!
        assertEquals(longName, entry.path)
    }

    @Test
    fun installsFromBz2Archive() {
        val store = ModelStore(root)
        assertFalse(store.isInstalled(spec))
        val progress = ArrayList<Float>()
        val data = archive()
        ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { progress.add(it) }
        assertTrue(store.isInstalled(spec))
        assertArrayEquals(files.getValue("encoder.onnx"), File(store.dir(spec), "encoder.onnx").readBytes())
        assertTrue(progress.isNotEmpty() && progress.last() > 0.9f)
        assertFalse(File(root, ".tmp-fake").exists())
    }

    @Test
    fun installsArchiveWithDotSlashPrefix() {
        val store = ModelStore(root)
        val data = archive(prefix = "./")
        ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
        assertTrue(store.isInstalled(spec))
    }

    @Test
    fun unneededFilesAreNotExtracted() {
        val store = ModelStore(root)
        val data = archive(extra = listOf(Pair("model-dir/big-fp32.onnx", ByteArray(5000)), Pair("model-dir/test_wavs/0.wav", ByteArray(100))))
        ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
        assertTrue(store.isInstalled(spec))
        assertFalse(File(store.dir(spec), "big-fp32.onnx").exists())
        assertFalse(File(store.dir(spec), "test_wavs").exists())
    }

    @Test
    fun pathTraversalEntriesAreIgnored() {
        val store = ModelStore(root)
        val data = archive(extra = listOf(Pair("model-dir/../../evil.txt", "x".toByteArray()), Pair("../evil2.txt", "x".toByteArray())))
        ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
        assertTrue(store.isInstalled(spec))
        assertFalse(File(root.parentFile, "evil.txt").exists())
        assertFalse(File(root.parentFile, "evil2.txt").exists())
        assertFalse(File(root, "evil.txt").exists())
    }

    @Test
    fun missingFileIsRejectedAndNothingIsInstalled() {
        val store = ModelStore(root)
        val data = archive(omit = setOf("tokens.txt"))
        try {
            ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
            fail("expected an exception")
        } catch (e: ModelInstallException) {
            assertTrue(e.message!!.contains("tokens.txt"))
        }
        assertFalse(store.isInstalled(spec))
        assertFalse(store.dir(spec).exists())
        assertFalse(File(root, ".tmp-fake").exists())
    }

    @Test
    fun wrongSizeIsRejected() {
        val store = ModelStore(root)
        val other = TestTar.spec("model-dir", mapOf("encoder.onnx" to ByteArray(10), "tokens.txt" to "a".toByteArray()))
        val data = archive()
        try {
            ModelInstaller(store).install(ByteArrayInputStream(data), other, data.size.toLong(), { false }) { }
            fail("expected an exception")
        } catch (e: ModelInstallException) {
            assertTrue(e.message!!.contains("wrong size"))
        }
        assertFalse(store.dir(other).exists())
    }

    @Test
    fun truncatedArchiveIsRejected() {
        val store = ModelStore(root)
        val data = archive().let { it.copyOf(it.size / 2) }
        try {
            ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
            fail("expected an exception")
        } catch (e: java.io.IOException) {
            // ModelInstallException or the bzip2 decoder's own error: both are IOExceptions
        }
        assertFalse(store.isInstalled(spec))
        assertFalse(File(root, ".tmp-fake").exists())
    }

    @Test
    fun notAnArchiveIsRejected() {
        val store = ModelStore(root)
        try {
            ModelInstaller(store).install(ByteArrayInputStream("hello world".toByteArray()), spec, 11, { false }) { }
            fail("expected an exception")
        } catch (e: ModelInstallException) {
            assertTrue(e.message!!.contains("bz2"))
        }
    }

    @Test
    fun cancellationStopsAndCleansUp() {
        val store = ModelStore(root)
        val data = archive()
        try {
            ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { true }) { }
            fail("expected cancellation")
        } catch (e: InstallCancelledException) {
            // expected
        }
        assertFalse(store.isInstalled(spec))
        assertFalse(File(root, ".tmp-fake").exists())
    }

    @Test
    fun partialFilesNeverCountAsInstalled() {
        val store = ModelStore(root)
        val data = archive()
        ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
        assertTrue(store.isInstalled(spec))
        File(store.dir(spec), "encoder.onnx").writeBytes(ByteArray(10)) // simulate corruption
        assertFalse(store.isInstalled(spec))
    }

    @Test
    fun reinstallReplacesAndDeleteRemoves() {
        val store = ModelStore(root)
        val data = archive()
        val installer = ModelInstaller(store)
        installer.install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
        installer.install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { }
        assertTrue(store.isInstalled(spec))
        assertFalse(File(root, ".trash-fake").exists())
        store.delete(spec)
        assertFalse(store.isInstalled(spec))
        assertFalse(store.dir(spec).exists())
    }

    @Test
    fun cleanupStaleRemovesLeftovers() {
        val store = ModelStore(root)
        File(root, ".tmp-x").mkdirs()
        File(root, ".trash-y").mkdirs()
        File(root, "keep").mkdirs()
        store.cleanupStale()
        assertFalse(File(root, ".tmp-x").exists())
        assertFalse(File(root, ".trash-y").exists())
        assertTrue(File(root, "keep").exists())
    }

    @Test
    fun sha256OfFile() {
        val f = File(root, "x.bin")
        f.writeText("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Hashing.sha256(f))
    }

    @Test
    fun extractRejectsEntriesOutsideTopFolder() {
        val tar = TestTar.build(listOf(Pair("other/encoder.onnx", files.getValue("encoder.onnx")), Pair("other/tokens.txt", files.getValue("tokens.txt"))))
        val target = File(root, "out")
        try {
            ModelArchive.extract(ByteArrayInputStream(tar), spec, target)
            fail("expected an exception")
        } catch (e: ModelInstallException) {
            assertTrue(e.message!!.contains("does not contain"))
        }
    }

    @Test
    fun installsRealGnuTarArchive() {
        // Same layout as the sherpa-onnx release archives: tar -cjf with a "./" prefix.
        val src = File(root, "src").also { File(it, "model-dir").mkdirs() }
        files.forEach { (n, c) -> File(src, "model-dir/$n").writeBytes(c) }
        File(src, "model-dir/test_wavs").mkdirs()
        File(src, "model-dir/test_wavs/0.wav").writeBytes(ByteArray(2000))
        val archiveFile = File(root, "real.tar.bz2")
        val ok = try {
            ProcessBuilder("tar", "-cjf", archiveFile.absolutePath, "-C", src.absolutePath, "./model-dir")
                .redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor() == 0
        } catch (e: java.io.IOException) {
            false
        }
        assumeTrue("tar is not available", ok)
        val store = ModelStore(File(root, "store"))
        archiveFile.inputStream().use {
            ModelInstaller(store).install(it, spec, archiveFile.length(), { false }) { }
        }
        assertTrue(store.isInstalled(spec))
        assertFalse(File(store.dir(spec), "test_wavs").exists())
    }
}
