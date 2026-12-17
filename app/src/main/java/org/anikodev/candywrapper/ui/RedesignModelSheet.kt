package org.anikodev.candywrapper.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import org.anikodev.candywrapper.core.model.ModelSelection
import org.anikodev.candywrapper.core.model.OptionDescriptor
import org.anikodev.candywrapper.core.model.OptionValue
import org.anikodev.candywrapper.core.model.ProviderInfo
import org.anikodev.candywrapper.core.model.ServerInfo
import org.anikodev.candywrapper.core.model.Ultrathink

/**
 * Redesign's model picker as a phone sheet, after the Mac's docked detail layout (ModelPickerView
 * `detailed`, DockedModelPickerView, 13-model-picker): on the darker ground, the provider rail at the
 * left and the list card beside it, the provider card and its models in the card, then the model's
 * traits under both, effort as the Mac's row of levels. The Mac's search, favourites, detail pane and
 * Older models fold are left out; docs/design.md says why.
 *
 * It rises from the bottom over 200 ms. A model or an effort level picks and closes; a switch trait
 * toggles in place. A tap on the scrim or Back closes it. Claude's Ultrathink is a switch that edits
 * [prompt] through [onPrompt], not a level.
 */
@Composable
fun RedesignModelSheet(
    server: ServerInfo, settings: ComposerSettings, onModel: (ModelSelection) -> Unit, onDismiss: () -> Unit,
    prompt: String = "", onPrompt: (String) -> Unit = {},
) {
    val c = Candy.colors
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    // The exit runs first; the caller drops the sheet once it has finished.
    LaunchedEffect(shown.isIdle, shown.currentState) { if (shown.isIdle && !shown.currentState && !shown.targetState) onDismiss() }
    val close = { shown.targetState = false }
    var rail by remember { mutableStateOf(settings.model?.instanceId ?: server.providers.firstOrNull()?.instanceId) }

    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The scrim below is ours, so the window's own dim stays off.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val tallest = maxHeight * 0.82f
            AnimatedVisibility(shown, Modifier.matchParentSize(), enter = fadeIn(Motion.sheet()), exit = fadeOut(Motion.sheet())) {
                Box(
                    Modifier.fillMaxSize().background(c.scrim)
                        .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = close),
                )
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
                        // Taps inside the sheet stay in it.
                        .clickable(remember { MutableInteractionSource() }, null) {}
                        .padding(6.dp)
                        .semantics { contentDescription = "Model picker" },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (server.providers.isEmpty()) {
                        ListCard(Modifier.fillMaxWidth()) {
                            Txt("The computer has not listed its models yet.", CandyType.sm, c.mutedForeground, modifier = Modifier.padding(14.dp))
                        }
                        return@Column
                    }
                    val p = server.providers.firstOrNull { it.instanceId == rail } ?: server.providers.first()
                    Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (server.providers.size > 1) ProviderRail(server.providers, p.instanceId) { rail = it }
                        ListCard(Modifier.weight(1f)) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                ProviderCard(p)
                                Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().height(1.dp).background(c.border))
                                Txt("Models", CandyType.xsMedium, c.mutedForeground, maxLines = 1, modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 4.dp))
                                for (m in p.models) {
                                    val selected = settings.model?.instanceId == p.instanceId && settings.model.model == m.slug
                                    ModelRow(p, m.name, selected) {
                                        onModel(settings.model?.switchedTo(p.instanceId, m) ?: ModelSelection(p.instanceId, m.slug))
                                        close()
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                        }
                    }
                    TraitRows(server, settings, onModel, prompt, onPrompt, close)
                }
            }
        }
    }
}

/** The list card and the traits' cards on the sheet's ground: Redesign's card fill and rim. */
@Composable
private fun ListCard(modifier: Modifier, content: @Composable () -> Unit) {
    val c = Candy.colors
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.clip(shape).background(c.card).border(1.dp, c.rim(), shape)) { content() }
}

/** The Mac's rail: each provider's mark in a 32dp square, the one shown on the hover fill, in a 44dp target. */
@Composable
private fun ProviderRail(providers: List<ProviderInfo>, shown: String, onPick: (String) -> Unit) {
    val c = Candy.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (q in providers) {
            val on = q.instanceId == shown
            val (glyph, tint) = providerMark(q.driver)
            Box(
                Modifier.size(44.dp).clickable(role = Role.Tab, onClickLabel = "Show ${q.name}") { onPick(q.instanceId) }
                    .semantics { contentDescription = q.name; selected = on },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(Radius.md)).background(if (on) c.accent else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { Icon(glyph, if (on) tint else c.mutedForeground, 18.dp) }
            }
        }
    }
}

