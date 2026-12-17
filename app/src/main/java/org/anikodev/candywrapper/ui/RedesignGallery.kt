package org.anikodev.candywrapper.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.anikodev.candywrapper.core.media.GalleryImage
import org.anikodev.candywrapper.core.media.ThreadGallery
import org.anikodev.candywrapper.core.model.ThreadCost
import org.anikodev.candywrapper.core.model.ThreadListModel
import org.anikodev.candywrapper.core.model.ThreadSummary
import org.anikodev.candywrapper.core.sync.EnvironmentSession
import org.anikodev.candywrapper.core.sync.SubagentGroup
import org.anikodev.candywrapper.core.sync.ThreadExtras
import org.anikodev.candywrapper.core.sync.ThreadSession
import org.anikodev.candywrapper.core.sync.TimelineRow
import org.anikodev.candywrapper.core.sync.ToolGroup

// Redesign's header pill extras, after CandyWrapper's ThreadCostPillView, ThreadImageGalleryView and
// ThreadImageWallView: the thread's cost at API prices and the agents' image gallery.

/** The open thread's gallery and cost, and where "Open in thread" goes for a child thread's picture. */
@Stable
class HeaderExtras(val extras: ThreadExtras, val threadId: String, val openThread: (String) -> Unit)

val LocalHeaderExtras = compositionLocalOf<HeaderExtras?> { null }

/**
 * The gallery and cost for [threadId] while Redesign shows, fed off the main thread from the thread's
 * rows and its child threads in the shell. Null in T3's look, which has neither.
 */
@Composable
fun rememberHeaderExtras(
    session: EnvironmentSession,
    threadId: String,
    state: ThreadSession.State,
    summary: ThreadSummary?,
    shell: ThreadListModel,
    onOpenThread: (String) -> Unit,
): HeaderExtras? {
    if (!Candy.colors.redesign) return null
    val scope = remember(session, threadId) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    DisposableEffect(scope) { onDispose { scope.cancel() } }
    val extras = remember(scope) {
        HeaderExtras(ThreadExtras(threadId, { method, params -> session.request(method, params, 30_000) }, scope), threadId, onOpenThread)
    }
    LaunchedEffect(extras, state.items, state.running, state.subagents, summary?.updatedAt, shell) {
        withContext(Dispatchers.Default) {
            val rows = state.items.flatMap { item ->
                when (item) {
                    is TimelineRow -> listOf(item.row)
                    is ToolGroup -> item.rows.map { it.row }
                    is SubagentGroup -> item.rows.map { it.row }
                }
            }
            val children = ThreadExtras.children(threadId, shell.subagentsOn(session.id), state.subagents)
            extras.extras.update(rows, state.running, summary?.updatedAt ?: 0, state.meta.model?.model, children)
        }
    }
    return extras
}

/** What the header pill shows of the extras, as plain state for the screenshot tests. */
data class HeaderExtrasView(
    val cost: ThreadCost.Breakdown? = null,
    val images: List<GalleryImage> = emptyList(),
    val unseen: Boolean = false,
)

/** The pill's figure, 6dp either side; a tap shows the breakdown, as the Mac's click does. */
@Composable
fun CostFigure(cost: ThreadCost.Breakdown, onOpen: () -> Unit) {
    val c = Candy.colors
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Radius.md)
    Box {
        Box(
            Modifier.fillMaxHeight().padding(vertical = 4.dp).clip(shape).background(if (open) c.accent else Color.Transparent)
                .clickable(role = Role.Button, onClickLabel = "Show the cost breakdown") { open = true; onOpen() }
                .semantics { contentDescription = "Estimated cost at API prices, ${cost.label.replace("≥ ", "at least ")}" }
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Txt(cost.label, CostType, if (open) c.foreground else c.mutedForeground, maxLines = 1)
        }
        Menu(open, { open = false }, alignEnd = true, minWidth = 264.dp, maxWidth = 300.dp) { CostCard(cost) }
    }
}

private val CostType = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, fontFeatureSettings = "tnum")

