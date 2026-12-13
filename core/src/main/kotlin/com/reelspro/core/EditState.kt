package com.reelspro.core

/** Non-destructive edit description of one project in phase 1. */
data class EditState(
    val trimStartMs: Long,
    val trimEndMs: Long,
    val aspect: AspectPreset = AspectPreset.PORTRAIT_9_16,
    val mode: FrameMode = FrameMode.CROP,
    val pan: Float = 0.5f,
) {
    val trimDurationMs: Long get() = trimEndMs - trimStartMs

    companion object {
        fun initial(durationMs: Long) = EditState(trimStartMs = 0L, trimEndMs = durationMs)
    }
}

object Trim {
    const val MIN_LENGTH_MS = 500L

    /**
     * Keeps a trim range valid: inside 0..duration and at least [minLengthMs] long.
     * When the requested range is too short, the handle that moved ([movedStart]) yields.
     */
    fun clamp(
        startMs: Long,
        endMs: Long,
        durationMs: Long,
        movedStart: Boolean,
        minLengthMs: Long = MIN_LENGTH_MS,
    ): Pair<Long, Long> {
        if (durationMs <= 0L) return 0L to 0L
        val minLen = minLengthMs.coerceAtMost(durationMs)
        var s = startMs.coerceIn(0L, durationMs)
        var e = endMs.coerceIn(0L, durationMs)
        if (e - s < minLen) {
            if (movedStart) {
                s = (e - minLen).coerceAtLeast(0L)
                e = s + minLen
            } else {
                e = (s + minLen).coerceAtMost(durationMs)
                s = e - minLen
            }
        }
        return s to e
    }
}
