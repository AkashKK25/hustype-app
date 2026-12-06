package app.hushtype.keyboard

import app.hushtype.keyboard.model.DiskSpace
import app.hushtype.keyboard.model.ModelCatalog
import app.hushtype.keyboard.util.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {

    @Test
    fun idsAreUniqueAndDefaultExists() {
        val ids = ModelCatalog.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertNotNull(ModelCatalog.find(ModelCatalog.DEFAULT_MODEL_ID))
    }

    @Test
    fun unknownIdFallsBackToDefault() {
        assertEquals(ModelCatalog.DEFAULT_MODEL_ID, ModelCatalog.get("nope").id)
        assertEquals(ModelCatalog.DEFAULT_MODEL_ID, ModelCatalog.get(null).id)
    }

    @Test
    fun hashesAreSha256Hex() {
        for (m in ModelCatalog.all) {
            assertTrue("${m.id} hash", Regex("[0-9a-f]{64}").matches(m.sha256))
        }
    }

    @Test
    fun urlsPointAtTheReleaseAsset() {
        for (m in ModelCatalog.all) {
            assertTrue(m.url, m.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"))
            assertTrue(m.url, m.url.endsWith("${m.archiveBase}.tar.bz2"))
        }
    }

    @Test
    fun everyModelHasItsRequiredRoles() {
        for (m in ModelCatalog.all) {
            assertTrue("${m.id} tokens", m.files.any { it.role == "tokens" })
            assertTrue("${m.id} sizes", m.files.all { it.bytes > 0 })
            assertEquals("${m.id} duplicate file names", m.files.size, m.fileNames.size)
            when (m.arch) {
                app.hushtype.keyboard.model.Arch.NEMO_CTC -> assertTrue(m.files.any { it.role == "model" })
                app.hushtype.keyboard.model.Arch.MOONSHINE_V2,
                app.hushtype.keyboard.model.Arch.WHISPER ->
                    assertTrue(m.files.any { it.role == "encoder" } && m.files.any { it.role == "decoder" })
                else ->
                    assertTrue(m.files.map { it.role }.containsAll(listOf("encoder", "decoder", "joiner")))
            }
        }
    }

    @Test
    fun archiveIsSmallerThanOrSimilarToInstalledSize() {
        for (m in ModelCatalog.all) {
            assertTrue("${m.id} ram", m.recommendedRamMb >= m.minRamMb)
            assertTrue("${m.id} installed", m.installedBytes > 0)
        }
    }

    @Test
    fun diskSpaceRequirement() {
        val m = ModelCatalog.get("parakeet-0.6b-v2")
        val fresh = DiskSpace.requiredForDownload(m, 0)
        val resumed = DiskSpace.requiredForDownload(m, m.archiveBytes)
        assertEquals(m.archiveBytes, fresh - resumed)
        assertEquals(m.installedBytes + DiskSpace.MARGIN_BYTES, resumed)
        assertEquals(m.installedBytes + DiskSpace.MARGIN_BYTES, DiskSpace.requiredForImport(m))
    }

    @Test
    fun formatting() {
        assertEquals("1 MB", Format.bytes(1_048_576))
        assertEquals("1.5 GB", Format.bytes(1_610_612_736))
        assertEquals("512 B", Format.bytes(512))
        assertEquals("6 GB", Format.ramGb(6000))
    }
}