/** The breakdown (ThreadCostDetailsView): tokens and cost per kind, the subagents, then what the figure leaves out. */
@Composable
fun CostCard(b: ThreadCost.Breakdown) {
    val c = Candy.colors
    val tnum = CandyType.xs.merge(TextStyle(fontFeatureSettings = "tnum"))
    @Composable
    fun line(name: String, count: String, usd: String, strong: Boolean = false, indent: Dp = 0.dp) {
        val color = if (strong) c.foreground else c.secondaryLabel
        Row(Modifier.fillMaxWidth().padding(start = indent).heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(name, if (strong) CandyType.smMedium else CandyType.xs, color, maxLines = 1, modifier = Modifier.weight(1f))
            Txt(count, tnum, c.secondaryLabel, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
            Txt(usd, if (strong) CandyType.smMedium.merge(TextStyle(fontFeatureSettings = "tnum")) else tnum, color, maxLines = 1,
                modifier = Modifier.widthIn(min = 64.dp), align = TextAlign.End)
        }
    }
    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        line("API cost estimate", "", b.label, strong = true)
        Spacer(Modifier.height(4.dp))
        val t = b.tokens
        line("Input", ThreadCost.tokensLabel(maxOf(0.0, t.input - t.cached - t.cacheWrite)), ThreadCost.money(b.inputUsd))
        line("Cached input", ThreadCost.tokensLabel(t.cached), ThreadCost.money(b.cachedUsd))
        if (t.cacheWrite > 0) line("Cache writes", ThreadCost.tokensLabel(t.cacheWrite), ThreadCost.money(b.cacheWriteUsd))
        line("Output", ThreadCost.tokensLabel(t.output), ThreadCost.money(b.outputUsd))
        if (b.subagents.isNotEmpty()) {
            line("Subagents (${b.subagents.size})", ThreadCost.tokensLabel(b.subagents.sumOf { it.tokens.input + it.tokens.output }), ThreadCost.money(b.subagentsUsd))
            // ponytail: a list up to five, the summed row alone past that, as on the Mac; a scrolling list if threads run more
            if (b.subagents.size <= 5) for (s in b.subagents) line(s.title, ThreadCost.shortModel(s.models.firstOrNull().orEmpty()), ThreadCost.money(s.usd), indent = 10.dp)
        }
        val note = ThreadCost.note(b)
        if (note.isNotEmpty()) Txt(note, CandyType.xs, c.mutedForeground, modifier = Modifier.padding(top = 6.dp))
    }
}

/** The gallery's toggle: the image glyph, with a dot while pictures arrived since it last showed. */
@Composable
fun GalleryToggle(count: Int, unseen: Boolean, onClick: () -> Unit) {
    val c = Candy.colors
    Box {
        PillIcon(Icons.Image, if (unseen) "Agent images, $count, new since you looked" else "Agent images, $count", onClick = onClick)
        if (unseen) Box(Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = 7.dp).size(6.dp).background(c.primary, CircleShape))
    }
}

/**
 * The toggle and everything it opens: the sheet (the Mac's card under the pill), the full-screen wall
 * (the Mac's Open gallery) and one picture large in the viewer, with its caption and Open in thread.
 */
@Composable
fun HeaderGallery(view: HeaderExtrasView, extras: HeaderExtras?) {
    var sheet by remember { mutableStateOf(false) }
    var wall by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    val images = view.images
    val open = sheet || wall || viewing != null
    LaunchedEffect(extras, open) { extras?.extras?.setGalleryOpen(open) }
    if (images.isEmpty() && !open) return
    GalleryToggle(images.size, view.unseen) { sheet = true }
    if (sheet) GallerySheet(images, extras, onTile = { viewing = it }, onOpenWall = { sheet = false; wall = true }, onDismiss = { sheet = false })
    if (wall) GalleryWall(images, extras, onTile = { viewing = it }, onClose = { wall = false })
    viewing?.let { index ->
        if (images.isEmpty()) { viewing = null; return@let }
        val now = remember(index) { wallClock() }
        ImageViewerDialog(
            ViewerState(images.map { it.stored ?: it.ref }, index.coerceIn(images.indices)),
            footer = { page -> images.getOrNull(page)?.let { image -> ViewerFooter(image, now, extras) { viewing = null; sheet = false; wall = false } } },
            onClose = { viewing = null },
        )
    }
}

/** The large picture's caption, and Open in thread for a child thread's picture (the Mac's footer). */
@Composable
private fun ViewerFooter(image: GalleryImage, now: Long, extras: HeaderExtras?, closeAll: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt(ThreadGallery.caption(image, relativeTime(image.atMs, now), long = true) + " · " + image.name, CandyType.xs, Color.White.copy(alpha = 0.8f),
            maxLines = 2, modifier = Modifier.weight(1f))
        if (extras != null && image.threadId != extras.threadId) {
            Row(
                Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { closeAll(); extras.openThread(image.threadId) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.ExternalLink, Color.White, 14.dp)
                Txt("Open in thread", CandyType.smMedium, Color.White, maxLines = 1)
            }
        }
    }
}

