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
import androidx.compose.ui.unit.dp
import org.anikodev.candywrapper.core.model.RootTurnStatus
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.SubagentStrip
import org.anikodev.candywrapper.core.model.Subagents
import org.anikodev.candywrapper.core.sync.SubagentGroup
import org.anikodev.candywrapper.core.sync.TimelineRow

private val Tabular = TextStyle(fontFeatureSettings = "tnum")

/**
 * Subagents inline with the turn's work (T3 6316 `TimelineV2EventRow`, the Mac's `SubagentCardRowView`): the
 * provider's glyph, the title, then the elapsed time and a status glyph. A row opens its child thread. Past
 * three, "Show N more" opens the rest.
 */
@Composable
fun SubagentGroupView(group: SubagentGroup, host: TimelineHost) {
    val all = host.isOpen(group.key)
    Column(Modifier.fillMaxWidth()) {
        for (r in if (all) group.rows else group.shown) SubagentCard(r, host.subagents[r.row.subagentId], host.openThread)
        if (group.hidden > 0) {
            val c = Candy.colors
            Txt(
                if (all) "Show less" else "Show ${group.hidden} more", CandyType.sm, c.mutedForeground,
                modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(Radius.md))
                    .clickable(role = Role.Button) { host.toggle(group.key) }.padding(start = 32.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            )
        }
    }
}

@Composable
private fun SubagentCard(item: TimelineRow, record: SubagentRecord?, open: (String) -> Unit) {
    val c = Candy.colors
    val row = item.row
    // The record follows the child's live state; the turn item is the fallback until it arrives.
    val status = record?.status ?: row.status
    val child = row.childThreadId ?: record?.childThreadId
    val (glyph, tint) = providerIcon(row.driver ?: record?.driver)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(Radius.md))
            .let { if (child != null) it.clickable(role = Role.Button, onClickLabel = "Open subagent") { open(child) } else it }
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(glyph, tint, 16.dp) }
        Txt(Subagents.displayTitle(record?.title?.takeIf { row.title == "Subagent" } ?: row.title), CandyType.sm, c.foreground, maxLines = 1, modifier = Modifier.weight(1f))
        SubagentElapsed(status, record?.startedAt ?: 0, record?.completedAt ?: 0)
        StatusGlyph(status)
    }
}

/** The compact elapsed time: it ticks with the shared ticker only while the subagent runs. */
@Composable
private fun SubagentElapsed(status: String, startedAt: Long, completedAt: Long) {
    val c = Candy.colors
    val style = CandyType.xs.merge(Tabular)
    if (startedAt <= 0) return
    if (Subagents.isWorkActive(status)) TickingText(startedAt, Subagents::compactElapsed, style, c.mutedForeground)
    else Subagents.elapsed(status, startedAt, completedAt, 0)?.let { Txt(it, style, c.mutedForeground) }
}

/** A still status glyph: nothing here spins without progress (AGENTS.md). */
@Composable
private fun StatusGlyph(status: String) {
    val c = Candy.colors
    val (icon, tint) = when (status) {
        "pending", "running" -> Icons.LoaderCircle to c.mutedForeground
        "waiting", "idle" -> Icons.CircleDashed to c.mutedForeground
        "completed" -> Icons.CircleCheck to c.successForeground
        "failed", "error" -> Icons.CircleX to c.errorForeground
        else -> Icons.CircleX to c.mutedForeground
    }
    Icon(icon, tint, 14.dp, Modifier.padding(end = 4.dp), description = Subagents.statusLabel(status))
}

/**
 * The line over the composer while subagents run (T3 6316, "Waiting on 3 subagents Check the tests, Read
 * the docs Details Stop"). Details opens the list: each subagent with its model, status and time, and a
 * tap opens its thread. Stop interrupts the parent's run, which stops its subagents.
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
    var open by remember { mutableStateOf(startOpen) }
    ComposerTray(Modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.CircleDashed, c.mutedForeground, 15.dp)
            val live = strip.rows.filter { !it.finished }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(strip.summary(), CandyType.sm, c.foreground, maxLines = 1)
                Txt(live.joinToString(", ") { it.title }, CandyType.sm, c.mutedForeground, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            }
            CButton(if (open) "Hide" else "Details", kind = ButtonKind.GHOST, size = ButtonSize.XS) { open = !open }
            if (onStop != null) CButton("Stop", kind = ButtonKind.GHOST, size = ButtonSize.XS, onClick = onStop)
        }
        if (open) for (r in strip.rows) {
            val (glyph, tint) = providerIcon(r.driver.ifEmpty { null })
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.md))
                    .let { m -> r.childThreadId?.let { id -> m.clickable(role = Role.Button, onClickLabel = "Open subagent") { onOpen(id) } } ?: m }
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(glyph, tint, 15.dp)
                Column(Modifier.weight(1f)) {
                    Txt(r.title, CandyType.sm, c.foreground, maxLines = 1)
                    val model = r.model?.let { modelName(r.providerInstanceId, it) ?: Subagents.modelSlugName(it) }
                    Txt(listOfNotNull(model, stripStatus(r.status)).joinToString(" · "), CandyType.xs, statusTint(r.status), maxLines = 1)
                }
                SubagentElapsed(if (r.finished) "completed" else "running", r.startedAt, r.completedAt)
            }
        }
    }
}

private fun stripStatus(s: SubagentStrip.Status) = when (s) {
    SubagentStrip.Status.RUNNING -> "Running"
    SubagentStrip.Status.WAITING -> "Waiting"
    SubagentStrip.Status.NEEDS_INPUT -> "Needs input"
    SubagentStrip.Status.DONE -> "Done"
    SubagentStrip.Status.FAILED -> "Failed"
}

@Composable
private fun statusTint(s: SubagentStrip.Status): Color = when (s) {
    SubagentStrip.Status.NEEDS_INPUT -> Candy.colors.statusInput
    SubagentStrip.Status.FAILED -> Candy.colors.errorForeground
    else -> Candy.colors.mutedForeground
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
    Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).clip(shape).background(c.card).border(1.dp, c.border, shape).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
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

