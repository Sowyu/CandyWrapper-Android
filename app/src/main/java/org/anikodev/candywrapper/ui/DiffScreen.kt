package org.anikodev.candywrapper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.style.TextAlign
import org.anikodev.candywrapper.core.diff.DiffLine
import org.anikodev.candywrapper.core.diff.LineKind
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.anikodev.candywrapper.AppGraph
import org.anikodev.candywrapper.core.diff.DiffFile
import org.anikodev.candywrapper.core.diff.UnifiedDiff
import org.anikodev.candywrapper.core.sync.EnvironmentSession
import org.anikodev.candywrapper.core.timing.Timeline

/**
 * One run's changes as a native unified diff: a header per file, then its numbered lines. The
 * patch is fetched and parsed off the main thread; each line is its own list item.
 */
@Composable
fun DiffScreen(graph: AppGraph, nav: Navigator, screen: Screen.Diff) {
    val session = graph.environments.session(screen.envId)
    if (session == null) {
        LaunchedEffect(Unit) { nav.pop() }
        return
    }
    val thread = remember(screen) { session.thread(screen.threadId) }
    var files by remember { mutableStateOf<List<DiffFile>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var wrap by rememberSaveable { mutableStateOf(true) }
    val collapsed = remember { mutableStateMapOf<Int, Boolean>() }
    LaunchedEffect(attempt) {
        error = null
        val start = Timeline.nowMs()
        try {
            val text = thread.checkpointDiff(screen.checkpointId)
            if (text == null) {
                error = "The computer has no diff for this run. Its checkpoint may be gone."
            } else {
                files = withContext(Dispatchers.Default) { UnifiedDiff.parse(text) }
                Timeline.span("diff.loaded", start, "${files!!.size} files, ${text.length} chars")
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error = EnvironmentSession.describe(e)
        }
    }
    DiffPanel(
        screen.title, files, error, wrap, collapsed,
        onBack = { nav.pop() },
        onWrap = { wrap = !wrap },
        onToggle = { collapsed[it] = !(collapsed[it] ?: false) },
        onRetry = { attempt++ },
    )
}

/** One run's diff from plain state: [files] is null while it loads; [collapsed] holds the folded files by index. */
@Composable
fun DiffPanel(
    title: String,
    files: List<DiffFile>?,
    error: String?,
    wrap: Boolean,
    collapsed: Map<Int, Boolean>,
    onBack: () -> Unit = {},
    onWrap: () -> Unit = {},
    onToggle: (Int) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val c = Candy.colors
    val totals = remember(files) { files?.let { f -> f.sumOf { it.additions } to f.sumOf { it.deletions } } }
    Column(Modifier.fillMaxSize()) {
        TopBar(title, onBack = onBack, subtitle = totals?.let { "+${it.first} −${it.second} · ${files!!.size} files" }) {
            IconButton(Icons.TextWrap, if (wrap) "Stop wrapping lines" else "Wrap long lines", tint = if (wrap) c.foreground else c.iconMuted, onClick = onWrap)
        }
        when {
            error != null -> Notice(error, c.foreground, c.muted, Modifier.padding(16.dp), action = "Retry", onAction = onRetry)
            files == null -> Txt("Loading the diff", CandyType.sm, c.mutedForeground, modifier = Modifier.padding(16.dp))
            files.isEmpty() -> EmptyState("No changes", "This run left the files as they were.", icon = if (c.redesign) Icons.History else null)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                files.forEachIndexed { index, file ->
                    val folded = collapsed[index] == true
                    item(key = "file:$index", contentType = "file") {
                        if (c.redesign) RedesignFileHeader(file, folded) { onToggle(index) } else FileHeader(file, folded) { onToggle(index) }
                    }
                    if (!folded) {
                        if (file.binary) item(key = "bin:$index", contentType = "note") { Txt("Binary file", CandyType.xs, c.mutedForeground, modifier = Modifier.padding(16.dp)) }
                        items(file.lines.size, key = { "l:$index:$it" }, contentType = { "line" }) { i ->
                            if (c.redesign) RedesignDiffLine(file.lines, i, wrap) else DiffLineView(file.lines[i], wrap, numbers = true)
                        }
                    }
                }
                item(key = "nav", contentType = "spacer") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
            }
        }
    }
}

@Composable
private fun FileHeader(file: DiffFile, collapsed: Boolean, onToggle: () -> Unit) {
    val c = Candy.colors
    Column(Modifier.fillMaxWidth().background(c.background)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = if (collapsed) "Show lines" else "Hide lines", onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (collapsed) Icons.ChevronRight else Icons.ChevronDown, c.mutedForeground, 15.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Txt(file.path.substringAfterLast('/'), CandyType.smMedium, c.foreground, maxLines = 1)
                val dir = file.path.substringBeforeLast('/', "")
                val renamed = file.oldPath?.let { "from $it" }
                if (dir.isNotEmpty() || renamed != null) Txt(listOfNotNull(dir.ifEmpty { null }, renamed).joinToString(" · "), CandyType.xs, c.mutedForeground, maxLines = 1)
            }
            Txt("+${file.additions}", CandyType.monoSmall, c.diffAdditionForeground)
            Spacer(Modifier.width(8.dp))
            Txt("−${file.deletions}", CandyType.monoSmall, c.diffDeletionForeground)
        }
        Divider()
    }
}

