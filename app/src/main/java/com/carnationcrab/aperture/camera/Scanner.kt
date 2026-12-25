package com.carnationcrab.aperture.camera

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class Code(val text: String, val kind: String)

/** Reads QR codes and barcodes, one frame at a time, dropping what it has no time for. */
class Scanner(private val onCode: (Code) -> Unit) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "scanner").apply { isDaemon = true } }
    private val busy = AtomicBoolean()
    private val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.TRY_HARDER to true)) }
    private var round = 0

    fun look(luma: ByteArray, width: Int, height: Int) {
        if (!busy.compareAndSet(false, true)) return
        worker.execute {
            try {
                read(luma, width, height)?.let(onCode)
            } finally {
                busy.set(false)
            }
        }
    }

    fun read(luma: ByteArray, width: Int, height: Int): Code? {
        val plain: LuminanceSource = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
        // Every third look is for light codes on dark.
        val source = if (round++ % 3 == 2) plain.invert() else plain
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).let { Code(it.text, it.barcodeFormat.name.replace('_', ' ')) }
        } catch (_: NotFoundException) {
            null
        } finally {
            reader.reset()
        }
    }
}
