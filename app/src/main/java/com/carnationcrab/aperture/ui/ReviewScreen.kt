package com.carnationcrab.aperture.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import com.carnationcrab.aperture.core.Durations
import com.carnationcrab.aperture.core.Stops
import com.carnationcrab.aperture.data.Taken
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "Review"

/** The picture at [uri], upright and no larger than [edge] on its long side. */
private fun decode(context: Context, t: Taken, edge: Int): Bitmap? = try {
    if (t.film) context.contentResolver.loadThumbnail(t.uri, Size(edge, edge), null)
    else ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, t.uri)) { d, info, _ ->
        val over = max(info.size.width, info.size.height).toFloat() / edge
        if (over > 1) d.setTargetSize((info.size.width / over).toInt().coerceAtLeast(1), (info.size.height / over).toInt().coerceAtLeast(1))
    }
} catch (e: IOException) {
    Log.w(TAG, "Cannot show ${t.name}", e)
    null
} catch (e: SecurityException) {
    Log.w(TAG, "Not ours: ${t.name}", e)
    null
} catch (e: OutOfMemoryError) {
    Log.w(TAG, "Too large: ${t.name}", e)
    null
}

@Composable
fun Thumb(t: Taken, modifier: Modifier) {
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(null, t.uri) {
        value = withContext(Dispatchers.IO) { runCatching { context.contentResolver.loadThumbnail(t.uri, Size(180, 180), null) }.getOrNull() ?: decode(context, t, 180) }
    }
    Box(modifier.background(Body.Line)) { picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

@Composable
fun ReviewScreen(taken: List<Taken>, locked: Boolean, onDelete: (Taken) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val pager = rememberPagerState { taken.size }
    var facts by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Taken?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val now = taken.getOrNull(pager.currentPage)

    fun send(intent: Intent) = try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        problem = "No app on this phone opens that."
    }

    Column(Modifier.fillMaxSize().background(Body.Black).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, "Back to the camera", onBack)
            Text(if (taken.isEmpty()) "" else "${pager.currentPage + 1} of ${taken.size}", Modifier.weight(1f), Body.Grey, style = Type.Small)
            if (now != null) Text(if (now.film) "Film" else if (now.onlyRaw) "RAW" else if (now.raw != null) "JPG + RAW" else if (now.mime == "image/heic") "HEIC" else "JPG", Modifier.padding(end = 12.dp), Body.Grey, style = Type.Small)
        }
        if (now == null) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            Text(if (locked) "Nothing taken since the camera was opened. Unlock the phone to see earlier pictures." else "Pictures you take with Aperture appear here.", Modifier.padding(40.dp), Body.Grey, style = Type.Body)
        } else {
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { taken.getOrNull(it)?.uri?.toString() ?: it }, pageSpacing = 12.dp, userScrollEnabled = !zoomed) { page ->
                taken.getOrNull(page)?.let { Frame(it, page == pager.currentPage) { z -> zoomed = z } }
            }
            if (facts) Facts(now)
            Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                IconAction(Icons.Info, "Exposure and histogram", { facts = !facts }, tint = if (facts) Body.White else Body.Grey)
                if (now.film) IconAction(Icons.Play, "Play", { send(view(now)) })
                if (!locked) {
                    IconAction(Icons.Share, "Share", { send(Intent.createChooser(share(now), null)) })
                    if (!now.film) IconAction(Icons.Open, "Open in another app", { send(view(now)) })
                }
                IconAction(Icons.Delete, "Delete", { deleting = now })
            }
        }
    }
    problem?.let { AlertDialog({ problem = null }, { Action("Close", { problem = null }, quiet = true) }, text = { Text(it) }) }
    deleting?.let { t ->
        AlertDialog(
            { deleting = null },
            { Action("Delete", { onDelete(t); deleting = null }) },
            dismissButton = { Action("Keep", { deleting = null }, quiet = true) },
            text = { Text(if (t.raw != null) "Delete this picture and its RAW? This cannot be undone." else "Delete this ${if (t.film) "film" else "picture"}? This cannot be undone.") },
        )
    }
}

