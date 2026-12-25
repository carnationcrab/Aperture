package com.carnationcrab.aperture.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.carnationcrab.aperture.camera.CameraEngine
import com.carnationcrab.aperture.camera.Format
import com.carnationcrab.aperture.camera.Shot
import com.carnationcrab.aperture.core.Aspect
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** A picture or film taken with this app. A RAW and the picture beside it are one. */
data class Taken(val name: String, val uri: Uri, val mime: String, val raw: Uri?, val at: Long, val width: Int, val height: Int, val bytes: Long) {
    val film get() = mime.startsWith("video")
    val onlyRaw get() = mime == DNG
    val all get() = listOfNotNull(uri, raw)

    companion object {
        const val DNG = "image/x-adobe-dng"
    }
}

/** What is added to a finished picture on its way to a file. */
data class Finish(val aspect: Aspect = Aspect.FULL, val quality: Int = 97, val artist: String = "", val copyright: String = "", val mono: Boolean = false)

/**
 * The pictures themselves, in DCIM/Camera, where every gallery looks for them. An app needs no storage
 * permission for files it made itself, so none is asked for.
 */
class Roll(context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    /** Files a picture and its RAW under one name. Returns where the one to look at is. */
    fun keep(shot: Shot, name: String, finish: Finish): Uri {
        var shown: Uri? = null
        shot.picture?.let { bytes ->
            // Whatever goes wrong in finishing it, the picture itself is kept.
            val done = try {
                finished(bytes, shot, finish)
            } catch (e: Exception) {
                Log.w(TAG, "Saved as it came", e)
                bytes
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "Saved as it came", e)
                bytes
            }
            val extension = if (shot.pictureMime == "image/heic") "heic" else "jpg"
            shown = save("$name.$extension", shot.pictureMime) { it.write(done) }
        }
        shot.writeRaw?.let { write ->
            val raw = save("$name.dng", Taken.DNG) { write(it) }
            if (shown == null) shown = raw
        }
        return shown ?: throw IOException("There was nothing to save")
    }

    /** Files a print made from [original], with what the camera wrote in it and [facts] in place of what they name. */
    fun keepPrint(original: ByteArray, print: ByteArray, name: String, finish: Finish, facts: Map<String, String>, turn: Int?): Uri {
        val done = try {
            described(original, print, finish, facts, turn)
        } catch (e: Exception) {
            Log.w(TAG, "Saved without its data", e)
            print
        }
        return save("$name.jpg", "image/jpeg") { it.write(done) }
    }

    private fun save(name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val uri = pending(name, mime, IMAGES)
        try {
            resolver.openFileDescriptor(uri, "w")?.use { fd ->
                FileOutputStream(fd.fileDescriptor).buffered(1 shl 16).use { out ->
                    write(out)
                    out.flush()
                    fd.fileDescriptor.sync()
                }
            } ?: throw IOException("The file could not be written")
            done(uri)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw if (e is IOException) e else IOException("The file could not be written", e)
        }
        return uri
    }

    private fun pending(name: String, mime: String, collection: Uri): Uri = resolver.insert(
        collection,
        ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        },
    ) ?: throw IOException("The file could not be made")

    fun done(uri: Uri) { resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) }

    fun film(name: String): Pair<Uri, ParcelFileDescriptor> {
        val uri = pending("$name.mp4", "video/mp4", FILMS)
        // MP4 is finished by going back to its beginning.
        val fd = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("The film could not be written")
        return uri to fd
    }

    fun delete(uri: Uri) { runCatching { resolver.delete(uri, null, null) }.onFailure { Log.w(TAG, "Not deleted", it) } }

    /** Newest first; [since] leaves out what is older, in milliseconds. */
    fun taken(since: Long = 0): Flow<List<Taken>> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        resolver.registerContentObserver(IMAGES, true, observer)
        resolver.registerContentObserver(FILMS, true, observer)
        trySend(Unit)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate().map { list(since) }.flowOn(Dispatchers.IO)

    private class Row(val name: String, val uri: Uri, val mime: String, val at: Long, val width: Int, val height: Int, val bytes: Long)

    fun list(since: Long): List<Taken> {
        val rows = listOf(IMAGES, FILMS).flatMap { collection ->
            val columns = arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.SIZE,
            )
            resolver.query(collection, columns, "${MediaStore.MediaColumns.DATE_ADDED} >= ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf("${since / 1000}", "$FOLDER/"), null)?.use { c ->
                buildList {
                    while (c.moveToNext()) add(Row(c.getString(1).orEmpty(), ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(2).orEmpty(), c.getLong(3), c.getInt(4), c.getInt(5), c.getLong(6)))
                }
            }.orEmpty()
        }
        return pair(rows.map { Taken(it.name, it.uri, it.mime, null, it.at, it.width, it.height, it.bytes) })
    }

    companion object {
        private const val TAG = "Roll"
        val FOLDER = "${Environment.DIRECTORY_DCIM}/Camera"
        private val IMAGES = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        private val FILMS = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        /** Puts each RAW with the picture of the same name, newest first. */
        fun pair(rows: List<Taken>): List<Taken> = rows.groupBy { it.name.substringBeforeLast('.') }.values.map { same ->
            val picture = same.firstOrNull { !it.onlyRaw }
            val raw = same.firstOrNull { it.onlyRaw }
            if (picture == null) raw!! else picture.copy(raw = raw?.uri, bytes = picture.bytes + (raw?.bytes ?: 0))
        }.sortedWith(compareByDescending<Taken> { it.at }.thenByDescending { it.name })

        /** Bytes a picture in [format] takes, roughly; the count of what is left is rounded down from it. */
        private fun size(format: Format): Long = when (format) {
            Format.RAW_JPEG -> 31_000_000
            Format.RAW -> 25_500_000
            Format.JPEG -> 6_000_000
            Format.HEIC -> 3_000_000
            Format.HDR -> 7_000_000
            Format.FULL -> 22_000_000
            Format.FULL_RAW -> 101_000_000
        }

        private fun free(): Long = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes - 300_000_000 }.getOrDefault(0).coerceAtLeast(0)
        fun picturesLeft(format: Format): Int = (free() / size(format)).coerceAtMost(99_999).toInt()
        fun secondsLeft(bitRate: Int): Long = free() * 8 / (bitRate + 256_000)

        /** Crops to shape, and writes in who made it. Untouched bytes stay untouched. */
        fun finished(bytes: ByteArray, shot: Shot, finish: Finish): ByteArray {
            if (shot.pictureMime != "image/jpeg") return bytes
            // Some cameras ignore the colours they are asked for.
            val cropped = if (finish.aspect.ratio == null && !(finish.mono && !grey(bytes))) bytes else crop(bytes, finish)
            val named = finish.artist.isNotBlank() || finish.copyright.isNotBlank()
            val bare = shot.about != null || shot.turn != null
            if (cropped === bytes && !named && !bare) return bytes
            val file = java.io.File.createTempFile("finish", ".jpg")
            try {
                file.writeBytes(cropped)
                val to = ExifInterface(file)
                if (cropped !== bytes) {
                    val from = ExifInterface(ByteArrayInputStream(bytes))
                    for (tag in CARRIED) from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
                    from.latLong?.let { to.setLatLong(it[0], it[1]) }
                }
                if (bare) about(to, shot)
                if (finish.artist.isNotBlank()) to.setAttribute(ExifInterface.TAG_ARTIST, finish.artist)
                if (finish.copyright.isNotBlank()) to.setAttribute(ExifInterface.TAG_COPYRIGHT, finish.copyright)
                to.saveAttributes()
                return file.readBytes()
            } finally {
                file.delete()
            }
        }

        fun described(original: ByteArray, print: ByteArray, finish: Finish, facts: Map<String, String>, turn: Int?): ByteArray {
            val file = java.io.File.createTempFile("print", ".jpg")
            try {
                file.writeBytes(print)
                val to = ExifInterface(file)
                val from = ExifInterface(ByteArrayInputStream(original))
                // A picture put together from frames knows nothing of itself; one from the camera knows best.
                about(to, Shot(0, null, "image/jpeg", null, turn))
                for (tag in CARRIED) from.getAttribute(tag)?.let { if (turn == null || tag != ExifInterface.TAG_ORIENTATION) to.setAttribute(tag, it) }
                from.latLong?.let { to.setLatLong(it[0], it[1]) }
                for ((tag, value) in facts) to.setAttribute(tag, value)
                if (finish.artist.isNotBlank()) to.setAttribute(ExifInterface.TAG_ARTIST, finish.artist)
                if (finish.copyright.isNotBlank()) to.setAttribute(ExifInterface.TAG_COPYRIGHT, finish.copyright)
                to.saveAttributes()
                return file.readBytes()
            } finally {
                file.delete()
            }
        }

        private fun about(to: ExifInterface, shot: Shot) {
            val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
            shot.turn?.let { to.setAttribute(ExifInterface.TAG_ORIENTATION, "${CameraEngine.exifTurn(it)}") }
            to.setAttribute(ExifInterface.TAG_MAKE, android.os.Build.MANUFACTURER)
            to.setAttribute(ExifInterface.TAG_MODEL, android.os.Build.MODEL)
            for (tag in listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED)) to.setAttribute(tag, now)
            for (tag in listOf(ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL)) to.setAttribute(tag, OffsetDateTime.now().offset.id.replace("Z", "+00:00"))
            val a = shot.about ?: return
            a.shutterNs?.let { to.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, "${it / 1e9}") }
            a.iso?.let { to.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "$it") }
            a.aperture?.let { to.setAttribute(ExifInterface.TAG_F_NUMBER, "$it") }
            a.focalMm?.let { to.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 1000).toInt()}/1000") }
            a.equivalentMm?.let { to.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, "$it") }
        }

        private fun crop(bytes: ByteArray, finish: Finish): ByteArray {
            // Decoding only what is kept saves memory; not every phone can do it for every picture.
            val decoder = runCatching { BitmapRegionDecoder.newInstance(bytes, 0, bytes.size) }.getOrNull()
            val part: Bitmap = if (decoder != null) try {
                val (left, top, w, h) = finish.aspect.crop(decoder.width, decoder.height)
                decoder.decodeRegion(Rect(left, top, left + w, top + h), null)
            } finally {
                decoder.recycle()
            } else {
                val whole = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("The picture could not be cropped")
                val (left, top, w, h) = finish.aspect.crop(whole.width, whole.height)
                Bitmap.createBitmap(whole, left, top, w, h)
            }
            val done = if (finish.mono) drained(part) else part
            return ByteArrayOutputStream(bytes.size).also { done.compress(Bitmap.CompressFormat.JPEG, finish.quality, it) }.toByteArray()
        }

        private fun grey(bytes: ByteArray): Boolean {
            val small = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 16 }) ?: return true
            val row = IntArray(small.width)
            for (y in 0 until small.height step 4) {
                small.getPixels(row, 0, small.width, 0, y, small.width, 1)
                if (row.any { p -> maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) - minOf(p shr 16 and 255, p shr 8 and 255, p and 255) > 12 }) return false
            }
            return true
        }

        private fun drained(b: Bitmap): Bitmap = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { out ->
            Canvas(out).drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) })
        }

        private val CARRIED = listOf(
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE, ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME_DIGITIZED, ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_METERING_MODE,
            ExifInterface.TAG_FLASH, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_SUBJECT_DISTANCE, ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
        )
    }
}
