package org.anikodev.candywrapper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import org.anikodev.candywrapper.core.model.ApprovalChoice
import org.anikodev.candywrapper.core.model.answer
import org.anikodev.candywrapper.core.sync.PendingRequest
import org.anikodev.candywrapper.core.sync.QueuedMessage
import org.anikodev.candywrapper.core.sync.QueueRules
import org.anikodev.candywrapper.core.media.Media

/** The buttons T3 shows when the request lists none (ComposerPendingApprovalActions.tsx). */
private val DEFAULT_CHOICES = listOf(
    ApprovalChoice("accept", "Approve"),
    ApprovalChoice("acceptForSession", "Approve for session"),
    ApprovalChoice("decline", "Decline"),
)

/** "File change approval", T3's title for each kind of request. */
private fun approvalTitle(kind: String?) = when (kind) {
    "command" -> "Command approval"
    "file-change" -> "File change approval"
    "file-read" -> "File read approval"
    "permission" -> "Permission approval"
    "mcp-elicitation" -> "Tool input"
    else -> "Approval needed"
}

/** The placeholder T3 puts in the composer while a request waits. */
const val APPROVAL_LOCK = "Resolve this approval request to continue"

/**
 * The tray T3 attaches to the top of the composer (ComposerBannerStack): inset from the
 * composer's sides, rounded on top, open at the bottom where the composer's edge closes it.
 */
@Composable
fun ComposerTray(modifier: Modifier = Modifier, border: Color = Candy.colors.border, fill: Color = Candy.colors.card, content: @Composable ColumnScope.() -> Unit) {
    val c = Candy.colors
    if (c.redesign) {
        // Redesign attaches nothing to the composer: the tray floats as its own card, 8dp above it.
        val card = RoundedCornerShape(Radius.xl)
        val tinted = border != c.border
        Column(
            modifier.fillMaxWidth().padding(start = 12.dp + Pill.inset, end = 12.dp + Pill.inset, bottom = Pill.gap)
                .floating(card).clip(card).background(if (fill != c.card) fill else Color.Transparent)
                .let { if (tinted) it.border(1.dp, border, card) else it }
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
            content = content,
        )
        return
    }
    val shape = RoundedCornerShape(topStart = Radius.xl + 2.dp, topEnd = Radius.xl + 2.dp)
    val background = Candy.colors.card
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp).clip(shape).background(Candy.colors.card).background(fill)
            .border(1.dp, border, shape)
            // Top and sides only: the composer's top edge closes the tray, so its own bottom line is painted over.
            .drawWithContent {
                drawContent()
                val w = 1.dp.toPx()
                drawRect(background, Offset(w, size.height - w), Size(size.width - 2 * w, w))
                drawRect(fill, Offset(w, size.height - w), Size(size.width - 2 * w, w))
            }
            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
        content = content,
    )
}

/**
 * An approval (05-approval-request): the warning tray with a shield, "File change approval" in the
 * warning colour, the subject in mono, Decline and Approve, and the remaining choices under ⋯.
 */
@Composable
fun ApprovalPanel(request: PendingRequest, busy: Boolean, onDecide: (String) -> Unit) {
    val c = Candy.colors
    val row = request.row
    val kind = row.detail?.substringBefore(':')?.trim()
    val subject = (row.text ?: row.detail?.substringAfter(':', "")?.trim())?.takeIf { it.isNotBlank() }
    val choices = row.approvalOptions?.takeIf { it.isNotEmpty() } ?: DEFAULT_CHOICES
    val decline = choices.firstOrNull { it.decision == "decline" } ?: choices.firstOrNull { it.decision == "cancel" }
    val approve = choices.firstOrNull { it != decline }
    val more = choices.filter { it != decline && it != approve }
    var menu by remember { mutableStateOf(false) }
    ComposerTray(border = c.warning.copy(alpha = 0.4f), fill = c.warningSurface) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.ShieldCheck, c.warning, 18.dp, Modifier.padding(top = 1.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Txt(approvalTitle(kind), CandyType.smMedium, c.warningForeground)
                if (subject != null) {
                    Txt(subject, CandyType.mono, c.foreground, modifier = Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState()))
                }
                for (choice in choices) if (choice.warning != null) Txt(choice.warning!!, CandyType.xs, c.warningForeground)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            if (decline != null) CButton(decline.label, kind = ButtonKind.SECONDARY, size = ButtonSize.SM, enabled = !busy) { onDecide(decline.decision) }
            if (approve != null) CButton(approve.label, kind = ButtonKind.PRIMARY, size = ButtonSize.SM, enabled = !busy) { onDecide(approve.decision) }
            if (more.isNotEmpty()) {
                Box {
                    IconButton(Icons.Ellipsis, "More choices", box = 32.dp, enabled = !busy) { menu = true }
                    Menu(menu, { menu = false }, side = MenuSide.ABOVE, alignEnd = true) {
                        for (choice in more) MenuItem(choice.label) { menu = false; onDecide(choice.decision) }
                    }
                }
            }
        }
    }
}