/** One model: the provider's glyph, the name and the check at the right (13-model-picker). */
@Composable
private fun ModelRow(p: ProviderInfo, name: String, selected: Boolean, onClick: () -> Unit) {
    val c = Candy.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val (glyph, brand) = providerIcon(p.driver)
    Row(
        Modifier.padding(horizontal = 6.dp).fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.md))
            .background(if (pressed) c.accent else Color.Transparent)
            .clickable(source, null, enabled = p.ready, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(glyph, if (brand == Color.Unspecified) c.foreground else brand, 16.dp)
        Column(Modifier.weight(1f)) {
            Txt(name, CandyType.base, if (p.ready) c.foreground else c.mutedForeground, maxLines = 1)
            if (!p.ready) Txt("Not ready on the computer", CandyType.xs, c.mutedForeground, maxLines = 1)
        }
        if (selected) Icon(Icons.Check, c.foreground, 16.dp)
    }
}

/**
 * The selected model's traits under the list: each select as the Mac's row of levels (effort's
 * Low Medium High), a switch trait as a row with its switch. Nothing shows for a model without options.
 * Ultrathink heads the switches when the effort offers it; while on, no level is lit.
 */
@Composable
private fun TraitRows(
    server: ServerInfo, settings: ComposerSettings, onModel: (ModelSelection) -> Unit,
    prompt: String, onPrompt: (String) -> Unit, close: () -> Unit,
) {
    val model = settings.model ?: return
    val options = server.provider(model.instanceId)?.model(model.model)?.options.orEmpty()
    val selects = options.filter { it.type != "boolean" }
    val primary = options.firstOrNull { it.type == "select" }
    val ultrathink = Ultrathink.active(options, prompt)
    val locked = ultrathink && Ultrathink.inBody(prompt)
    if (locked) UltrathinkLockedNote(Modifier.padding(horizontal = 10.dp))
    for (d in selects) {
        val effort = d === primary
        Levels(d, model, labelled = selects.size > 1, lit = !(effort && ultrathink), enabled = !(effort && locked)) {
            // client-runtime `getTraitSelectChange`: a level replaces the prompt's Ultrathink prefix.
            if (effort && ultrathink) onPrompt(Ultrathink.stripPrefix(prompt))
            onModel(model.withOption(OptionValue(d.id, text = it)))
            close()
        }
    }
    val flags = options.filter { it.type == "boolean" }
    val offered = Ultrathink.offered(options)
    if (flags.isNotEmpty() || offered) ListCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(4.dp)) {
            if (offered) SwitchTrait("Ultrathink", ultrathink, enabled = !locked && (ultrathink || Ultrathink.canTurnOn(prompt))) {
                onPrompt(Ultrathink.toggle(prompt, !ultrathink))
            }
            for (d in flags) {
                val on = model.option(d.id)?.flag == true
                SwitchTrait(d.label, on) { onModel(model.withOption(OptionValue(d.id, flag = !on))) }
            }
        }
    }
}

@Composable
private fun SwitchTrait(label: String, on: Boolean, enabled: Boolean = true, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.md))
            .clickable(enabled = enabled, role = Role.Switch, onClickLabel = label, onClick = onToggle)
            .graphicsLayer { alpha = if (enabled) 1f else 0.64f }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(label, CandyType.sm, Candy.colors.foreground, maxLines = 1, modifier = Modifier.weight(1f))
        Switch(on)
    }
}

/**
 * A select trait's choices side by side, the current one on the hover fill (the bottom row of 13-model-picker).
 * Prompt-injected values are left out; [lit] false lights none, [enabled] false locks the row.
 */
@Composable
private fun Levels(d: OptionDescriptor, model: ModelSelection, labelled: Boolean, lit: Boolean = true, enabled: Boolean = true, onPick: (String) -> Unit) {
    val c = Candy.colors
    val current = d.current(model)?.id?.takeIf { lit }
    ListCard(Modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.64f }) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (labelled) Txt(d.label, CandyType.xsMedium, c.mutedForeground, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
            for (choice in d.selectableChoices) {
                val on = choice.id == current
                Box(
                    Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(Radius.md)).background(if (on) c.accent else Color.Transparent)
                        .clickable(enabled = enabled, role = Role.RadioButton, onClickLabel = "${d.label} ${choice.label}") { onPick(choice.id) }
                        .semantics { selected = on }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Txt(choice.label, CandyType.sm, if (on) c.foreground else c.mutedForeground, maxLines = 1) }
            }
        }
    }
}
