package com.xylora.app.ui.player

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.media3.datasource.DefaultDataSource
import com.xylora.app.playback.ExoBuilder
import coil.imageLoader
import coil.request.ImageRequest
import java.io.File
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import com.xylora.app.ui.components.isGlassSupported
import com.xylora.app.ui.components.liquidGlass
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Color as UiColor

internal data class ShareLine(val text: String, val reading: String?, val english: String?)

internal data class ShareRequest(
    val lines: List<ShareLine>, val durations: List<Long>,
    val title: String, val artist: String, val artwork: String,
    val starts: List<Long>, val mediaId: String, val mediaUri: android.net.Uri?,
)

/** Set by the lyrics list; the player screen draws the sheet so its glass can sample the player. */
internal object LyricShare {
    var request by mutableStateOf<ShareRequest?>(null)
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun LyricShareSheet(req: ShareRequest, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var logo by remember { mutableStateOf(true) }
    var video by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var cover by remember { mutableStateOf<Bitmap?>(null) }
    var time by remember { mutableLongStateOf(0L) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(req.artwork) {
        val load = ImageRequest.Builder(context).data(req.artwork).size(720).allowHardware(false).build()
        cover = (context.imageLoader.execute(load).drawable as? BitmapDrawable)?.bitmap?.let {
            // Square middle only, which drops the side bars on video thumbnails.
            val side = minOf(it.width, it.height)
            Bitmap.createBitmap(it, (it.width - side) / 2, (it.height - side) / 2, side, side)
        }
    }
    val scene = remember(req, cover, logo) { VideoScene(req, cover, logo) }
    val card = remember(req, cover, logo) { drawCard(cover, req.title, req.artist, req.lines, logo) }
    LaunchedEffect(video, busy) {
        val start = withFrameMillis { it }
        // Paused during an export, which needs the processor for itself.
        while (video && !busy) withFrameMillis { time = (it - start) % req.durations.sum() }
    }
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun export(save: Boolean) = scope.launch {
        busy = true
        progress = 0f
        var silent = false
        val file = withContext(Dispatchers.IO) {
            runCatching {
                File(context.cacheDir, if (video) "lyric_video.mp4" else "lyric_card.png").also { out ->
                    if (video) {
                        val local = req.mediaUri?.takeIf { it.scheme == "file" || it.scheme == "content" }
                        val found = if (local != null) local to DefaultDataSource.Factory(context)
                            else ExoBuilder.audioSources[req.mediaId]
                                ?: req.mediaUri?.let { it to DefaultDataSource.Factory(context) }
                        // The sound is fetched on its own thread while the frames are drawn.
                        val sound = java.util.concurrent.FutureTask {
                            found?.let { (uri, factory) ->
                                runCatching { readClip(factory, uri, req.starts.zip(req.durations)) }.getOrNull()
                            }
                        }
                        Thread(sound, "xylora-lyric-audio").start()
                        encode(out, scene, { sound.get() }, { progress = it }) { ensureActive() }
                        silent = sound.get() == null
                    }
                    else out.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        }
        busy = false
        if (silent && file != null) toast("Couldn't add the sound, so this video is silent")
        val mime = if (video) "video/mp4" else "image/png"
        if (file == null) toast("Couldn't create the file")
        else if (save) toast(if (withContext(Dispatchers.IO) { saveFile(context, file, mime) }) "Saved to Xylora folder" else "Couldn't save")
        else if (!shareFile(context, file, mime)) toast("Couldn't share")
    }

    BackHandler(onBack = onDismiss)
    val shape = RoundedCornerShape(32.dp)
    Box(
        Modifier.fillMaxSize().background(UiColor.Black.copy(alpha = 0.3f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .statusBarsPadding().navigationBarsPadding().padding(8.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (isGlassSupported()) Modifier else Modifier.background(UiColor(0xFF1C1C1E), shape))
                .liquidGlass(shape, surfaceTint = UiColor(0xFF121212).copy(alpha = 0.6f))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Share lyrics", color = UiColor.White, style = MaterialTheme.typography.titleLarge)
            Row(Modifier.background(UiColor.White.copy(alpha = 0.08f), CircleShape).padding(4.dp)) {
                listOf(true to "Video", false to "Image").forEach { (isVideo, label) ->
                    Text(
                        label,
                        color = UiColor.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).clip(CircleShape)
                            .background(UiColor.White.copy(alpha = if (video == isVideo) 0.2f else 0f))
                            .clickable(enabled = !busy) { video = isVideo }.padding(10.dp),
                    )
                }
            }
            ComposeCanvas(Modifier.weight(1f, fill = false).heightIn(max = 420.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(20.dp))) {
                drawIntoCanvas {
                    val native = it.nativeCanvas
                    native.save()
                    if (video) {
                        native.scale(size.width / 720f, size.height / 1280f)
                        scene.draw(native, time)
                    } else {
                        native.drawBitmap(card, null, RectF(0f, 0f, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                    native.restore()
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Show Xylora logo", color = UiColor.White, modifier = Modifier.weight(1f))
                Switch(checked = logo, onCheckedChange = { logo = it }, enabled = !busy)
            }
            if (busy) {
                if (video) {
                    Text(
                        if (progress < 1f) "Creating video… ${(progress * 100).toInt()}%" else "Adding the sound…",
                        color = UiColor.White,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = UiColor.White)
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = UiColor.White)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (Build.VERSION.SDK_INT >= 29) {
                    FilledTonalButton(onClick = { export(true) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Save") }
                }
                Button(
                    onClick = { export(false) },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = UiColor.White, contentColor = UiColor.Black),
                    modifier = Modifier.weight(1f),
                ) { Text("Share") }
            }
        }
    }
}

private fun drawCard(cover: Bitmap?, title: String, artist: String, lines: List<ShareLine>, logo: Boolean): Bitmap {
    val out = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawColor(Color.rgb(40, 40, 48))
    cover?.let { canvas.drawBitmap(backdrop(it), null, Rect(0, 0, 1080, 1920), paint) }
    canvas.drawColor(Color.argb(90, 0, 0, 0))

    fun layout(text: String, size: Float, alpha: Int, width: Int = 800, maxLines: Int = 4): StaticLayout {
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(alpha, 255, 255, 255)
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, ink, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(android.text.TextUtils.TruncateAt.END)
            .build()
    }

    fun build(scale: Float) = lines.flatMap { line ->
        val big = (if (lines.size <= 3) 58f else 44f) * scale
        val parts = listOfNotNull(
            layout(line.text, big, 255, maxLines = 3),
            line.reading?.let { layout(it, big * 0.6f, 180, maxLines = 2) },
            line.english?.let { layout(it, big * 0.65f, 215, maxLines = 2) },
        )
        parts.mapIndexed { i, part -> part to ((if (i == parts.lastIndex) 36 else 8) * scale).toInt() }
    }

    // Shrink the text until every chosen line fits on the card.
    var scale = 1f
    var blocks = build(scale)
    while (blocks.sumOf { it.first.height + it.second } + 280 > 1800 && scale > 0.4f) {
        scale *= 0.92f
        blocks = build(scale)
    }
    val textHeight = blocks.sumOf { it.first.height + it.second }
    val height = textHeight + 280
    val top = (1920 - height) / 2f
    paint.color = Color.argb(70, 255, 255, 255)
    canvas.drawRoundRect(RectF(80f, top, 1000f, top + height), 44f, 44f, paint)

    var y = top + 56
    for ((block, gap) in blocks) {
        canvas.save()
        canvas.translate(140f, y)
        block.draw(canvas)
        canvas.restore()
        y += block.height + gap
    }
    y += 16
    cover?.let { canvas.drawBitmap(it, null, RectF(140f, y, 280f, y + 140), Paint(Paint.FILTER_BITMAP_FLAG)) }
    listOfNotNull(
        layout(title, 38f, 255, 620, 1),
        layout(artist, 32f, 190, 620, 1),
        if (logo) layout("Xylora", 28f, 140, 620, 1) else null,
    ).forEach {
        canvas.save()
        canvas.translate(310f, y)
        it.draw(canvas)
        canvas.restore()
        y += it.height
    }
    return out
}

/** One 720×1280 video frame: three lines in a column, sliding up and fading as each one is sung. */
private class VideoScene(private val req: ShareRequest, private val cover: Bitmap?, private val logo: Boolean) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val soft = cover?.let { backdrop(it) }
    val durationMs = req.durations.sum()

    private fun layout(text: String, size: Float, width: Int, lines: Int): StaticLayout {
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = size
            typeface = Typeface.DEFAULT_BOLD
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, ink, width)
            .setMaxLines(lines).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
    }

    // Each block is the lyric, then its reading and English meaning when there are any.
    private val blocks = req.lines.map { line ->
        listOfNotNull(
            layout(line.text, 46f, 608, 3) to 1f,
            line.reading?.let { layout(it, 28f, 608, 2) to 0.7f },
            line.english?.let { layout(it, 32f, 608, 2) to 0.85f },
        )
    }
    private fun heightOf(block: List<Pair<StaticLayout, Float>>) = block.sumOf { it.first.height + 6 } - 6
    // Tall blocks get more room so neighbouring lines never overlap.
    private val spacing = maxOf(260, (blocks.maxOfOrNull { heightOf(it) } ?: 0) + 40)
    private val footer = listOfNotNull(layout(req.title, 30f, 480, 1), layout(req.artist, 24f, 480, 1), if (logo) layout("Xylora", 20f, 480, 1) else null)

    private fun put(canvas: Canvas, text: StaticLayout, x: Float, y: Float, alpha: Float) {
        text.paint.alpha = (alpha * 255).toInt()
        canvas.save()
        canvas.translate(x, y)
        text.draw(canvas)
        canvas.restore()
    }

    /** True while a line is sliding or the clip is fading; the picture is still otherwise. */
    fun moving(timeMs: Long): Boolean {
        if (timeMs < 440 || timeMs > durationMs - 440) return true
        var start = 0L
        for (length in req.durations) {
            if (timeMs < start + length) break
            start += length
        }
        return timeMs - start < 540
    }

    fun draw(canvas: Canvas, timeMs: Long) {
        canvas.drawColor(Color.rgb(40, 40, 48))
        soft?.let { canvas.drawBitmap(it, null, Rect(0, 0, 720, 1280), paint) }
        canvas.drawColor(Color.argb(100, 0, 0, 0))

        var index = 0
        var start = 0L
        while (index < blocks.lastIndex && timeMs >= start + req.durations[index]) start += req.durations[index++]
        val t = ((timeMs - start) / 500f).coerceIn(0f, 1f)
        val move = 1f - t * t * (3f - 2f * t)
        // The whole clip also fades in at the start and out at the end.
        val edge = (minOf(timeMs, durationMs - timeMs) / 400f).coerceIn(0f, 1f)
        for (i in (index - 2)..(index + 1)) {
            val block = blocks.getOrNull(i) ?: continue
            val slot = i - index + move
            val alpha = (if (kotlin.math.abs(slot) <= 1f) 1f - 0.72f * kotlin.math.abs(slot) else 0.28f * (2f - kotlin.math.abs(slot))).coerceIn(0f, 1f) * edge
            var y = 560f + slot * spacing - heightOf(block) / 2f
            block.forEach { (text, strength) ->
                put(canvas, text, 56f, y, alpha * strength)
                y += text.height + 6
            }
        }
        cover?.let { canvas.drawBitmap(it, null, RectF(56f, 1080f, 166f, 1190f), paint) }
        var y = 1082f
        footer.forEach {
            put(canvas, it, 188f, y, 0.9f)
            y += it.height
        }
    }
}

/** A smooth 720×1280 blur of the cover, made once and reused for every frame. */
private fun backdrop(cover: Bitmap): Bitmap {
    val width = cover.height * 9 / 16
    val tall = Bitmap.createBitmap(cover, (cover.width - width) / 2, 0, width, cover.height)
    var small = Bitmap.createScaledBitmap(tall, 90, 160, true)
    small = blur(blur(blur(small)))
    return Bitmap.createScaledBitmap(small, 720, 1280, true)
}

/** One box blur pass, across then down. */
private fun blur(source: Bitmap, radius: Int = 8): Bitmap {
    val w = source.width
    val h = source.height
    var from = IntArray(w * h).also { source.getPixels(it, 0, w, 0, 0, w, h) }
    for (across in listOf(true, false)) {
        val to = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (d in -radius..radius) {
                val p = if (across) from[y * w + (x + d).coerceIn(0, w - 1)] else from[(y + d).coerceIn(0, h - 1) * w + x]
                r += Color.red(p)
                g += Color.green(p)
                b += Color.blue(p)
            }
            val n = radius * 2 + 1
            to[y * w + x] = Color.rgb(r / n, g / n, b / n)
        }
        from = to
    }
    return Bitmap.createBitmap(from, w, h, Bitmap.Config.ARGB_8888)
}

private fun encode(
    out: File,
    scene: VideoScene,
    audio: () -> AudioClip?,
    onProgress: (Float) -> Unit,
    checkActive: () -> Unit,
) {
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 720, 1280).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        // Ask the encoder to run as fast as it can rather than in real time.
        setInteger(MediaFormat.KEY_PRIORITY, 1)
        setInteger(MediaFormat.KEY_OPERATING_RATE, 120)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    var muxer: MediaMuxer? = null
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val writer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
        val info = MediaCodec.BufferInfo()
        var track = -1
        // When each drawn frame should show, in the order they were drawn.
        val times = ArrayDeque<Long>()
        var clip: AudioClip? = null
        fun drain(end: Boolean) {
            var idle = 0
            while (true) {
                val id = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                if (id == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = writer.addTrack(codec.outputFormat)
                    clip = audio()
                    val sound = clip?.let { writer.addTrack(it.format) }
                    writer.start()
                    if (sound != null) clip!!.samples.forEach { (data, at) ->
                        writer.writeSampleData(sound, java.nio.ByteBuffer.wrap(data), at)
                    }
                } else if (id >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        // Frames are drawn faster than real time, so give each its own timestamp.
                        info.presentationTimeUs = times.removeFirst()
                        writer.writeSampleData(track, codec.getOutputBuffer(id)!!, info)
                    }
                    codec.releaseOutputBuffer(id, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else if (!end) {
                    return
                } else {
                    check(++idle < 500) { "Encoder stalled" }
                }
            }
        }
        val total = (scene.durationMs * 30 / 1000).toInt()
        for (frame in 0 until total) {
            checkActive()
            onProgress(frame.toFloat() / total)
            // A still picture only needs a few frames a second, which is much faster to make.
            if (!scene.moving(frame * 1000L / 30) && frame % 6 != 0 && frame != total - 1) continue
            times.addLast(frame * 1_000_000L / 30)
            val canvas = surface.lockHardwareCanvas()
            scene.draw(canvas, frame * 1000L / 30)
            surface.unlockCanvasAndPost(canvas)
            drain(false)
        }
        onProgress(1f)
        codec.signalEndOfInputStream()
        drain(true)
        writer.stop()
        surface.release()
    } finally {
        runCatching { muxer?.release() }
        codec.release()
    }
}

private fun shareFile(context: Context, file: File, mime: String): Boolean = runCatching {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Share lyrics"))
}.isSuccess

private fun saveFile(context: Context, file: File, mime: String): Boolean = runCatching {
    val video = mime.startsWith("video")
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "xylora_lyrics_${System.currentTimeMillis()}.${file.extension}")
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Xylora" else "Pictures/Xylora")
    }
    val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val uri = context.contentResolver.insert(collection, values)!!
    context.contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
}.isSuccess
