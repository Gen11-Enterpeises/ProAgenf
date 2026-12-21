package com.personalguardian.accountability.voice

/**
 * A tiny in-process broadcast of "what is the voice conversation doing right
 * now" — set by whichever screen owns the live conversation (AiTutorActivity,
 * when opened in auto-listen mode) and observed by both the floating
 * companion (its on-screen bubble glows/pulses to match) and that same
 * activity's own HUD orb, so both can react independently without needing a
 * direct reference to each other.
 *
 * Deliberately just an in-memory singleton, not a service or broadcast — both
 * sides always run in this app's own process, so nothing heavier is needed.
 * Supports more than one observer (unlike a single settable callback) because
 * the floater and the activity's own orb are both listening at once whenever
 * a voice conversation screen is on top of the floater's overlay window.
 */
object JarvisVoiceState {

    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    @Volatile
    var state: State = State.IDLE
        private set

    private val listeners = mutableSetOf<(State) -> Unit>()

    /** Registers [listener] and immediately replays the current state, so a
     * late-attaching observer isn't stuck showing stale idle. Keep the same
     * lambda instance to [removeListener] it later (e.g. in onDestroy/hide). */
    fun addListener(listener: (State) -> Unit) {
        listeners.add(listener)
        listener(state)
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners.remove(listener)
    }

    fun update(newState: State) {
        state = newState
        listeners.toList().forEach { it(newState) }
    }
}
