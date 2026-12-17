package org.anikodev.candywrapper.ui

import org.anikodev.candywrapper.core.model.RootTurnStatus
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.SubagentStrip
import org.anikodev.candywrapper.core.model.ThreadLineage
import org.anikodev.candywrapper.core.model.TurnRow
import org.anikodev.candywrapper.core.sync.ThreadSession
import org.anikodev.candywrapper.core.sync.TimelineRow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Subagents: inline cards in the parent, the strip over its composer (shut and open), and a provider-native child with its bar. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class SubagentShotTest {
    private val now = Fixtures.NOW
    private val names = listOf("Check the tests", "Read the docs", "Review the API", "Lint the module", "Draft the notes")
    private val statuses = listOf("running", "running", "running", "completed", "failed")

    private val records = names.mapIndexed { i, n ->
        SubagentRecord(
            "a$i", childThreadId = "child-$i", runId = "run1", origin = "app_owned", driver = if (i == 2) "codex" else "claudeAgent",
            providerInstanceId = if (i == 2) "codex" else "claude", title = n, model = if (i == 2) "gpt-6-astra" else "claude-sonnet-5-5",
            status = statuses[i], startedAt = now - (16 - i) * 1_000L, completedAt = if (i >= 3) now - 2_000 else 0,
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

    private fun strip() = SubagentStrip.make(records, emptyMap(), setOf("run1"), null)

    private fun parentShot(dark: Boolean, open: Boolean) = shot(if (open) "subagent-strip-open-phone" else "subagent-parent-phone", dark) {
        ThreadView(
            title = parent.title!!, project = Fixtures.projects[1], subtitle = null, subtitleError = false,
            state = parent, host = host(), workingSince = now - 23_000, working = true, onLoadOlder = {},
        ) {
            SubagentStripView(strip(), { id, slug -> ThreadFixtures.server.provider(id)?.model(slug)?.name }, onOpen = {}, onStop = {}, startOpen = open)
            ThreadShotTest.ThreadComposer(running = true, tray = true)
        }
    }
    @Test fun parentLight() = parentShot(false, false)
    @Test fun parentDark() = parentShot(true, false)
    @Test fun stripOpenLight() = parentShot(false, true)
    @Test fun stripOpenDark() = parentShot(true, true)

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
