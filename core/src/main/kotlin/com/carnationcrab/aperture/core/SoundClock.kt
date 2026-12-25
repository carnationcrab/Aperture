package com.carnationcrab.aperture.core

import kotlin.math.abs

/**
 * When sound was heard. Counting samples gives perfectly even times but drifts from the camera's clock; the
 * hardware's own times are exact on a good phone and nonsense on a bad one. This counts, leans gently towards the
 * hardware, and starts afresh after a gap.
 */
class SoundClock(private val rate: Int) {
    private var due = -1L

    /** The time of the first of [frames] samples, read at [now]. [measured] is what the hardware says, if anything. */
    fun next(frames: Int, now: Long, measured: Long?): Long {
        val length = frames * 1_000_000_000L / rate
        val latest = now - length
        val seen = measured?.takeIf { abs(it - latest) < BELIEVABLE } ?: latest
        val off = seen - due
        // Reading late looks like a gap only until the samples that were waiting have been read too.
        val at = if (due < 0 || abs(off) > GAP) seen else due + off / 64
        due = at + length
        return at
    }

    private companion object {
        const val BELIEVABLE = 500_000_000L
        const val GAP = 120_000_000L
    }
}
