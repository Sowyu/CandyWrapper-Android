package org.anikodev.candywrapper.ui

import androidx.compose.ui.unit.dp
import org.anikodev.candywrapper.core.model.RootTurnStatus
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.SubagentStrip
import org.anikodev.candywrapper.core.model.ThreadLineage
import org.anikodev.candywrapper.core.model.TurnRow
import org.anikodev.candywrapper.core.sync.ThreadSession
import org.anikodev.candywrapper.core.sync.TimelineRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Subagents: inline lines in the parent, the agents pill over its composer, the Agents sheet, and a provider-native child with its bar. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class SubagentShotTest {
    private val now = Fixtures.NOW
    private val names = listOf("Check the tests", "Read the docs", "Review the API", "Lint the module", "Draft the notes")
    private val statuses = listOf("running", "running", "running", "completed", "failed")

    private val records = names.mapIndexed { i, n ->
        SubagentRecord(
            "a$i", childThreadId = "child-$i", runId = "run1", origin = "app_owned", driver = if (i == 2) "codex" else "claudeAgent",
            providerInstanceId = if (i == 2) "codex" else "claude", title = n, model = if (i == 2) "gpt-6-astra" else if (i == 0) "claude-opus-5-5" else "claude-sonnet-5-5",
            status = statuses[i], startedAt = now - (16 - i) * 1_000L, completedAt = if (i >= 3) now - 2_000 else 0,
            effort = if (i == 2) "high" else "medium",
            result = when (i) { 3 -> "Found two retries that drop their place."; 4 -> "The notes template is missing."; else -> null },
            progress = if (i == 0) "Running the core suite" else null,
        )
    }

    private val rows = records.mapIndexed { i, r ->
        TimelineRow(TurnRow(r.id, "subagent", 10L + i, r.status, "run1", r.title, failed = r.status == "failed", childThreadId = r.childThreadId, driver = r.driver, subagentId = r.id), null)
    }

    private val parent = ThreadSession.State(
        items = ThreadSession.groupRows(listOf(ThreadFixtures.items.first() as TimelineRow) + rows),
        title = "Parallel subagent test", phase = ThreadSession.Phase.LIVE, meta = ThreadFixtures.state.meta,
        running = true, stoppableRunId = "run1", subagents = records, latestTurn = setOf("run1"),
    )

    private fun host() = ThreadFixtures.host(open = false).also { it.subagents = records.associateBy { r -> r.id } }

    private fun strip() = SubagentStrip.make(records, emptyMap(), setOf("run1"), null).copy(parentWaiting = true)

    /** A waiting row joins the fixture's three running, one done and one failed, so the sheet shows each status word; running rows can stop. */
    private fun sheetStrip() = strip().let { s ->
        s.copy(rows = s.rows.mapIndexed { i, r -> if (i == 1) r.copy(status = SubagentStrip.Status.WAITING) else r.copy(stoppable = !r.finished) })
    }

    private val modelName = { id: String, slug: String -> ThreadFixtures.server.provider(id)?.model(slug)?.name }

    /** The parent with the agents pill centred over its composer. */
    private fun parentShot(dark: Boolean) = shot("subagent-parent-phone", dark) {
        ThreadView(
            title = parent.title!!, project = Fixtures.projects[1], subtitle = null, subtitleError = false,
            state = parent, host = host(), workingSince = now - 23_000, working = true, onLoadOlder = {},
        ) {
            Box(Modifier.fillMaxWidth().padding(start = 12.dp + Pill.inset, end = 12.dp + Pill.inset, bottom = PillRowGap), contentAlignment = Alignment.CenterEnd) { SubagentsPill(strip()) {} }
            ThreadShotTest.ThreadComposer(running = true, tray = false)
        }
    }

    /** The same parent under Redesign: mono glyphs and status words, the frosted pill over the composer. */
    private fun redesign(name: String, dark: Boolean, content: @Composable () -> Unit) {
        wallClock = { Fixtures.NOW }
        captureRoboImage(
            "src/test/snapshots/redesign/$name.${if (dark) "dark" else "light"}.png",
            RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f)),
        ) {
            CandyTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT, RedesignStyle(on = true)) {
                CompositionLocalProvider(LocalProjectIcons provides Fixtures.icons, content = content)
            }
        }
    }

    @Composable
    private fun RedesignParent() {
        ThreadView(
            title = parent.title!!, project = Fixtures.projects[1], subtitle = null, subtitleError = false,
            state = parent, host = host(), workingSince = now - 23_000, working = true, onLoadOlder = {},
        ) {
            Box(Modifier.fillMaxWidth().padding(start = 12.dp + Pill.inset, end = 12.dp + Pill.inset, bottom = PillRowGap), contentAlignment = Alignment.CenterEnd) { SubagentsPill(strip()) {} }
            Composer(
                text = "", onText = {}, settings = ComposerSettings(ThreadFixtures.model, "full-access", "default"), server = ThreadFixtures.server,
                running = true, canStop = true, files = emptyList(), busy = null, error = null, connected = true,
                onModel = {}, onRuntimeMode = {}, onTogglePlan = null, onAttach = {}, onRemoveFile = {}, onSend = {}, onQueue = null, onSteer = null,
                onStop = {}, onDismissError = {}, onStash = {}, onOpenStash = {},
                footer = { DeviceRow("anika-mbp", true) },
            )
        }
    }

    @Test fun redesignLight() = redesign("subagent-parent-phone", false) { RedesignParent() }
    @Test fun redesignDark() = redesign("subagent-parent-phone", true) { RedesignParent() }

    @Test fun parentLight() = parentShot(false)
    @Test fun parentDark() = parentShot(true)

    /** The Agents sheet over the parent: one row per subagent, a stop button on each that runs. */
    private fun sheet(dark: Boolean, redesign: Boolean) {
        val content = @Composable {
            Box(Modifier.fillMaxSize()) {
                if (redesign) RedesignParent()
                AgentsSheet(sheetStrip(), modelName, onOpen = {}, onStop = {}, onDismiss = {})
            }
        }
        if (redesign) redesign("subagent-sheet-phone", dark, content) else shot("subagent-sheet-phone", dark, content)
    }
    @Test fun sheetLight() = sheet(false, false)
    @Test fun sheetDark() = sheet(true, false)
    @Test fun redesignSheetLight() = sheet(false, true)
    @Test fun redesignSheetDark() = sheet(true, true)

    private fun child(dark: Boolean) = shot("subagent-child-phone", dark) {
        val state = ThreadSession.State(
            items = listOf(ThreadFixtures.items[1], ThreadFixtures.items[2]), title = "Check the tests", phase = ThreadSession.Phase.LIVE,
            meta = ThreadFixtures.state.meta, lineage = ThreadLineage("parent", "subagent", providerNative = true),
            rootTurn = RootTurnStatus("running", now - 12_000),
        )
        ThreadView(
            title = state.title!!, project = Fixtures.projects[1], subtitle = null, subtitleError = false,
            state = state, host = ThreadFixtures.host(), workingSince = 0, working = false, onLoadOlder = {},
            banner = { ParentLink("Parallel subagent test") {} },
        ) {
            ProviderSubagentBar("claudeAgent", "Claude Opus 5.5", "Medium", state.rootTurn) {}
        }
    }
    @Test fun childLight() = child(false)
    @Test fun childDark() = child(true)
}