private fun view(t: Taken) = Intent(Intent.ACTION_VIEW).setDataAndType(t.uri, t.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

private fun share(t: Taken): Intent {
    val uris = ArrayList<Uri>(t.all)
    return (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris))
        .setType(if (uris.size == 1) t.mime else "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = android.content.ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } } }
}

/** One picture. Two fingers or a double touch look closer, down to the sensor's own pixels. */
@Composable
private fun Frame(t: Taken, current: Boolean, onZoomed: (Boolean) -> Unit) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    val fitting by produceState<Bitmap?>(null, t.uri) { value = withContext(Dispatchers.IO) { decode(context, t, 2000) } }
    // Every pixel is only fetched once somebody looks for them.
    val close = scale > 1.4f && !t.film
    val whole by produceState<Bitmap?>(null, t.uri, close) { value = if (close) value ?: withContext(Dispatchers.IO) { decode(context, t, 4200) } else null }
    LaunchedEffect(current) { if (!current) { scale = 1f; shift = Offset.Zero } }
    LaunchedEffect(scale > 1f, current) { if (current) onZoomed(scale > 1f) }

    Box(
        Modifier.fillMaxSize().pointerInput(t.uri) {
            detectTapGestures(onDoubleTap = { at ->
                if (scale > 1f) { scale = 1f; shift = Offset.Zero } else {
                    scale = 4f
                    shift = (Offset(size.width / 2f, size.height / 2f) - at) * (scale - 1)
                }
            })
        }.pointerInput(t.uri) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val e = awaitPointerEvent()
                    if (e.changes.count { it.pressed } > 1 || scale > 1f) {
                        val by = e.calculateZoom()
                        val before = scale
                        scale = (scale * by).coerceIn(1f, 12f)
                        val middle = Offset(size.width / 2f, size.height / 2f)
                        val at = e.calculateCentroid(useCurrent = false).takeIf { it != Offset.Unspecified } ?: middle
                        val reach = Offset(size.width * (scale - 1) / 2, size.height * (scale - 1) / 2)
                        val to = (shift + middle - at) * (scale / before) + at - middle + e.calculatePan()
                        shift = Offset(to.x.coerceIn(-reach.x, reach.x), to.y.coerceIn(-reach.y, reach.y))
                        e.changes.forEach { it.consume() }
                    }
                } while (e.changes.any { it.pressed })
            }
        },
        Alignment.Center,
    ) {
        (whole ?: fitting)?.let {
            Image(it.asImageBitmap(), t.name, Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y }, contentScale = ContentScale.Fit)
        }
    }
}

private class About(val exposure: String, val lens: String, val file: String, val histogram: Array<IntArray>?)

@Composable
private fun Facts(t: Taken) {
    val context = LocalContext.current
    val about by produceState<About?>(null, t.uri) { value = withContext(Dispatchers.IO) { about(context, t) } }
    val a = about
    Row(Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            if (a != null) {
                if (a.exposure.isNotEmpty()) Text(a.exposure, color = Body.White, style = Type.Title)
                if (a.lens.isNotEmpty()) Text(a.lens, color = Body.White, style = Type.Small)
                Text(a.file, color = Body.Grey, style = Type.Label)
                Text(t.name, color = Body.Grey, style = Type.Label, maxLines = 1)
            }
        }
        val h = a?.histogram
        if (h != null) Canvas(Modifier.weight(0.7f).height(72.dp).background(Body.Panel, RoundedCornerShape(2.dp)).padding(6.dp)) {
            val peak = h.maxOf { c -> (1 until c.size - 1).maxOf { c[it] } }.coerceAtLeast(1)
            h.forEachIndexed { i, c ->
                val path = Path().apply {
                    moveTo(0f, size.height)
                    c.forEachIndexed { x, n -> lineTo(x * size.width / (c.size - 1), size.height * (1 - sqrt((n.toFloat() / peak).coerceAtMost(1f)))) }
                    lineTo(size.width, size.height); close()
                }
                drawPath(path, listOf(Color(0xFFFF5A4D), Color(0xFF59D66B), Color(0xFF5B9BFF))[i].copy(alpha = 0.55f), blendMode = BlendMode.Plus)
            }
        } else Spacer(Modifier.weight(0.01f))
    }
}

private fun about(context: Context, t: Taken): About {
    val size = "${Stops.plain(t.bytes / 1e6, 1)} MB"
    val at = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").format(Instant.ofEpochSecond(t.at).atZone(ZoneId.systemDefault()))
    if (t.film) {
        val length = runCatching {
            MediaMetadataRetriever().use { r -> r.setDataSource(context, t.uri); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() }
        }.getOrNull() ?: 0
        return About(Durations.clock(length / 1000), "${t.width} \u00D7 ${t.height}", "$size   $at", null)
    }
    val exif = runCatching { context.contentResolver.openInputStream(t.uri)?.use { ExifInterface(it) } }.getOrNull()
    val shutter = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)?.takeIf { it > 0 }?.let { Stops.formatShutter((it * 1e9).toLong()) }
    val aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)?.takeIf { it > 0 }?.let { "f/${Stops.plain(it, 1)}" }
    val iso = exif?.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)?.takeIf { it > 0 }?.let { "ISO $it" }
    val ev = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, 0.0)?.takeIf { it != 0.0 }?.let { "${Stops.formatEv(it)} EV" }
    val mm = exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)?.takeIf { it in 1..2000 }?.let { "$it mm" }
    return About(listOfNotNull(shutter, aperture, iso, ev).joinToString("   "), listOfNotNull(mm, "${t.width} \u00D7 ${t.height}").joinToString("   "), "$size   $at", histogram(decode(context, t, 320)))
}

private fun histogram(b: Bitmap?): Array<IntArray>? {
    val soft = b?.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    val pixels = IntArray(soft.width * soft.height)
    soft.getPixels(pixels, 0, soft.width, 0, 0, soft.width, soft.height)
    return Array(3) { IntArray(64) }.also { h -> for (p in pixels) { h[0][(p shr 18) and 63]++; h[1][(p shr 10) and 63]++; h[2][(p shr 2) and 63]++ } }
}
