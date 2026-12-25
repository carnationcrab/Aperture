package com.carnationcrab.aperture

/**
 * Saves every window on screen as one PNG when APERTURE_SHOTS names a folder, for looking at a change
 * (never in CI). A sheet or dialog is drawn over the screen under it.
 */
object Shots {
    fun save(name: String) {
        val dir = System.getenv("APERTURE_SHOTS") ?: return
        java.io.File(dir).mkdirs()
        runCatching {
            val views = android.view.inspector.WindowInspector.getGlobalWindowViews().filter { it.width > 0 && it.height > 0 }
            val w = views.maxOf { it.width }; val h = views.maxOf { it.height }
            val reader = android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 1)
            val renderer = android.graphics.HardwareRenderer()
            renderer.setSurface(reader.surface)
            val node = android.graphics.RenderNode("shot")
            node.setPosition(0, 0, w, h)
            val canvas = node.beginRecording()
            for (v in views) {
                val at = IntArray(2).also { v.getLocationOnScreen(it) }
                canvas.save(); canvas.translate(at[0].toFloat(), at[1].toFloat()); v.draw(canvas); canvas.restore()
            }
            node.endRecording()
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val image = reader.acquireNextImage()
            val plane = image.planes[0]
            val bitmap = android.graphics.Bitmap.createBitmap(plane.rowStride / plane.pixelStride, h, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(plane.buffer)
            java.io.File(dir, "$name.png").outputStream().use { android.graphics.Bitmap.createBitmap(bitmap, 0, 0, w, h).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            image.close(); renderer.destroy(); reader.close()
        }.onFailure { println("shot $name failed: $it") }
    }
}
