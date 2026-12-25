package com.carnationcrab.aperture.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object Bracket {
    /** Stops from the metered exposure for [frames] pictures [step] apart: the middle one first, then under and over. */
    fun offsets(frames: Int, step: Double): List<Double> =
        listOf(0.0) + (1..frames / 2).flatMap { listOf(-it * step, it * step) }
}

object Names {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)

    /** Only what every file system and card reader accepts. */
    fun cleanPrefix(text: String): String = text.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }.take(16)

    /** [index] numbers the pictures of a series. */
    fun file(prefix: String, at: LocalDateTime, index: Int? = null): String =
        cleanPrefix(prefix) + stamp.format(at) + (index?.let { "_" + String.format(Locale.ROOT, "%03d", it) } ?: "")
}

object Durations {
    /** 0:07, 12:30, 1:02:05 */
    fun clock(seconds: Long): String {
        val h = seconds / 3600
        val m = seconds / 60 % 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}
