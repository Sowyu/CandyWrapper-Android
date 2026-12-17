package org.anikodev.candywrapper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.unit.dp
import org.anikodev.candywrapper.core.model.RootTurnStatus
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.SubagentStrip
import org.anikodev.candywrapper.core.model.Subagents
import org.anikodev.candywrapper.core.sync.SubagentGroup
import org.anikodev.candywrapper.core.sync.TimelineRow

private val Tabular = TextStyle(fontFeatureSettings = "tnum")

/**
 * Subagents inline with the turn's work, one 24dp line each, as T3 (`V2LifecycleRow` in a `WorkLogBlock`,
 * TimelineV2EventRow.tsx:23-50 at 6316) and the Mac's `SubagentLineView` draw them: the provider's glyph in a 24dp
 * cell, the title, then the result or progress muted, and at the right the elapsed time and a still status mark.
 * Redesign keeps the line but draws the glyph mono, the title in regular weight, no detail, and a status word in
 * place of the mark. A line opens its child thread. Past three, "Show N more" opens the rest.
 */
@Composable
fun SubagentGroupView(group: SubagentGroup, host: TimelineHost) {
    val all = host.isOpen(group.key)
    Column(Modifier.fillMaxWidth()) {
        for (r in if (all) group.rows else group.shown) {
            val record = host.subagents[r.row.subagentId]
            val status = record?.status ?: r.row.status
            SubagentLine(
                title = Subagents.displayTitle(record?.title?.takeIf { r.row.title == "Subagent" } ?: r.row.title),
                detail = record?.detail, status = status, startedAt = record?.startedAt ?: 0, completedAt = record?.completedAt ?: 0,
                driver = r.row.driver ?: record?.driver, open = (r.row.childThreadId ?: record?.childThreadId)?.let { id -> { host.openThread(id) } },
            )
        }
        if (group.hidden > 0) ShowMore(all, group.hidden) { host.toggle(group.key) }
    }
}

/** "Show N more" or "Show less" under the last line: `ms-7`, `text-xs font-medium`, muted, with a 14dp chevron. */
@Composable
private fun ShowMore(all: Boolean, hidden: Int, toggle: () -> Unit) {
    val c = Candy.colors
    Row(
        Modifier.padding(start = 28.dp).heightIn(min = 24.dp).clip(RoundedCornerShape(Radius.md))
            .clickable(role = Role.Button, onClick = toggle).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Txt(if (all) "Show less" else "Show $hidden more", CandyType.xsMedium, c.mutedForeground, maxLines = 1)
        Icon(if (all) Icons.ChevronUp else Icons.ChevronDown, c.mutedForeground, 14.dp)
    }
}

/**
 * One subagent line (`WorkLogLine`: `min-h-6 gap-1.5 text-sm`, the button's `px-0.5 py-0.5`). [detail] is the
 * muted text after the title, red when the subagent failed; [needsInput] takes its place in the warning colour.
 */
@Composable
private fun SubagentLine(
    title: String, detail: String?, status: String, startedAt: Long, completedAt: Long, driver: String?,
    open: (() -> Unit)?, needsInput: Boolean = false, redOnFailure: Boolean = true,
) {
    val c = Candy.colors
    val redesign = c.redesign
    val failed = status == "failed"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 28.dp).clip(RoundedCornerShape(if (redesign) Radius.md else 6.dp))
            .let { m -> open?.let { m.clickable(role = Role.Button, onClickLabel = "Open subagent", onClick = it) } ?: m }
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val (glyph, tint) = providerIcon(driver?.ifEmpty { null })
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(glyph, if (redesign) c.iconMuted else tint, 16.dp) }
        // Title then detail in one run, so the title keeps its room and the detail takes what is left.
        val shown = when {
            needsInput -> "Needs input"
            redesign -> null
            else -> detail?.takeIf { it != title }
        }
        val line = remember(title, shown, redesign, failed, needsInput, redOnFailure, c) {
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.foreground, fontWeight = if (redesign) FontWeight.Normal else FontWeight.Medium)) { append(title) }
                if (shown != null) {
                    append("  ")
                    withStyle(SpanStyle(color = if (needsInput) c.warningForeground else if (failed && redOnFailure) c.errorForeground else c.mutedForeground)) { append(shown) }
                }
            }
        }
        BasicText(line, Modifier.weight(1f), style = CandyType.sm, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(end = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (redesign) Subagents.redesignStatus(status, needsInput)?.let { word ->
                Txt(word, CandyType.xs, when (word) { "Failed" -> c.errorForeground; "Needs input" -> c.warningForeground; else -> c.mutedForeground }, maxLines = 1)
            }
            SubagentElapsed(status, startedAt, completedAt)
            if (!redesign) StatusMark(status)
        }
    }
}