/**
 * The agent's questions (06-user-input-request), one at a time: the header, "1/2", the question,
 * numbered options, and a typed answer that replaces them (threadActivity.ts:396-423).
 */
@Composable
fun QuestionPanel(request: PendingRequest, busy: Boolean, onAnswer: (Map<String, Any>) -> Unit, onDismiss: () -> Unit) {
    val c = Candy.colors
    val questions = request.row.questions.orEmpty()
    val picks = remember(request.requestId) { mutableStateMapOf<String, List<String>>() }
    val typed = remember(request.requestId) { mutableStateMapOf<String, String>().apply { questions.forEach { q -> q.initialAnswer?.let { put(q.id, it) } } } }
    var page by remember(request.requestId) { mutableIntStateOf(0) }
    val answers = questions.associate { it.id to it.answer(picks[it.id].orEmpty(), typed[it.id]) }
    val complete = questions.isNotEmpty() && answers.values.all { it != null }
    val q = questions.getOrNull(page.coerceIn(0, (questions.size - 1).coerceAtLeast(0)))
    ComposerTray {
        if (q == null) {
            Txt("The agent asked a question this app cannot show.", CandyType.sm, c.mutedForeground)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                CButton("Dismiss", kind = ButtonKind.GHOST, size = ButtonSize.SM, enabled = !busy, onClick = onDismiss)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(q.header.ifBlank { "Question" }, CandyType.xsMedium, c.mutedForeground, maxLines = 1, modifier = Modifier.weight(1f))
                if (questions.size > 1) Txt("${page + 1}/${questions.size}", CandyType.xs.merge(TextStyle(fontFeatureSettings = "tnum")), c.mutedForeground, modifier = Modifier.padding(end = 6.dp))
            }
            Txt(q.question, CandyType.base, c.foreground, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp, end = 6.dp))
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                for ((i, o) in q.options.withIndex()) {
                    val chosen = picks[q.id].orEmpty().contains(o.answerValue) && typed[q.id].isNullOrBlank()
                    OptionRow(i + 1, o.label, o.description, chosen, q.multiSelect) {
                        typed.remove(q.id)
                        val current = picks[q.id].orEmpty()
                        picks[q.id] = when {
                            !q.multiSelect -> listOf(o.answerValue)
                            o.answerValue in current -> current - o.answerValue
                            else -> current + o.answerValue
                        }
                    }
                }
                if (q.allowCustomAnswer) {
                    TextInput(
                        typed[q.id].orEmpty(), { typed[q.id] = it },
                        if (q.options.isEmpty()) "Type your answer" else "Type your own answer, or leave this blank to use the selected option",
                        Modifier.padding(top = 6.dp, end = 6.dp), singleLine = false, style = CandyType.sm,
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                CButton("Dismiss", kind = ButtonKind.GHOST, size = ButtonSize.SM, enabled = !busy, onClick = onDismiss)
                if (page > 0) CButton("Back", size = ButtonSize.SM, enabled = !busy) { page-- }
                val last = page >= questions.size - 1
                val answered = answers[q.id] != null
                CButton(if (last) "Submit" else "Next", kind = ButtonKind.PRIMARY, size = ButtonSize.SM, enabled = !busy && if (last) complete else answered) {
                    if (last) {
                        @Suppress("UNCHECKED_CAST")
                        onAnswer(answers.filterValues { it != null } as Map<String, Any>)
                    } else {
                        page++
                    }
                }
            }
        }
    }
}

/** An option row: label in `font-medium`, its description muted, the number key T3 binds to it on the right. */
@Composable
private fun OptionRow(number: Int, label: String, description: String, chosen: Boolean, multi: Boolean, onClick: () -> Unit) {
    val c = Candy.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.lg))
            .background(if (chosen) c.accent else Color.Transparent)
            .clickable(role = if (multi) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .semantics { selected = chosen }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(label, CandyType.smMedium, c.foreground)
            if (description.isNotBlank()) Txt(description, CandyType.xs, c.mutedForeground)
        }
        if (chosen) Icon(Icons.Check, c.foreground, 16.dp) else Txt("$number", CandyType.xs, c.mutedForeground)
    }
}