/**
 * Redesign's file header, the Mac's unified diff (design/redesign-baseline/diff-modified.unified): the
 * chevron, the changed-file glyph, the whole path, then +N −N at the right edge, on the ground with no
 * rule under it.
 */
@Composable
private fun RedesignFileHeader(file: DiffFile, collapsed: Boolean, onToggle: () -> Unit) {
    val c = Candy.colors
    Row(
        Modifier.fillMaxWidth().background(c.background).heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClickLabel = if (collapsed) "Show lines" else "Hide lines", onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (collapsed) Icons.ChevronRight else Icons.ChevronDown, c.mutedForeground, 14.dp)
        Icon(Icons.CircleDot, c.mutedForeground, 16.dp)
        Column(Modifier.weight(1f)) {
            Txt(file.path, CandyType.sm, c.foreground, maxLines = 1)
            file.oldPath?.let { Txt("from $it", CandyType.xs, c.mutedForeground, maxLines = 1) }
        }
        Txt("+${file.additions}", CandyType.monoSmall, c.diffAdditionForeground)
        Txt("−${file.deletions}", CandyType.monoSmall, c.diffDeletionForeground)
    }
}

/**
 * Redesign's diff line, as the Mac draws a unified diff: one number column (the old number on a removed
 * line, else the new one) in the line's colour, a 3dp bar at the left edge (solid green for added,
 * dashed red for removed), the tinted fill from the text column on, and no +/- marks. A hunk header
 * becomes "N unmodified lines" between two hairlines, or nothing when it skips none.
 */
@Composable
private fun RedesignDiffLine(lines: List<DiffLine>, index: Int, wrap: Boolean) {
    val c = Candy.colors
    val line = lines[index]
    if (line.kind == LineKind.HUNK) {
        val skipped = remember(lines, index) { UnifiedDiff.unmodifiedBefore(lines, index) }
        if (skipped == 0) return
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Divider(Modifier.weight(1f), color = c.rim())
            Txt(if (skipped == 1) "1 unmodified line" else "$skipped unmodified lines", CandyType.xs, c.mutedForeground, modifier = Modifier.padding(horizontal = 8.dp))
            Divider(Modifier.weight(1f), color = c.rim())
        }
        return
    }
    val (fill, numberColor, bar) = when (line.kind) {
        LineKind.ADDED -> Triple(c.diffAdditionSurface, c.diffAdditionForeground, c.diffAdditionForeground)
        LineKind.REMOVED -> Triple(c.diffDeletionSurface, c.diffDeletionForeground, c.diffDeletionForeground)
        else -> Triple(Color.Transparent, c.mutedForeground, Color.Transparent)
    }
    val number = if (line.kind == LineKind.REMOVED) line.oldLine else line.newLine
    val dashed = line.kind == LineKind.REMOVED
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).drawBehind {
            if (bar == Color.Transparent) return@drawBehind
            val w = 3.dp.toPx()
            drawLine(bar, Offset(w / 2, 0f), Offset(w / 2, size.height), w,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx())) else null)
        },
    ) {
        Txt(if (number > 0) number.toString() else "", CandyType.monoSmall, numberColor, align = TextAlign.End,
            modifier = Modifier.width(44.dp).padding(end = 8.dp, top = 1.dp, bottom = 1.dp))
        Txt(line.text.ifEmpty { " " }, CandyType.monoSmall, if (line.kind == LineKind.NOTE) c.mutedForeground else c.foreground,
            maxLines = if (wrap) Int.MAX_VALUE else 1,
            modifier = Modifier.weight(1f).fillMaxHeight().background(fill).padding(horizontal = 8.dp, vertical = 1.dp))
    }
}