/** The elapsed time ("1m 05s"): it ticks with the shared second ticker only while the subagent runs. */
@Composable
private fun SubagentElapsed(status: String, startedAt: Long, completedAt: Long) {
    if (startedAt <= 0) return
    val c = Candy.colors
    val style = CandyType.xs.merge(Tabular)
    if (Subagents.isWorkActive(status)) TickingText(startedAt, Subagents::longElapsed, style, c.mutedForeground)
    else if (completedAt > 0) Txt(Subagents.longElapsed(completedAt - startedAt), style, c.mutedForeground, maxLines = 1)
}

/** The 14dp mark after the time. T3's spinner is a still loader here: nothing turns without progress (AGENTS.md). */
@Composable
private fun StatusMark(status: String) {
    val c = Candy.colors
    val (icon, tint) = when {
        status == "failed" -> Icons.X to c.error
        status == "completed" -> Icons.Check to c.success
        Subagents.isWorkActive(status) -> Icons.LoaderCircle to c.mutedForeground
        else -> Icons.CircleStop to c.mutedForeground
    }
    Icon(icon, tint, 14.dp, description = Subagents.statusLabel(status))
}

/**
 * The Mac's subagent pill (SubagentStripPillView) at the right of the row above the composer: a status glyph (the
 * moving grid while any agent works, a muted check once all are done, a red alert when one failed), then each
 * provider's logo with its count, live agents while any run, else all of them, and an up chevron. A tap opens
 * the Agents sheet.
 */
@Composable
fun SubagentsPill(strip: SubagentStrip, onClick: () -> Unit) {
    val c = Candy.colors
    val shape = RoundedCornerShape(Radius.md)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val tint = if (pressed) c.foreground else c.mutedForeground
    val live = strip.rows.filter { !it.finished }
    val groups = remember(strip) { (live.ifEmpty { strip.rows }).groupBy { it.driver.ifEmpty { null } }.map { (d, rows) -> d to rows.size } }
    Row(
        Modifier.height(Pill.height).let { if (c.redesign) it.floating(shape) else it.clip(shape).background(c.card).border(1.dp, c.border, shape) }
            .clickable(source, null, role = Role.Button, onClickLabel = "Show agents", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${strip.activeCount} of ${strip.rows.size} agents working" }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when {
            live.isNotEmpty() -> DotGrid(c.info, Modifier.size(12.dp), running = true, small = true)
            strip.rows.any { it.status == SubagentStrip.Status.FAILED } -> Icon(Icons.CircleAlert, c.error, 12.dp)
            else -> Icon(Icons.CircleCheck, c.mutedForeground, 12.dp)
        }
        for ((driver, count) in groups) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                val glyph = providerIcon(driver).first
                // Muted like the Mac's pill (ProviderIcon in mutedForeground), not the brand colour.
                Icon(glyph, tint, 12.dp)
                Txt("$count", CandyType.xsMedium.merge(Tabular), if (pressed) c.foreground else c.secondaryLabel, maxLines = 1)
            }
        }
        Icon(Icons.ChevronUp, tint, 12.dp)
    }
}

