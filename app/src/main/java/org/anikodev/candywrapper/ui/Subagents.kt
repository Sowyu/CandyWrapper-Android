package org.anikodev.candywrapper.ui

import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * The line over the composer while subagents run (T3's background work banner at 6316: the dashed circle,
 * "Waiting on 3 subagents", their titles muted, then Details and Stop). Details lists them under it, each a
 * subagent line with its provider, model and effort; a tap opens its thread. Stop interrupts the parent's run,
 * which stops its subagents. Redesign draws none of this: [SubagentWaitingPill] under the composer takes its place.
 */
@Composable
fun SubagentStripView(
    strip: SubagentStrip,
    /** The model's name as the picker shows it, from the provider instance and slug. */
    modelName: (instanceId: String, slug: String) -> String?,
    onOpen: (String) -> Unit,
    onStop: (() -> Unit)?,
    startOpen: Boolean = false,
) {
    val c = Candy.colors
    if (c.redesign) return
    var open by remember { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.CircleDashed, c.mutedForeground, 16.dp)
            val live = strip.rows.filter { !it.finished }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(strip.summary(), CandyType.sm, c.secondaryLabel, maxLines = 1)
                Txt(live.joinToString(", ") { it.title }, CandyType.sm, c.mutedForeground, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            }
            BannerAction(if (open) "Hide" else "Details") { open = !open }
            if (onStop != null) BannerAction("Stop", onStop)
        }
        if (open) for (r in strip.rows) {
            val model = r.model?.let { slug -> modelName(r.providerInstanceId, slug)?.removePrefix("Claude ") ?: Subagents.cardModelName(slug) }
            SubagentLine(
                title = r.title,
                detail = listOfNotNull(Subagents.providerName(r.driver), model, r.effort?.let(Subagents::effortLabel)).joinToString(" · ").ifEmpty { null },
                status = stripRaw(r.status), startedAt = r.startedAt, completedAt = r.completedAt, driver = r.driver,
                open = r.childThreadId?.let { id -> { onOpen(id) } }, needsInput = r.status == SubagentStrip.Status.NEEDS_INPUT, redOnFailure = false,
            )
        }
    }
}

/** Details and Stop: `text-sm` in the foreground, 32dp tall for the thumb. */
@Composable
private fun BannerAction(label: String, onClick: () -> Unit) {
    Txt(
        label, CandyType.sm, Candy.colors.foreground, maxLines = 1,
        modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(Radius.md)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
    )
}

/**
 * Redesign's quiet indicator under the composer for running subagents (the Mac's `DitherWaitingView`): the dot
 * grid and "Waiting on 3 subagents". A tap opens its menu: the full title, each subagent (Show for a lone one),
 * then Stop.
 */
@Composable
fun SubagentWaitingPill(strip: SubagentStrip, onOpen: (String) -> Unit, onStop: (() -> Unit)?) {
    val live = strip.rows.filter { !it.finished }
    WaitingPill(strip.shortTitle()) { open, close ->
        Menu(open, close, side = MenuSide.ABOVE, alignEnd = true, minWidth = 220.dp) {
            MenuLabel(strip.summary())
            for (r in live) r.childThreadId?.let { id ->
                MenuItem(if (live.size == 1) "Show subagent" else r.title, providerIcon(r.driver.ifEmpty { null }).first) { close(); onOpen(id) }
            }
            if (onStop != null) MenuItem("Stop", Icons.Square) { close(); onStop() }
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

