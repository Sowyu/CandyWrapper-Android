package org.anikodev.candywrapper.ui

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.Surface
import android.view.TextureView
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.anikodev.candywrapper.core.media.ImageRef
import org.anikodev.candywrapper.core.media.Media
import org.anikodev.candywrapper.core.media.MediaItem
import org.anikodev.candywrapper.core.media.MediaKind

// Players for the chat's videos, sounds and pages (T3 MediaVideoPlayer.tsx, AudioPreview.tsx,
// HtmlRenderFrame.tsx; CandyWrapper ThreadMediaAttachmentView, TimelineWebRows). Nothing loads,
// plays or ticks before a tap, except a video's poster frame and a page while its row is on screen.
// Leaving the screen releases the player or web view.

enum class PlayState { IDLE, PREPARING, PLAYING, PAUSED, FAILED }

/** The one player that may sound: starting another pauses it, as a phone's media apps do. */
private object NowPlaying {
    private var current: PlayerHandle? = null
    fun claim(h: PlayerHandle) { if (current !== h) current?.pause(); current = h }
    fun drop(h: PlayerHandle) { if (current === h) current = null }
}

/** A [MediaPlayer] that exists from the first Play until [release]; its state drives the row. */
@Stable
class PlayerHandle(private val context: Context) {
    var state by mutableStateOf(PlayState.IDLE); private set
    var durationMs by mutableIntStateOf(0); private set
    var positionMs by mutableIntStateOf(0); private set
    var videoSize by mutableStateOf<IntSize?>(null); private set
    /** The first video frame is on the surface, so the poster can go. */
    var rendering by mutableStateOf(false); private set
    private var player: MediaPlayer? = null
    private var surface: Surface? = null

    fun start(url: String?, startMs: Int = 0, video: Boolean = false) {
        release()
        // ponytail: data: media does not play (MediaPlayer reads URIs and files); write it to a file if agents start embedding them
        if (url == null || url.startsWith("data:", ignoreCase = true)) { state = PlayState.FAILED; return }
        val p = MediaPlayer()
        p.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(if (video) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC).build(),
        )
        p.setOnPreparedListener {
            durationMs = it.duration.coerceAtLeast(0)
            if (startMs > 0) it.seekTo(startMs)
            positionMs = startMs
            it.start()
            state = PlayState.PLAYING
        }
        p.setOnCompletionListener { state = PlayState.PAUSED; positionMs = 0 }
        p.setOnErrorListener { _, _, _ -> release(); state = PlayState.FAILED; true }
        p.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) videoSize = IntSize(w, h) }
        p.setOnInfoListener { _, what, _ -> if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) rendering = true; false }
        surface?.let(p::setSurface)
        try {
            // A signed asset URL is its own credential (protocol.md 9.7): no headers.
            p.setDataSource(context, Uri.parse(url))
            p.prepareAsync()
        } catch (e: Exception) {
            p.release()
            state = PlayState.FAILED
            return
        }
        player = p
        state = PlayState.PREPARING
        NowPlaying.claim(this)
    }

    fun toggle() {
        val p = player ?: return
        when (state) {
            PlayState.PLAYING -> pause()
            PlayState.PAUSED -> { NowPlaying.claim(this); p.start(); state = PlayState.PLAYING }
            else -> Unit
        }
    }

    fun pause() {
        val p = player ?: return
        if (state != PlayState.PLAYING) return
        p.pause()
        positionMs = p.currentPosition
        state = PlayState.PAUSED
    }

    fun seek(ms: Int) {
        positionMs = ms
        if (state == PlayState.PLAYING || state == PlayState.PAUSED) player?.seekTo(ms)
    }

    fun poll() { player?.takeIf { state == PlayState.PLAYING }?.let { positionMs = it.currentPosition } }

    fun attach(s: Surface?) { surface = s; player?.setSurface(s) }

    fun release() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        rendering = false
        NowPlaying.drop(this)
        if (state != PlayState.FAILED) state = PlayState.IDLE
    }
}

