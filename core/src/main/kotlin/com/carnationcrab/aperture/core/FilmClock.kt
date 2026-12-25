package com.carnationcrab.aperture.core

/**
 * Where a moment lands in a film with pauses. Everything is judged by when it happened, in microseconds, not by when
 * it arrives: what was seen before a pause and comes out of the encoder after it still belongs to the film.
 */
class FilmClock {
    private class Gap(val from: Long, var to: Long = Long.MAX_VALUE)

    private val gaps = mutableListOf<Gap>()
    private var base = NONE
    private var end = Long.MAX_VALUE

    val started get() = base != NONE

    /** The film, or its next file, begins with the picture seen at [at]. */
    fun start(at: Long) { base = at }
    fun startAgain() { base = NONE }
    fun stop(at: Long) { end = at }
    fun pause(at: Long) { if (gaps.lastOrNull()?.to != Long.MAX_VALUE) gaps += Gap(at) }
    fun resume(at: Long) { gaps.lastOrNull()?.let { if (it.to == Long.MAX_VALUE) it.to = at } }

    fun wants(at: Long): Boolean = at <= end && gaps.none { at > it.from && at < it.to }

    /** How many pauses lie before [at]: when it changes, the picture needs a fresh start. */
    fun pausesBefore(at: Long): Int = gaps.count { it.to <= at }

    /** Time into this file, or null for what came before it. */
    fun place(at: Long): Long? {
        if (!started) return null
        return (at - base - gaps.filter { it.to <= at && it.from >= base }.sumOf { it.to - it.from }).takeIf { it >= 0 }
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
