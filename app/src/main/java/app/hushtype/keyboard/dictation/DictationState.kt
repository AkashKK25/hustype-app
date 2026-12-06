package app.hushtype.keyboard.dictation

/** What the dictation feature is doing right now. The keyboard UI is drawn from this alone. */
sealed interface DictationState {
    data object Idle : DictationState
    data class Loading(val modelName: String) : DictationState
    data object Listening : DictationState
    data object Finishing : DictationState
    data class Error(val message: String) : DictationState
}

sealed interface DictationEvent {
    data class LoadRequested(val modelName: String) : DictationEvent
    data object Ready : DictationEvent
    data object StopRequested : DictationEvent
    data object Finished : DictationEvent
    data class Failed(val message: String) : DictationEvent
    data object Cancelled : DictationEvent
    data object Dismissed : DictationEvent
}

/** The only place where dictation states change. Pure, so it is unit tested. */
object DictationStateMachine {

    fun reduce(state: DictationState, event: DictationEvent): DictationState = when (state) {
        is DictationState.Idle -> when (event) {
            is DictationEvent.LoadRequested -> DictationState.Loading(event.modelName)
            is DictationEvent.Failed -> DictationState.Error(event.message)
            else -> state
        }
        is DictationState.Loading -> when (event) {
            is DictationEvent.Ready -> DictationState.Listening
            is DictationEvent.Cancelled -> DictationState.Idle
            is DictationEvent.Failed -> DictationState.Error(event.message)
            else -> state
        }
        is DictationState.Listening -> when (event) {
            is DictationEvent.StopRequested -> DictationState.Finishing
            is DictationEvent.Cancelled -> DictationState.Idle
            is DictationEvent.Failed -> DictationState.Error(event.message)
            else -> state
        }
        is DictationState.Finishing -> when (event) {
            is DictationEvent.Finished -> DictationState.Idle
            is DictationEvent.Cancelled -> DictationState.Idle
            is DictationEvent.Failed -> DictationState.Error(event.message)
            else -> state
        }
        is DictationState.Error -> when (event) {
            is DictationEvent.Dismissed -> DictationState.Idle
            is DictationEvent.LoadRequested -> DictationState.Loading(event.modelName)
            else -> state
        }
    }

    /** True while the microphone is in use or results are still being produced. */
    fun isActive(state: DictationState): Boolean =
        state is DictationState.Loading || state is DictationState.Listening || state is DictationState.Finishing
}