/** "Back to parent" over a subagent's composer, styled as [SubagentsPill]: the up-left arrow and its label. */
@Composable
fun BackToParentPill(onClick: () -> Unit) {
    val c = Candy.colors
    val shape = RoundedCornerShape(Radius.md)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Row(
        Modifier.height(Pill.height).let { if (c.redesign) it.floating(shape) else it.clip(shape).background(c.card).border(1.dp, c.border, shape) }
            .clickable(source, null, role = Role.Button, onClickLabel = "Open parent thread", onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.ArrowUpLeft, if (pressed) c.foreground else c.mutedForeground, 14.dp)
        Txt("Back to parent", CandyType.xsMedium, if (pressed) c.foreground else c.secondaryLabel, maxLines = 1)
    }
}

/**
 * The Agents sheet (T3's phone `ThreadAgentsScreen` as a sheet): X and "Agents" on top, then a row per subagent split by
 * hairlines. A row reads status dot, title, "· Working" and the time on its first line, the provider glyph and
 * "Claude · Opus 5.5 · Medium" on its second; a tap opens the child thread, and a running row that T3 can stop alone
 * ([SubagentStrip.Row.stoppable]) carries a round red stop button. [stopping] holds rows whose stop is in flight.
 */
@Composable
fun BoxScope.AgentsSheet(
    strip: SubagentStrip,
    /** The model's name as the picker shows it, from the provider instance and slug. */
    modelName: (instanceId: String, slug: String) -> String?,
    onOpen: (String) -> Unit,
    onStop: ((SubagentStrip.Row) -> Unit)?,
    stopping: Set<String> = emptySet(),
    onDismiss: () -> Unit,
) {
    val c = Candy.colors
    Sheet(onDismiss) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.X, "Close", tint = c.foreground, onClick = onDismiss)
            Txt("Agents", CandyType.lg, c.foreground, maxLines = 1, modifier = Modifier.padding(start = 4.dp).semantics { heading() })
        }
        for ((i, r) in strip.rows.withIndex()) {
            if (i > 0) Divider(Modifier.padding(start = 16.dp))
            AgentRow(r, modelName, onOpen, onStop?.takeIf { r.stoppable }, r.id in stopping)
        }
    }
}

@Composable
private fun AgentRow(r: SubagentStrip.Row, modelName: (String, String) -> String?, onOpen: (String) -> Unit, onStop: ((SubagentStrip.Row) -> Unit)?, stopping: Boolean) {
    val c = Candy.colors
    val (word, tone) = when (r.status) {
        SubagentStrip.Status.RUNNING -> "Working" to c.infoForeground
        SubagentStrip.Status.WAITING -> "Waiting" to c.mutedForeground
        SubagentStrip.Status.NEEDS_INPUT -> "Needs input" to c.warningForeground
        SubagentStrip.Status.DONE -> "Done" to c.mutedForeground
        SubagentStrip.Status.FAILED -> "Failed" to c.errorForeground
    }
    val dot = when (r.status) {
        SubagentStrip.Status.RUNNING -> c.info
        SubagentStrip.Status.WAITING -> c.mutedForeground
        SubagentStrip.Status.NEEDS_INPUT -> c.warning
        SubagentStrip.Status.DONE -> c.success
        SubagentStrip.Status.FAILED -> c.error
    }
    val model = r.model?.let { slug -> modelName(r.providerInstanceId, slug)?.removePrefix("Claude ") ?: Subagents.cardModelName(slug) }
    val line = listOfNotNull(Subagents.providerName(r.driver), model, r.effort?.let(Subagents::effortLabel)).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .let { m -> r.childThreadId?.let { id -> m.clickable(role = Role.Button, onClickLabel = "Open agent") { onOpen(id) } } ?: m }
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Txt(r.title, CandyType.smMedium, c.foreground, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                Txt("· $word", CandyType.sm, tone, maxLines = 1)
                SubagentElapsed(stripRaw(r.status), r.startedAt, r.completedAt)
                if (r.childThreadId != null) Icon(Icons.ChevronRight, c.mutedForeground, 14.dp)
            }
            if (line.isNotEmpty()) Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val (glyph, tint) = providerIcon(r.driver.ifEmpty { null })
                Icon(glyph, if (c.redesign) c.iconMuted else tint, 12.dp)
                Txt(line, CandyType.xs, c.mutedForeground, maxLines = 1)
            }
        }
        if (onStop != null) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(c.error.copy(alpha = if (c.dark) 0.18f else 0.12f))
                    .clickable(enabled = !stopping, role = Role.Button, onClickLabel = "Stop ${r.title}") { onStop(r) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Square, if (stopping) c.mutedForeground else c.errorForeground, 12.dp, description = "Stop") }
        }
    }
}