/** A player that lives while its row is composed, pauses when the app leaves the screen, and reads its position only while playing. */
@Composable
fun rememberPlayer(key: String): PlayerHandle {
    val context = LocalContext.current
    val h = remember(key) { PlayerHandle(context.applicationContext) }
    DisposableEffect(h) { onDispose { h.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { h.pause() }
    if (h.state == PlayState.PLAYING) LaunchedEffect(h) {
        while (true) { h.poll(); delay(250) }
    }
    return h
}

/** "1:03", or "1:02:03" past an hour. */
fun mediaTime(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** In-thread media sits on the message surface: Redesign's 8% rim, T3's border elsewhere. Solid, as bubbles are. */
@Composable
private fun Modifier.mediaSurface(shape: Shape): Modifier {
    val c = Candy.colors
    return clip(shape).background(if (c.redesign) c.messageSurface else c.card).border(1.dp, if (c.redesign) c.rim() else c.border, shape)
}

/** Whatever a [MediaItem] shows as in the chat. */
@Composable
fun MediaView(item: MediaItem, modifier: Modifier = Modifier, pageHeight: Int = 480) {
    when (item.kind) {
        MediaKind.VIDEO -> VideoPlayer(item, modifier)
        MediaKind.AUDIO -> AudioRow(item, modifier)
        MediaKind.HTML -> HtmlFrame(item, pageHeight, modifier)
        MediaKind.IMAGE -> {
            val images = LocalImages.current
            NaturalImage(item.ref, onClick = { images?.open(listOf(item.ref), 0) }, modifier, framed = item.ref is ImageRef.Asset)
        }
    }
}

/** Two rounded bars: lucide has no pause in the app's set. */
@Composable
private fun PauseGlyph(tint: Color, size: androidx.compose.ui.unit.Dp) {
    Row(Modifier.size(size), horizontalArrangement = Arrangement.spacedBy(size * 0.2f, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        repeat(2) { Box(Modifier.width(size * 0.22f).fillMaxHeight(0.75f).clip(RoundedCornerShape(1.dp)).background(tint)) }
    }
}

/** The play, pause, loading or failed glyph for [state]. Loading is a still glyph; nothing spins. */
@Composable
private fun StateGlyph(state: PlayState, tint: Color, size: androidx.compose.ui.unit.Dp) = when (state) {
    PlayState.PLAYING -> PauseGlyph(tint, size)
    PlayState.PREPARING -> Icon(Icons.LoaderCircle, tint, size)
    PlayState.FAILED -> Icon(Icons.TriangleAlert, tint, size)
    else -> Icon(Icons.Play, tint, size)
}

private fun label(state: PlayState, name: String) = when (state) {
    PlayState.PLAYING -> "Pause $name"
    PlayState.PREPARING -> "Loading $name"
    PlayState.FAILED -> "Retry $name"
    else -> "Play $name"
}

/**
 * A position bar: a 3dp track with the played part filled and a 10dp knob, which a tap or drag
 * moves. TalkBack reads it as a seekable range.
 */
@Composable
fun Scrubber(positionMs: Int, durationMs: Int, onSeek: (Int) -> Unit, modifier: Modifier = Modifier, fill: Color = Candy.colors.foreground, track: Color = Candy.colors.mutedForeground.copy(alpha = 0.3f)) {
    val enabled = durationMs > 0
    val fraction = if (enabled) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = dragging ?: fraction
    BoxWithConstraints(
        modifier.fillMaxWidth().height(24.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                if (enabled) setProgress { onSeek((it * durationMs).toInt()); true }
            }
            .let { m ->
                if (!enabled) m else m
                    .pointerInput(durationMs) { detectTapGestures { onSeek((it.x / size.width * durationMs).toInt().coerceIn(0, durationMs)) } }
                    .pointerInput(durationMs) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragging = (it.x / size.width).coerceIn(0f, 1f) },
                            onDragEnd = { dragging?.let { f -> onSeek((f * durationMs).toInt()) }; dragging = null },
                            onDragCancel = { dragging = null },
                        ) { change, _ -> dragging = (change.position.x / size.width).coerceIn(0f, 1f) }
                    }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val w = maxWidth
        Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(track))
        Box(Modifier.width(w * shown).height(3.dp).clip(CircleShape).background(fill))
        if (enabled) Box(Modifier.padding(start = (w - 10.dp) * shown).size(10.dp).clip(CircleShape).background(fill))
    }
}

/**
 * A sound as a compact row (T3 `AudioPreview` compact, its voice-note layout): a 32dp round play
 * button in the send colour, the name with the time on the right, the scrubber under them, and
 * full screen (or [onRemove] in the composer) at the end. Nothing loads before Play.
 */
@Composable
fun AudioRow(item: MediaItem, modifier: Modifier = Modifier, onRemove: (() -> Unit)? = null, autoStartMs: Int? = null) {
    val c = Candy.colors
    val images = LocalImages.current
    val scope = rememberCoroutineScope()
    val player = rememberPlayer(item.key)
    val play: () -> Unit = {
        when (player.state) {
            PlayState.IDLE, PlayState.FAILED -> scope.launch { player.start(images?.mediaUrl(item.ref)) }
            else -> player.toggle()
        }
    }
    if (autoStartMs != null) LaunchedEffect(item.key) { player.start(images?.mediaUrl(item.ref), autoStartMs) }
    val shape = RoundedCornerShape(Radius.lg)
    Row(
        modifier.widthIn(max = 420.dp).mediaSurface(shape).padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(if (player.state == PlayState.FAILED) c.mutedForeground.copy(alpha = 0.2f) else c.send)
                .clickable(role = Role.Button, onClickLabel = label(player.state, item.name), onClick = play)
                .semantics { contentDescription = label(player.state, item.name) },
            contentAlignment = Alignment.Center,
        ) { StateGlyph(player.state, if (player.state == PlayState.FAILED) c.foreground else Color.White, 14.dp) }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt(item.name.ifBlank { "Audio" }, CandyType.xsMedium, c.foreground, maxLines = 1, modifier = Modifier.weight(1f))
                Txt(audioTime(player), CandyType.xxs.merge(TextStyle(fontFeatureSettings = "tnum")), c.mutedForeground, maxLines = 1)
            }
            Scrubber(player.positionMs, player.durationMs, player::seek)
        }
        if (onRemove != null) IconButton(Icons.X, "Remove ${item.name}", size = 14.dp, box = 28.dp, onClick = onRemove)
        else IconButton(Icons.Maximize2, "Open ${item.name} full screen", size = 14.dp, box = 28.dp) {
            player.pause()
            images?.openMedia(item, player.positionMs)
        }
    }
}