/**
 * The "Queued" strip docked above the composer (CandyWrapper QueuedRunsView, T3 QueuedRunsControl.tsx
 * in the neutral ComposerBanner): each queued message as an unsent turn in a dashed bubble, then its
 * actions: Move up and down, Send now, Edit and Remove, or "Editing in the composer" and Cancel while
 * the composer edits it. Past three, two show until "Show all". [busy] disables every row action
 * while a command is in flight. A held queue adds Resume.
 */
@Composable
fun QueuedList(
    queued: List<QueuedMessage>,
    canSteer: Boolean,
    onSteer: (String) -> Unit,
    onCancel: (String) -> Unit,
    onResume: (() -> Unit)? = null,
    onEdit: ((QueuedMessage) -> Unit)? = null,
    onCancelEdit: () -> Unit = {},
    onReorder: ((runId: String, beforeRunId: String?) -> Unit)? = null,
    editingRunId: String? = null,
    busy: Boolean = false,
    initialShowAll: Boolean = false,
) {
    val c = Candy.colors
    var showAll by remember { mutableStateOf(initialShowAll) }
    val runIds = queued.map { it.runId }
    val visible = QueueRules.visibleCount(queued.size, showAll)
    ComposerTray(Modifier.semantics { contentDescription = "${queued.size} queued message${if (queued.size == 1) "" else "s"}" }) {
        // Stop holds the queue; Resume releases it (`queue.resume`, QueuedRunsControl.tsx).
        if (onResume != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Txt("Queue paused", CandyType.xsMedium, c.mutedForeground, modifier = Modifier.weight(1f))
                CButton("Resume", kind = ButtonKind.GHOST, size = ButtonSize.XS, icon = Icons.Play, enabled = !busy, onClick = onResume)
            }
        }
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((i, q) in queued.withIndex()) {
                if (i >= visible) break
                val editing = q.runId == editingRunId
                QueuedRow(
                    q, i, editing, busy, canSteer,
                    moves = if (editing || onReorder == null) null else QueueRules.moves(runIds, i),
                    onSteer = { onSteer(q.runId) },
                    onEdit = onEdit?.let { { it(q) } },
                    onRemove = { onCancel(q.runId) },
                    onCancelEdit = onCancelEdit,
                    onMove = { before ->
                        // Moving the last collapsed row down shows the whole queue, so the row stays in view (QueuedRunsControl.tsx:290-291).
                        if (!showAll && queued.size > 3 && i == visible - 1 && before != QueueRules.moves(runIds, i)?.up) showAll = true
                        onReorder?.invoke(q.runId, before.runId)
                    },
                )
            }
        }
        if (queued.size > 3) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { showAll = !showAll }.padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { Txt(if (showAll) "Show fewer" else "Show all ${queued.size} queued", CandyType.xsMedium, c.mutedForeground) }
            }
        }
    }
}

