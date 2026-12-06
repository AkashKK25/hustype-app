package app.hushtype.keyboard

import androidx.test.platform.app.InstrumentationRegistry
import app.hushtype.keyboard.model.InstallCancelledException
import app.hushtype.keyboard.model.ModelInstaller
import app.hushtype.keyboard.model.ModelStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

/** Runs the real archive extraction (bzip2 + tar) on a device/emulator, with Android's file system. */
class ModelInstallInstrumentedTest {

    private lateinit var root: File
    private val files = mapOf(
        "encoder.onnx" to ByteArray(200_000) { (it % 241).toByte() },
        "tokens.txt" to "a 0\nb 1\n".toByteArray(),
    )
    private val spec = TestTar.spec("model-dir", files)

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(ctx.cacheDir, "hushtype-it-${System.nanoTime()}").also { it.mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun archive(): ByteArray {
        val entries = mutableListOf<Pair<String, ByteArray?>>(Pair("./model-dir/", null))
        files.forEach { (n, c) -> entries.add(Pair("./model-dir/$n", c)) }
        entries.add(Pair("./model-dir/test_wavs/0.wav", ByteArray(3000)))
        return TestTar.bzip2(TestTar.build(entries))
    }

    @Test
    fun installsAndRemovesAModel() {
        val store = ModelStore(root)
        val data = archive()
        val progress = ArrayList<Float>()
        ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { false }) { progress.add(it) }

        assertTrue(store.isInstalled(spec))
        assertArrayEquals(files.getValue("encoder.onnx"), File(store.dir(spec), "encoder.onnx").readBytes())
        assertFalse("unneeded files must not be extracted", File(store.dir(spec), "test_wavs").exists())
        assertTrue(progress.isNotEmpty())

        store.delete(spec)
        assertFalse(store.isInstalled(spec))
        assertFalse(store.dir(spec).exists())
    }

    @Test
    fun cancelledInstallLeavesNothingBehind() {
        val store = ModelStore(root)
        val data = archive()
        try {
            ModelInstaller(store).install(ByteArrayInputStream(data), spec, data.size.toLong(), { true }) { }
            fail("expected cancellation")
        } catch (_: InstallCancelledException) {
            // expected
        }
        assertFalse(store.isInstalled(spec))
        assertEquals(emptyList<String>(), root.list()!!.filter { it.startsWith(".tmp-") })
    }

    @Test
    fun interruptedInstallIsCleanedUp() {
        val store = ModelStore(root)
        File(root, ".tmp-left-over").mkdirs()
        File(root, ".trash-left-over").mkdirs()
        store.cleanupStale()
        assertEquals(0, root.list()!!.size)
    }
}
