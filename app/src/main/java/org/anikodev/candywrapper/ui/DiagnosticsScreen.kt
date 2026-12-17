package org.anikodev.candywrapper.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.anikodev.candywrapper.AppGraph
import org.anikodev.candywrapper.BuildConfig
import org.anikodev.candywrapper.core.sync.ConnectionState
import org.anikodev.candywrapper.core.timing.Timeline
import org.anikodev.candywrapper.update.UpdateSettingsRow

/** One computer's line in the timing report. */
@Immutable
data class DiagnosticsComputer(val id: String, val label: String, val state: ConnectionState)

/**
 * The timing marks since process start, and each environment's state, as text the user can copy
 * into a bug report. Marks also go to logcat with tag CWTiming.
 */
@Composable
fun DiagnosticsScreen(graph: AppGraph, nav: Navigator) {
    val version by Timeline.version.collectAsStateWithLifecycle()
    val marks = remember(version) { Timeline.snapshot().map { it.format() } }
    val sessions by graph.environments.sessions.collectAsStateWithLifecycle()
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    DiagnosticsPanel(
        computers = sessions.map { DiagnosticsComputer(it.id, it.env.value.label, it.state.value) },
        marks = marks,
        onBack = { nav.pop() },
        onCopy = {
            val report = buildString {
                appendLine("CandyWrapper ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
                sessions.forEach { appendLine("${it.env.value.label} [${it.env.value.kind}]: ${it.state.value.label()}, routes: ${it.env.value.directRoutes.joinToString { r -> r.kind }.ifEmpty { "none" }}") }
                appendLine()
                marks.forEach { appendLine(it) }
            }
            clipboard.setText(AnnotatedString(report))
        },
        onClear = { Timeline.clear() },
        update = { UpdateSettingsRow(graph.updater) },
    )
}

/** The timing page from plain state; [update] is the app's update row. */
@Composable
fun DiagnosticsPanel(
    computers: List<DiagnosticsComputer>,
    marks: List<String>,
    onBack: () -> Unit = {},
    onCopy: () -> Unit = {},
    onClear: () -> Unit = {},
    update: @Composable () -> Unit = {},
) {
    val c = Candy.colors
    Column(Modifier.fillMaxSize()) {
        TopBar("Timing", onBack = onBack, subtitle = "ms since process start") {
            IconButton(Icons.Copy, "Copy the report", onClick = onCopy)
            IconButton(Icons.Trash2, "Clear the marks", onClick = onClear)
        }
        if (c.redesign) {
            RedesignDiagnostics(computers, marks, update)
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 12.dp)) {
            item(key = "update") { update() }
            items(computers, key = { "env:" + it.id }) { s ->
                Txt("${s.label}: ${s.state.label()}", CandyType.xs, c.foreground, modifier = Modifier.padding(vertical = 4.dp))
            }
            items(marks.size, key = { "mark:$it:${marks[it]}" }) { i ->
                Txt(marks[i], CandyType.monoSmall.copy(fontSize = 11.sp), c.mutedForeground, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

/**
 * Redesign's timing page, on the Mac's settings pages (Settings > Maintenance > Diagnostics): section
 * titles over cards, the update row, each computer with its state dot and line, then the marks in
 * one inset card (the card recipe's code fill), one list item per mark so a long report scrolls lazily.
 */
@Composable
private fun RedesignDiagnostics(computers: List<DiagnosticsComputer>, marks: List<String>, update: @Composable () -> Unit) {
    val c = Candy.colors
    val mono = CandyType.monoSmall.copy(fontSize = 11.sp, lineHeight = 18.sp)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "app", contentType = "section") {
            Column {
                GroupLabel("App")
                Card { update() }
            }
        }
        if (computers.isNotEmpty()) item(key = "computers", contentType = "section") {
            Column {
                GroupLabel("Computers")
                Card {
                    for ((i, s) in computers.withIndex()) {
                        if (i > 0) Divider(color = c.rim())
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatusDot(s.state.color(), size = 8.dp)
                            Column(Modifier.weight(1f)) {
                                Txt(s.label, CandyType.base, c.foreground, maxLines = 1)
                                Txt(s.state.label(), CandyType.sm, c.mutedForeground, maxLines = 2)
                            }
                        }
                    }
                }
            }
        }
        item(key = "marks-label", contentType = "section") { GroupLabel("Marks") }
        if (marks.isEmpty()) item(key = "marks-empty", contentType = "section") {
            Txt("No marks since the report was cleared.", CandyType.sm, c.mutedForeground, modifier = Modifier.padding(start = 4.dp))
        }
        items(marks.size, key = { "mark:$it:${marks[it]}" }, contentType = { "mark" }) { i ->
            val r = Radius.xl
            val shape = RoundedCornerShape(
                topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp,
                bottomStart = if (i == marks.lastIndex) r else 0.dp, bottomEnd = if (i == marks.lastIndex) r else 0.dp,
            )
            Txt(
                marks[i], mono, c.mutedForeground,
                modifier = Modifier.fillMaxWidth().clip(shape).background(c.insetCard())
                    .padding(start = 12.dp, end = 12.dp, top = if (i == 0) 10.dp else 0.dp, bottom = if (i == marks.lastIndex) 10.dp else 0.dp),
            )
        }
        item(key = "nav", contentType = "spacer") { androidx.compose.foundation.layout.Spacer(Modifier.navigationBarsPadding()) }
    }
}
