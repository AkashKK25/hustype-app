package app.hushtype.keyboard

import app.hushtype.keyboard.dictation.DictationEvent
import app.hushtype.keyboard.dictation.DictationState
import app.hushtype.keyboard.dictation.DictationStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationStateMachineTest {

    private fun step(state: DictationState, vararg events: DictationEvent): DictationState =
        events.fold(state) { s, e -> DictationStateMachine.reduce(s, e) }

    @Test
    fun happyPath() {
        val end = step(
            DictationState.Idle,
            DictationEvent.LoadRequested("Parakeet"),
            DictationEvent.Ready,
            DictationEvent.StopRequested,
            DictationEvent.Finished,
        )
        assertEquals(DictationState.Idle, end)
    }

    @Test
    fun loadingShowsModelName() {
        val s = step(DictationState.Idle, DictationEvent.LoadRequested("Whisper"))
        assertEquals(DictationState.Loading("Whisper"), s)
    }

    @Test
    fun failureGoesToErrorAndCanBeDismissed() {
        val error = step(DictationState.Idle, DictationEvent.LoadRequested("m"), DictationEvent.Failed("boom"))
        assertEquals(DictationState.Error("boom"), error)
        assertEquals(DictationState.Idle, step(error, DictationEvent.Dismissed))
    }

    @Test
    fun cancelFromAnyActiveStateReturnsToIdle() {
        assertEquals(DictationState.Idle, step(DictationState.Loading("m"), DictationEvent.Cancelled))
        assertEquals(DictationState.Idle, step(DictationState.Listening, DictationEvent.Cancelled))
        assertEquals(DictationState.Idle, step(DictationState.Finishing, DictationEvent.Cancelled))
    }

    @Test
    fun invalidEventsAreIgnored() {
        assertEquals(DictationState.Idle, step(DictationState.Idle, DictationEvent.StopRequested))
        assertEquals(DictationState.Listening, step(DictationState.Listening, DictationEvent.LoadRequested("x")))
        assertEquals(DictationState.Finishing, step(DictationState.Finishing, DictationEvent.Ready))
    }

    @Test
    fun errorCanRestartLoading() {
        val s = step(DictationState.Error("x"), DictationEvent.LoadRequested("m"))
        assertEquals(DictationState.Loading("m"), s)
    }

    @Test
    fun activeStates() {
        assertTrue(DictationStateMachine.isActive(DictationState.Listening))
        assertTrue(DictationStateMachine.isActive(DictationState.Loading("m")))
        assertTrue(DictationStateMachine.isActive(DictationState.Finishing))
        assertFalse(DictationStateMachine.isActive(DictationState.Idle))
        assertFalse(DictationStateMachine.isActive(DictationState.Error("x")))
    }
}