/** One queued message: the dashed bubble on the right, its actions under it (QueuedRunsControl.tsx:238-555). */
@Composable
private fun QueuedRow(
    q: QueuedMessage, index: Int, editing: Boolean, busy: Boolean, canSteer: Boolean, moves: QueueRules.Moves?,
    onSteer: () -> Unit, onEdit: (() -> Unit)?, onRemove: () -> Unit, onCancelEdit: () -> Unit, onMove: (QueueRules.Before) -> Unit,
) {
    val c = Candy.colors
    val images = LocalImages.current
    val text = q.text.trim().ifEmpty { if (q.images.isNotEmpty()) "" else "Queued message" }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = false) { contentDescription = "Queued message ${index + 1}, not sent: $text" }, horizontalAlignment = Alignment.End) {
        // T3's dashed bubble: 1px 3/3 dashes in muted/40 (primary/60 while edited), radius 16.
        // Redesign: the panel's ground behind 4/3 dashes in foreground/42, the accent only on the edited one, Capy's 8 corner.
        val radius = if (c.redesign) 8.dp else 16.dp
        val stroke = when {
            editing && c.redesign -> c.primary
            editing -> c.primary.copy(alpha = 0.6f)
            c.redesign -> c.foreground.copy(alpha = 0.42f)
            else -> c.mutedForeground.copy(alpha = 0.4f)
        }
        val dash = if (c.redesign) floatArrayOf(4f, 3f) else floatArrayOf(3f, 3f)
        val fill = if (c.redesign) c.background else Color.Transparent
        Column(
            Modifier.fillMaxWidth(0.8f).wrapContentWidth(Alignment.End)
                .drawBehind {
                    val w = 1.dp.toPx()
                    val r = radius.toPx() - w / 2
                    if (fill != Color.Transparent) drawRoundRect(fill, cornerRadius = CornerRadius(r))
                    drawRoundRect(
                        stroke, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(r),
                        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash[0].dp.toPx(), dash[1].dp.toPx()))),
                    )
                }
                .padding(horizontal = 13.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (q.images.isNotEmpty()) {
                val refs = remember(q.images) { q.images.map(Media::attachment) }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val px = with(LocalDensity.current) { 32.dp.roundToPx() }
                    val tile = RoundedCornerShape(6.dp)
                    for ((n, ref) in refs.withIndex()) {
                        RemoteImage(
                            ref, px,
                            Modifier.size(32.dp).clip(tile)
                                // Redesign: RedesignTokens.Surface.insetFill and rim; T3: muted/60 and border/70.
                                .background(if (c.redesign) lerp(c.background, if (c.dark) Color.White else Color.Black, 0.05f) else c.muted.copy(alpha = 0.6f))
                                .border(1.dp, if (!c.redesign) c.border.copy(alpha = 0.7f) else if (c.dark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.12f), tile)
                                .semantics { contentDescription = ref.name.ifBlank { "Image" } },
                            crop = true, onClick = { images?.open(refs, n) },
                        )
                    }
                }
            }
            if (text.isNotEmpty()) Txt(text, CandyType.sm, if (editing) c.foreground else c.mutedForeground, maxLines = 6)
        }
        // The actions, right-aligned 4dp under the bubble. Redesign hangs them on a solid bar of the panel's ground.
        Row(
            Modifier.padding(top = 4.dp)
                .let {
                    if (!c.redesign) it.padding(end = 4.dp)
                    // The bar is the Mac's 28dp controls plus a 2dp inset; the 44dp touch targets reach past it.
                    else it.drawBehind {
                        val h = 32.dp.toPx()
                        drawRoundRect(c.background, Offset(0f, (size.height - h) / 2), Size(size.width, h), CornerRadius(6.dp.toPx()))
                    }.padding(horizontal = 2.dp)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (moves != null) {
                QueueIcon(Icons.ChevronUp, "Move up", enabled = !busy && moves.up != null) { moves.up?.let(onMove) }
                QueueIcon(Icons.ChevronDown, "Move down", enabled = !busy && moves.down != null) { moves.down?.let(onMove) }
            }
            if (editing) {
                Txt("Editing in the composer", CandyType.xs, if (c.redesign) c.mutedForeground else c.foreground, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
                QueueText("Cancel", null, enabled = true, muted = c.redesign, onClick = onCancelEdit)
            } else {
                if (canSteer) QueueText("Send now", Icons.ArrowUp, enabled = !busy, onClick = onSteer)
                if (onEdit != null) QueueIcon(Icons.Pencil, "Edit queued message", enabled = !busy, onClick = onEdit)
                QueueIcon(Icons.X, "Remove from queue", enabled = !busy, onClick = onRemove)
            }
        }
    }
}

/** T3's `ghost-muted` icon-xs button: a 24dp square at the Mac's size, inside a 44dp touch target. */
@Composable
private fun QueueIcon(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Candy.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        Modifier.size(width = 32.dp, height = 44.dp).clickable(source, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(28.dp).pressScale(source).clip(RoundedCornerShape(Radius.md)).background(if (pressed) c.accent else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, if (enabled) c.mutedForeground else c.mutedForeground.copy(alpha = 0.64f), 14.dp) }
    }
}

/** T3's `ghost-muted` xs button with a label: "Send now", or Cancel (plain ghost) while editing. */
@Composable
private fun QueueText(label: String, icon: ImageVector?, enabled: Boolean, muted: Boolean = true, onClick: () -> Unit) {
    val c = Candy.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val tint = (if (muted) c.mutedForeground else c.foreground).let { if (enabled) it else it.copy(alpha = 0.64f) }
    Box(Modifier.heightIn(min = 44.dp).clickable(source, null, enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Row(
            Modifier.height(28.dp).pressScale(source).clip(RoundedCornerShape(Radius.md)).background(if (pressed) c.accent else Color.Transparent)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) Icon(icon, tint, 14.dp)
            Txt(label, CandyType.xsMedium, tint, maxLines = 1)
        }
    }
}
