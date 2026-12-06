package app.hushtype.keyboard

import androidx.test.platform.app.InstrumentationRegistry
import app.hushtype.keyboard.model.ModelCatalog
import app.hushtype.keyboard.settings.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PrefsInstrumentedTest {

    private val prefs: Prefs get() = Prefs.get(InstrumentationRegistry.getInstrumentation().targetContext)

    @Before
    fun clear() {
        prefs.raw.edit().clear().commit()
    }

    @After
    fun clearAgain() {
        prefs.raw.edit().clear().commit()
    }

    @Test
    fun defaultsAreTheDocumentedOnes() {
        assertEquals(ModelCatalog.DEFAULT_MODEL_ID, prefs.modelId)
        assertEquals("system", prefs.theme)
        assertFalse("haptics are off by default", prefs.hapticsEnabled)
        assertTrue(prefs.autoCapitalize)
        assertTrue(prefs.voiceCommands)
        assertTrue(prefs.liveText)
        assertTrue(prefs.autoStop)
        assertEquals(10, prefs.autoStopSeconds)
        assertEquals(600, prefs.pauseMs)
        assertEquals(5, prefs.idleUnloadMinutes)
        assertEquals("auto", prefs.language)
        assertTrue(prefs.wifiOnly)
        assertTrue(prefs.verifyChecksums)
        assertFalse(prefs.onboardingDone)
        assertFalse(prefs.hasChosenModel)
    }

    @Test
    fun valuesPersistAndAreClamped() {
        prefs.modelId = "whisper-tiny"
        assertTrue(prefs.hasChosenModel)
        assertEquals("whisper-tiny", prefs.modelId)

        prefs.raw.edit().putString(Prefs.AUTO_STOP_SECONDS, "1").putString(Prefs.PAUSE_MS, "99999").commit()
        assertEquals("too small values are raised to the minimum", 3, prefs.autoStopSeconds)
        assertEquals("too large values are lowered to the maximum", 2000, prefs.pauseMs)

        prefs.raw.edit().putString(Prefs.AUTO_STOP_SECONDS, "garbage").commit()
        assertEquals(10, prefs.autoStopSeconds)
    }

    @Test
    fun loadingMarkerCanBeSetAndCleared() {
        prefs.loadingModelId = "x"
        assertEquals("x", prefs.loadingModelId)
        prefs.loadingModelId = null
        assertNull(prefs.loadingModelId)
    }
}