private fun stripRaw(s: SubagentStrip.Status) = when (s) {
    SubagentStrip.Status.RUNNING, SubagentStrip.Status.NEEDS_INPUT -> "running"
    SubagentStrip.Status.WAITING -> "waiting"
    SubagentStrip.Status.DONE -> "completed"
    SubagentStrip.Status.FAILED -> "failed"
}

/** "Subagent of <parent>" over a child's timeline (ChatView `parentThreadLink`, the Mac's `TimelineParentLinkView`). */
@Composable
fun ParentLink(title: String, onOpen: () -> Unit) {
    val c = Candy.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = "Open parent thread", onClick = onOpen)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Bot, c.mutedForeground, 16.dp)
        Txt("Subagent of", CandyType.sm, c.foreground)
        Txt(title, CandyType.sm, c.mutedForeground, maxLines = 1, modifier = Modifier.weight(1f))
        Icon(Icons.ArrowUpLeft, c.mutedForeground, 14.dp)
    }
}

/**
 * `ProviderSubagentBar` (ProviderSubagentBar.tsx:18-93): stands in for the composer on a provider-native
 * subagent thread, which takes no messages. The model, how long it has worked, and the way back to the
 * parent. "Runs on its own" shows from 640dp; below 320dp "Open parent" keeps only its glyph.
 */
@Composable
fun ProviderSubagentBar(driver: String?, model: String, effort: String?, status: RootTurnStatus?, onOpenParent: (() -> Unit)?) {
    val c = Candy.colors
    // A closed card where the composer would be: nothing sits under it.
    val shape = RoundedCornerShape(Radius.xl + 2.dp)
    Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).clip(shape).background(if (c.redesign) c.paneTint() else c.card).border(1.dp, c.cardBorder(), shape).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 640.dp
            val narrow = maxWidth < 320.dp
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val (glyph, tint) = providerIcon(driver)
                Icon(glyph, tint, 16.dp)
                Column(Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Txt(model, CandyType.smMedium, c.foreground, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                        effort?.let { Txt(it, CandyType.sm, c.mutedForeground, maxLines = 1) }
                    }
                    val style = CandyType.xs.merge(Tabular)
                    if (status != null && Subagents.isWorkActive(status.status) && status.startedAt > 0) {
                        TickingText(status.startedAt, { Subagents.barStatus(status, status.startedAt + it) }, style, c.mutedForeground)
                    } else Txt(Subagents.barStatus(status, 0), style, c.mutedForeground)
                }
                if (wide) Txt("Runs on its own", CandyType.sm, c.mutedForeground)
                if (onOpenParent != null) {
                    if (narrow) IconButton(Icons.ArrowUpLeft, "Open parent", tint = c.foreground, onClick = onOpenParent)
                    else CButton("Open parent", kind = ButtonKind.GHOST, size = ButtonSize.SM, icon = Icons.ArrowUpLeft, onClick = onOpenParent)
                }
            }
        }
    }
}