/** T3's chip time: "Unavailable", "Loading", "0:12 / 1:03" once started, the length before. */
private fun audioTime(p: PlayerHandle) = when {
    p.state == PlayState.FAILED -> "Unavailable"
    p.state == PlayState.PREPARING -> "Loading"
    p.durationMs > 0 && (p.positionMs > 0 || p.state == PlayState.PLAYING) -> "${mediaTime(p.positionMs)} / ${mediaTime(p.durationMs)}"
    p.durationMs > 0 -> mediaTime(p.durationMs)
    else -> ""
}

/** T3's chat image limit, which videos share (`max-h-[30rem]`). */
private val VideoMax = 480.dp

/**
 * A video (MediaVideoPlayer.tsx): its first frame as the poster with a round play button
 * (`size-8 rounded-full bg-black/50`), black behind; a tap plays it inline on a [TextureView] with
 * a bar of controls that hides while it plays. [fullScreen] fills the viewer instead of the
 * 480dp chat box. "Video unavailable" holds the same box with Retry.
 */
@Composable
fun VideoPlayer(item: MediaItem, modifier: Modifier = Modifier, fullScreen: Boolean = false, autoStartMs: Int? = null) {
    val c = Candy.colors
    val images = LocalImages.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val player = rememberPlayer(item.key)
    val start: () -> Unit = { scope.launch { player.start(images?.mediaUrl(item.ref), video = true) } }
    if (autoStartMs != null) LaunchedEffect(item.key) { player.start(images?.mediaUrl(item.ref), autoStartMs, video = true) }
    BoxWithConstraints(modifier.fillMaxWidth().let { if (fullScreen) it.fillMaxHeight() else it }, contentAlignment = Alignment.Center) {
        val maxW = if (fullScreen) maxWidth else minOf(maxWidth, VideoMax)
        val maxH = if (fullScreen) maxHeight else VideoMax
        val px = with(density) { maxW.roundToPx() }
        val poster by produceState(images?.cachedPoster(item.ref), images, item.key) {
            if (value == null) value = images?.poster(item.ref, px)
        }
        val natural = player.videoSize ?: poster?.let { IntSize(it.width, it.height) }
        val (w, h) = with(density) {
            val (pw, ph) = Media.fit(natural?.width ?: 0, natural?.height ?: 0, maxW.toPx(), maxH.toPx())
            // A small video still fills the chat's width, as `w-full` does.
            val grow = if (natural != null && pw < maxW.toPx() && ph < maxH.toPx()) minOf(maxW.toPx() / pw, maxH.toPx() / ph) else 1f
            (pw * grow).toDp() to (ph * grow).toDp()
        }
        val shape = RoundedCornerShape(if (fullScreen) 0.dp else Radius.lg)
        Box(
            Modifier.size(w, h).clip(shape).background(Color.Black)
                .let { if (fullScreen) it else it.border(1.dp, c.border.copy(alpha = c.border.alpha * 0.4f), shape) }
                .semantics { contentDescription = item.name.ifBlank { "Video" } },
            contentAlignment = Alignment.Center,
        ) {
            val live = player.state == PlayState.PREPARING || player.state == PlayState.PLAYING || player.state == PlayState.PAUSED
            if (live) VideoSurface(player)
            if (!player.rendering) {
                poster?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                if (player.state == PlayState.FAILED) VideoFailed(item, retry = start)
                else Box(
                    Modifier.fillMaxSize().clickable(enabled = !live, role = Role.Button, onClickLabel = label(player.state, item.name), onClick = start),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                        StateGlyph(player.state, Color.White, 18.dp)
                    }
                }
            } else {
                VideoControls(player, onFullScreen = if (fullScreen) null else ({
                    player.pause()
                    images?.openMedia(item, player.positionMs)
                }))
            }
        }
    }
}

