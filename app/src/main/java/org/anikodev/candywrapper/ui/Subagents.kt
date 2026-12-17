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
import androidx.compose.foundation.shape.CircleShape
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
 * Subagents inline with the turn's work, drawn as T3 desktop's subagent card: a bordered card per subagent with
 * the status dot, the title, "· Working" and the elapsed time on the first line, and the provider's glyph with
 * "Claude · Opus 5.5 · Medium" on the second. A card opens its child thread. Past three, "Show N more" opens
 * the rest (`TimelineV2EventRow`).
 */
@Composable
fun SubagentGroupView(group: SubagentGroup, host: TimelineHost) {
    val all = host.isOpen(group.key)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in if (all) group.rows else group.shown) SubagentCard(r, host.subagents[r.row.subagentId], host.openThread)
        if (group.hidden > 0) {
            val c = Candy.colors
            Txt(
                if (all) "Show less" else "Show ${group.hidden} more", CandyType.sm, c.mutedForeground,
                modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(Radius.md))
                    .clickable(role = Role.Button) { host.toggle(group.key) }.padding(horizontal = 12.dp, vertical = 6.dp),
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
    val (word, tone) = Subagents.cardStatus(status)
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape).background(c.card).border(1.dp, c.border, shape)
            .let { if (child != null) it.clickable(role = Role.Button, onClickLabel = "Open subagent") { open(child) } else it }
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
    ) {
        SubagentLines(
            title = Subagents.displayTitle(record?.title?.takeIf { row.title == "Subagent" } ?: row.title),
            word = word, wordColor = toneText(tone), dotColor = toneDot(tone),
            status = status, startedAt = record?.startedAt ?: 0, completedAt = record?.completedAt ?: 0,
            driver = row.driver ?: record?.driver,
            detail = Subagents.cardDetail(row.driver ?: record?.driver, record?.model, record?.effort),
            chevron = child != null,
        )
    }
}

/**
 * A subagent's two lines, shared by the timeline's card and the strip's Details list: the dot, title, status word,
 * elapsed time and chevron, then the provider's glyph and the model under the title.
 */
@Composable
private fun SubagentLines(
    title: String, word: String, wordColor: Color, dotColor: Color, status: String, startedAt: Long, completedAt: Long,
    driver: String?, detail: String, chevron: Boolean,
) {
    val c = Candy.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(DOT_CELL, 20.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(title, CandyType.smMedium, c.foreground, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                Txt("·", CandyType.sm, c.mutedForeground)
                Txt(word, CandyType.sm, wordColor, maxLines = 1)
                SubagentElapsed(status, startedAt, completedAt)
            }
            if (chevron) Icon(Icons.ChevronRight, c.mutedForeground, 16.dp, Modifier.padding(start = 6.dp))
        }
        if (detail.isNotEmpty()) Row(Modifier.padding(start = DOT_CELL), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val (glyph, tint) = providerIcon(driver?.ifEmpty { null })
            Icon(glyph, tint, 13.dp)
            Txt(detail, CandyType.sm, c.mutedForeground, maxLines = 1)
        }
    }
}

/** The dot's width plus the gap to the title; the second line starts under the title. */
private val DOT_CELL = 17.dp

@Composable
private fun toneDot(tone: Subagents.Tone): Color = when (tone) {
    Subagents.Tone.ACTIVE -> Candy.colors.info
    Subagents.Tone.DONE -> Candy.colors.success
    Subagents.Tone.FAILED -> Candy.colors.error
    Subagents.Tone.QUIET -> Candy.colors.mutedForeground
}

@Composable
private fun toneText(tone: Subagents.Tone): Color = when (tone) {
    Subagents.Tone.ACTIVE -> Candy.colors.infoForeground
    Subagents.Tone.DONE -> Candy.colors.successForeground
    Subagents.Tone.FAILED -> Candy.colors.errorForeground
    Subagents.Tone.QUIET -> Candy.colors.mutedForeground
}

/** The compact elapsed time: it ticks with the shared ticker only while the subagent runs. */
@Composable
private fun SubagentElapsed(status: String, startedAt: Long, completedAt: Long) {
    val c = Candy.colors
    val style = CandyType.sm.merge(Tabular)
    if (startedAt <= 0) return
    if (Subagents.isWorkActive(status)) TickingText(startedAt, Subagents::compactElapsed, style, c.mutedForeground)
    else Subagents.elapsed(status, startedAt, completedAt, 0)?.let { Txt(it, style, c.mutedForeground) }
}

/**
 * The line over the composer while subagents run, as CandyWrapper's background work banner draws it
 * (ComposerNoticeBannerView, ComposerController `updateBackgroundWorkBanner`): a 24dp row with the dashed
 * circle, "3 subagents running" in medium weight, the titles muted after it, then Details and Stop as
 * ghost buttons. Details lists the subagents under it (the Mac opens a dialog); a tap opens a thread.
 * Stop interrupts the parent's run, which stops its subagents.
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
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(Icons.CircleDashed, c.mutedForeground, 12.dp) }
            val live = strip.rows.filter { !it.finished }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(strip.summary(), CandyType.xsMedium, c.foreground, maxLines = 1)
                Txt(live.joinToString(", ") { it.title }, CandyType.xs, c.mutedForeground, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            }
            live.singleOrNull()?.let { SubagentElapsedXs(it.startedAt) }
            BannerAction(if (open) "Hide" else "Details") { open = !open }
            if (onStop != null) BannerAction("Stop", onStop)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            for (r in strip.rows) {
                val raw = stripRaw(r.status)
                val (word, tone) = if (r.status == SubagentStrip.Status.NEEDS_INPUT) "Needs input" to Subagents.Tone.ACTIVE else Subagents.cardStatus(raw)
                val needsInput = r.status == SubagentStrip.Status.NEEDS_INPUT
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.md))
                        .let { m -> r.childThreadId?.let { id -> m.clickable(role = Role.Button, onClickLabel = "Open subagent") { onOpen(id) } } ?: m }
                        .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val model = r.model?.let { slug -> modelName(r.providerInstanceId, slug)?.removePrefix("Claude ") ?: Subagents.cardModelName(slug) }
                    SubagentLines(
                        title = r.title, word = word,
                        wordColor = if (needsInput) c.statusInput else toneText(tone), dotColor = if (needsInput) c.statusInputDot else toneDot(tone),
                        status = raw, startedAt = r.startedAt, completedAt = r.completedAt, driver = r.driver,
                        detail = listOfNotNull(Subagents.providerName(r.driver), model, r.effort?.let(Subagents::effortLabel)).joinToString(" · "),
                        chevron = r.childThreadId != null,
                    )
                }
            }
        }
    }
}

/** A ghost `xs` action in the banner's 12dp type (ComposerNoticeBannerView's actions), 32dp tall for the thumb. */
@Composable
private fun BannerAction(label: String, onClick: () -> Unit) {
    Txt(
        label, CandyType.xsMedium, Candy.colors.foreground, maxLines = 1,
        modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(Radius.md)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

/** The banner's elapsed time beside a lone subagent, in the banner's 12dp type. Ticks only while it runs. */
@Composable
private fun SubagentElapsedXs(startedAt: Long) {
    if (startedAt <= 0) return
    TickingText(startedAt, Subagents::compactElapsed, CandyType.xs.merge(Tabular), Candy.colors.mutedForeground, modifier = Modifier.padding(horizontal = 4.dp))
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

