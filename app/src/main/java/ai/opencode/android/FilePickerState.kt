package ai.opencode.android

/** Tracks an Android picker across activity recreation; results must never go to a newer request. */
internal class FilePickerState(inFlight: Boolean = false) {
    var inFlight: Boolean = inFlight
        private set

    fun begin(): Boolean {
        if (inFlight) return false
        inFlight = true
        return true
    }

    fun complete() { inFlight = false }
}