/** The video's surface. The player draws into it once the texture exists, and lets go when it leaves. */
@Composable
private fun VideoSurface(player: PlayerHandle) {
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = player.attach(Surface(st))
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { player.attach(null); return true }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/** Play and pause in the middle, the bar along the bottom; a tap shows or hides them, and they hide 2.5 s into playback. */
@Composable
private fun VideoControls(player: PlayerHandle, onFullScreen: (() -> Unit)?) {
    var shown by remember { mutableStateOf(true) }
    val playing = player.state == PlayState.PLAYING
    if (shown && playing) LaunchedEffect(Unit) { delay(2_500); shown = false }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { shown = !shown } }) {
        if (!shown) return@Box
        Box(
            Modifier.align(Alignment.Center).size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))
                .clickable(role = Role.Button, onClickLabel = if (playing) "Pause" else "Play") { player.toggle() },
            contentAlignment = Alignment.Center,
        ) { StateGlyph(player.state, Color.White, 18.dp) }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val tnum = CandyType.xxs.merge(TextStyle(fontFeatureSettings = "tnum"))
            Txt(mediaTime(player.positionMs), tnum, Color.White)
            Scrubber(player.positionMs, player.durationMs, player::seek, Modifier.weight(1f), fill = Color.White, track = Color.White.copy(alpha = 0.3f))
            Txt(mediaTime(player.durationMs), tnum, Color.White)
            if (onFullScreen != null) IconButton(Icons.Maximize2, "Full screen", tint = Color.White, size = 14.dp, box = 28.dp, onClick = onFullScreen)
        }
    }
}