/** Pictures newest first in a masonry, on a sheet that rises from the bottom (the Mac's card under the pill). */
@Composable
fun GallerySheet(images: List<GalleryImage>, extras: HeaderExtras?, onTile: (Int) -> Unit, onOpenWall: () -> Unit, onDismiss: () -> Unit) {
    val c = Candy.colors
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    LaunchedEffect(shown.isIdle, shown.currentState) { if (shown.isIdle && !shown.currentState && !shown.targetState) onDismiss() }
    val close = { shown.targetState = false }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val tallest = maxHeight * 0.82f
            AnimatedVisibility(shown, Modifier.matchParentSize(), enter = fadeIn(Motion.sheet()), exit = fadeOut(Motion.sheet())) {
                Box(Modifier.fillMaxSize().background(c.scrim).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = close))
            }
            AnimatedVisibility(
                shown, Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(Motion.sheet()) { it / 3 } + fadeIn(Motion.sheet()),
                exit = slideOutVertically(Motion.sheet()) { it / 3 } + fadeOut(Motion.sheet()),
            ) {
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.windowInsetsPadding(BottomInsets).padding(8.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = tallest)
                        .floating(shape, c.sidebar.copy(alpha = 0.92f)).clip(shape)
                        .clickable(remember { MutableInteractionSource() }, null) {},
                ) {
                    GalleryBar("Agent images", images.size, CandyType.smMedium) {
                        if (images.isNotEmpty()) PillIcon(Icons.Maximize2, "Open gallery", onClick = onOpenWall)
                    }
                    if (images.isEmpty()) {
                        Txt("No images yet", CandyType.xs, c.mutedForeground, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp))
                    } else {
                        GalleryGrid(images, extras, 150.dp, Modifier.weight(1f, fill = false), onTile)
                    }
                }
            }
        }
    }
}

/** Every picture as a full-screen masonry (the Mac's route modal), a column more on a wider screen. */
@Composable
fun GalleryWall(images: List<GalleryImage>, extras: HeaderExtras?, onTile: (Int) -> Unit, onClose: () -> Unit) {
    val c = Candy.colors
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.safeDrawing).semantics { contentDescription = "Agent images" }) {
            GalleryBar("Agent images", images.size, CandyType.base) { PillIcon(Icons.X, "Close", onClick = onClose) }
            GalleryGrid(images, extras, 110.dp, Modifier.weight(1f), onTile)
        }
    }
}

@Composable
private fun GalleryBar(title: String, count: Int, style: TextStyle, trailing: @Composable () -> Unit) {
    val c = Candy.colors
    Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(title, style, c.foreground, maxLines = 1, modifier = Modifier.weight(1f).semantics { heading() })
        Txt("$count", CandyType.xs, c.mutedForeground, maxLines = 1, modifier = Modifier.padding(end = 4.dp))
        trailing()
    }
}

@Composable
private fun GalleryGrid(images: List<GalleryImage>, extras: HeaderExtras?, column: Dp, modifier: Modifier, onTile: (Int) -> Unit) {
    val now = remember(images) { wallClock() }
    LazyVerticalStaggeredGrid(
        StaggeredGridCells.Adaptive(column),
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 10.dp, top = 2.dp),
        verticalItemSpacing = 8.dp,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The merge keeps one tile per dedupeKey, so it is unique; two views of one path at one time can share a pixelKey,
        // and a repeated key crashes a lazy grid.
        items(images, key = { it.dedupeKey }) { image ->
            GalleryTile(image, ThreadGallery.caption(image, relativeTime(image.atMs, now)), extras) { onTile(images.indexOf(image)) }
        }
    }
}

/**
 * One picture at its own proportions, from the server's copy first, then the file or output itself.
 * A tile no source loads leaves the gallery; a loaded one reports its bytes' hash, so the same
 * picture from two sources becomes one tile.
 */
@Composable
private fun GalleryTile(image: GalleryImage, caption: String, extras: HeaderExtras?, onClick: () -> Unit) {
    val c = Candy.colors
    val images = LocalImages.current
    val px = with(LocalDensity.current) { 220.dp.roundToPx() }
    val bitmap by produceState(image.attempts.firstNotNullOfOrNull { images?.cached(it, px) }, images, image.pixelKey) {
        if (value != null || images == null) return@produceState
        for (ref in image.attempts) {
            val loaded = images.load(ref, px) ?: continue
            value = loaded
            if (image.contentHash == null && extras != null) {
                val hash = withContext(Dispatchers.IO) { images.file(ref)?.let { f -> runCatching { sha256(f.readBytes()) }.getOrNull() } }
                if (hash != null) extras.extras.recordHash(image, hash)
            }
            return@produceState
        }
        extras?.extras?.markFailed(image)
    }
    val known = remember(image.pixelKey) { image.attempts.firstNotNullOfOrNull { images?.size(it) } }
    // A size of 0 x 0 gives NaN, which aspectRatio rejects with a crash; fall back to 4:3.
    val ratio = known?.takeIf { it.width > 0 && it.height > 0 }?.let { it.height.toFloat() / it.width }
        ?: bitmap?.takeIf { it.width > 0 && it.height > 0 }?.let { it.height.toFloat() / it.width } ?: 0.75f
    val aspect = ratio.coerceIn(0.3f, 3f)
    val shape = RoundedCornerShape(Radius.md)
    Column(
        Modifier.clickable(role = Role.Image, onClickLabel = "Open image", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = image.name + ", " + caption },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f / aspect).clip(shape).background(c.muted.copy(alpha = c.muted.alpha * 0.5f))) {
            bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Txt(caption, CandyType.xs, c.mutedForeground, maxLines = 1)
    }
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