/** MediaVideoPlayer's failure state: "Video unavailable · name" and Retry. */
@Composable
private fun VideoFailed(item: MediaItem, retry: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color.Black).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.TriangleAlert, Color.White.copy(alpha = 0.7f), 14.dp)
            Txt(listOf("Video unavailable", item.name).filter { it.isNotBlank() }.joinToString(" · "), CandyType.sm, Color.White.copy(alpha = 0.7f), maxLines = 2)
        }
        Txt(
            "Retry video", CandyType.smMedium, Color.White,
            modifier = Modifier.clip(RoundedCornerShape(Radius.md)).background(Color.White.copy(alpha = 0.15f)).clickable(role = Role.Button, onClick = retry)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** Pages whose scripts the user turned on, by item, for this run of the app. Off by default. */
private val scriptsOn = mutableStateMapOf<String, Boolean>()

/**
 * A page in a web view (HtmlRenderFrame.tsx, CandyWrapper HtmlRenderRowView): a header with its
 * name, the scripts switch and full screen, then the page at [height] dp, shrunk to the page when
 * it is shorter. Square in T3's look, 12dp corners under Redesign, as on the Mac. JavaScript is
 * off until the switch turns it on; the view reads no files; a tapped link opens in the browser.
 */
@Composable
fun HtmlFrame(item: MediaItem, height: Int, modifier: Modifier = Modifier) {
    val c = Candy.colors
    val images = LocalImages.current
    val scripts = scriptsOn[item.key] == true
    var contentHeight by remember(item.key) { mutableIntStateOf(0) }
    val url by produceState<String?>(null, images, item.key) { value = images?.mediaUrl(item.ref) ?: "" }
    val shape = RoundedCornerShape(if (c.redesign) Radius.lg else 0.dp)
    Column(modifier.fillMaxWidth().mediaSurface(shape)) {
        HtmlHeader(item, scripts, Color.Unspecified) { images?.openMedia(item, 0) }
        val frame = (if (contentHeight > 0) minOf(height, contentHeight) else height).coerceIn(80, 2000)
        Box(Modifier.fillMaxWidth().height(frame.dp).background(c.background), contentAlignment = Alignment.Center) {
            when (val u = url) {
                null -> Txt("Loading page", CandyType.xs, c.mutedForeground)
                "" -> Txt("Unable to load ${item.name}", CandyType.xs, c.mutedForeground)
                else -> PageView(u, scripts, Modifier.fillMaxSize()) { contentHeight = it }
            }
        }
    }
}

/** The page's name, its scripts switch and an action (full screen inline, close in the viewer). */
@Composable
private fun HtmlHeader(item: MediaItem, scripts: Boolean, tint: Color, onOpen: (() -> Unit)?) {
    val c = Candy.colors
    val fg = if (tint == Color.Unspecified) c.mutedForeground else tint
    Row(Modifier.fillMaxWidth().height(36.dp).padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.FileCode2, fg, 14.dp)
        Txt(item.name.removeSuffix(".html").ifBlank { "Page" }, CandyType.xsMedium, if (tint == Color.Unspecified) c.foreground else tint, maxLines = 1, modifier = Modifier.weight(1f))
        IconButton(Icons.Code, if (scripts) "Turn scripts off" else "Run the page's scripts", tint = if (scripts) c.infoForeground else fg, size = 14.dp, box = 28.dp) {
            scriptsOn[item.key] = !scripts
        }
        if (onOpen != null) IconButton(Icons.Maximize2, "Open ${item.name} full screen", tint = fg, size = 14.dp, box = 28.dp, onClick = onOpen)
    }
}

/**
 * A locked-down [WebView]: no file or content access, no storage, no windows, no geolocation,
 * scripts only when [scripts]. The first load is the page; a link the user taps opens in the
 * browser, and navigation nobody tapped is refused. Reports the page's height in dp.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PageView(url: String, scripts: Boolean, modifier: Modifier, onHeight: (Int) -> Unit) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.apply {
                    javaScriptEnabled = scripts
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    setGeolocationEnabled(false)
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    builtInZoomControls = true
                    displayZoomControls = false
                    loadWithOverviewMode = true
                    useWideViewPort = true
                }
                android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url.toString()
                        if (target.substringBefore('#') == view.url?.substringBefore('#')) return false
                        if (request.isForMainFrame && request.hasGesture()) {
                            runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        view.post { if (view.contentHeight > 0) onHeight(view.contentHeight) }
                    }
                }
                loadUrl(url)
            }
        },
        update = { web ->
            if (web.settings.javaScriptEnabled != scripts) {
                web.settings.javaScriptEnabled = scripts
                web.reload()
            }
        },
        onRelease = { it.stopLoading(); it.destroy() },
        modifier = modifier,
    )
}

/** An open media viewer: the item and where playback stood when it opened. */
data class MediaViewerState(val item: MediaItem, val startMs: Int)

/**
 * The full-screen viewer for videos, sounds and pages, in its own window over the system bars
 * (T3's expanded media dialog and MediaActions): Close and the name, then Copy path or URL, Open in
 * browser, Save and Share. A video or sound carries on from where the row stopped.
 */
@Composable
fun MediaViewerDialog(state: MediaViewerState, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        MediaViewer(state, onClose)
    }
}

@Composable
fun MediaViewer(state: MediaViewerState, onClose: () -> Unit) {
    val c = Candy.colors
    val item = state.item
    val images = LocalImages.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    val page = item.kind == MediaKind.HTML
    val bg = if (page) c.background else Color.Black
    val fg = if (page) c.foreground else Color.White
    Column(Modifier.fillMaxSize().background(bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.X, "Close", tint = fg, size = 20.dp, box = 44.dp, onClick = onClose)
            Txt(item.name, CandyType.smMedium, fg, maxLines = 1, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
            item.copyText?.let { text ->
                IconButton(Icons.Copy, if (item.ref is ImageRef.Direct) "Copy URL" else "Copy path", tint = fg, size = 20.dp, box = 44.dp) {
                    clipboard.setText(AnnotatedString(text))
                }
            }
            if (item.ref !is ImageRef.Local) IconButton(Icons.ExternalLink, "Open in browser", tint = fg, size = 20.dp, box = 44.dp) {
                scope.launch {
                    val url = images?.mediaUrl(item.ref)?.takeUnless { it.startsWith("data:") }
                    if (url == null) Toast.makeText(context, "The address is not available", Toast.LENGTH_SHORT).show()
                    else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) IconButton(Icons.Download, "Save", tint = fg, size = 20.dp, box = 44.dp) {
                scope.launch {
                    val saved = images != null && saveMedia(context, images, item)
                    Toast.makeText(context, if (saved) "Saved to ${saveFolder(item.kind)}" else "Could not save ${item.name}", Toast.LENGTH_SHORT).show()
                }
            }
            IconButton(Icons.Upload, "Share", tint = fg, size = 20.dp, box = 44.dp) {
                scope.launch {
                    val file = images?.let { shareCopy(context, it, item) }
                    if (file == null) Toast.makeText(context, "${item.name} is not available", Toast.LENGTH_SHORT).show()
                    else shareFile(context, file, item.mimeType)
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            when (item.kind) {
                MediaKind.VIDEO -> VideoPlayer(item, fullScreen = true, autoStartMs = state.startMs)
                MediaKind.AUDIO -> Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Box(Modifier.size(96.dp).clip(RoundedCornerShape(Radius.xl)).background(Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Music, Color.White, 40.dp)
                    }
                    AudioRow(item, Modifier.fillMaxWidth(), autoStartMs = state.startMs)
                }
                MediaKind.HTML -> {
                    val scripts = scriptsOn[item.key] == true
                    val url by produceState<String?>(null, images, item.key) { value = images?.mediaUrl(item.ref) ?: "" }
                    Column(Modifier.fillMaxSize()) {
                        HtmlHeader(item, scripts, Color.Unspecified, onOpen = null)
                        when (val u = url) {
                            null -> Txt("Loading page", CandyType.xs, c.mutedForeground, modifier = Modifier.padding(16.dp))
                            "" -> Txt("Unable to load ${item.name}", CandyType.xs, c.mutedForeground, modifier = Modifier.padding(16.dp))
                            else -> PageView(u, scripts, Modifier.fillMaxSize()) {}
                        }
                    }
                }
                MediaKind.IMAGE -> MediaView(item)
            }
        }
    }
}

private fun saveFolder(kind: MediaKind) = when (kind) {
    MediaKind.VIDEO -> "Movies/CandyWrapper"
    MediaKind.AUDIO -> "Music/CandyWrapper"
    else -> "Download/CandyWrapper"
}

/** A safe file name that keeps the item's extension, or takes one from its type. */
private fun mediaFileName(item: MediaItem): String {
    val raw = item.name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().take(80)
    if (raw.contains('.') && Media.mimeOfName(raw) != null) return raw
    val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mimeType) ?: "bin"
    return "${raw.substringBeforeLast('.').ifBlank { "media" }}.$ext"
}

/** Streams the original into Movies, Music or Download/CandyWrapper (Android 10 and later, no permission needed). */
private suspend fun saveMedia(context: Context, images: ThreadImages, item: MediaItem): Boolean = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext false
    val collection = when (item.kind) {
        MediaKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        MediaKind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, mediaFileName(item))
        put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, saveFolder(item.kind))
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values) ?: return@withContext false
    val ok = runCatching {
        resolver.openOutputStream(uri)?.use { out -> images.stream(item.ref) { it.copyTo(out) } } != null
    }.getOrDefault(false)
    if (ok) {
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    } else resolver.delete(uri, null, null)
    ok
}

/** A named copy under cache/share, for the FileProvider. */
private suspend fun shareCopy(context: Context, images: ThreadImages, item: MediaItem): File? = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val file = File(dir, mediaFileName(item))
    val ok = runCatching { images.stream(item.ref) { input -> file.outputStream().use { input.copyTo(it) } } != null }.getOrDefault(false)
    if (ok && file.length() > 0) file else { file.delete(); null }
}

private fun shareFile(context: Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
