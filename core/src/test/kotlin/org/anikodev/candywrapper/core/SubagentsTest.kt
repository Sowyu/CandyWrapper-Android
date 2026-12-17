package org.anikodev.candywrapper.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.WireJson
import org.anikodev.candywrapper.core.model.RootTurnStatus
import org.anikodev.candywrapper.core.model.StatusPill
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.SubagentStrip
import org.anikodev.candywrapper.core.model.Subagents
import org.anikodev.candywrapper.core.model.ThreadListModel
import org.anikodev.candywrapper.core.model.ThreadSummary
import org.anikodev.candywrapper.core.model.TurnRow
import org.anikodev.candywrapper.core.sync.Commands
import org.anikodev.candywrapper.core.sync.SubagentGroup
import org.anikodev.candywrapper.core.sync.ThreadProjection
import org.anikodev.candywrapper.core.sync.ThreadSession
import org.anikodev.candywrapper.core.sync.TimelineRow

/** Subagents: the records, the strip over the composer, the timeline's groups, the shell's children and fork. */
class SubagentsTest {
    private fun json(s: String) = WireJson.parseToJsonElement(s) as JsonObject

    private fun record(id: String, child: String?, status: String, run: String = "run-2", title: String? = "Task $id", started: Boolean = true) = json(
        """{"id":"$id","threadId":"parent","runId":"$run","origin":"app_owned","driver":"claudeAgent","providerInstanceId":"claude",
           "childThreadId":${child?.let { "\"$it\"" } ?: "null"},"prompt":"Sleep then reply ok","title":${title?.let { "\"$it\"" } ?: "null"},
           "model":"claude-haiku-5-5","status":"$status","result":null,
           "startedAt":${if (started) "\"2026-10-23T10:00:00.000Z\"" else "null"},"completedAt":null,"updatedAt":"2026-10-23T10:00:00.000Z"}""",
    )

    private fun shell(id: String, parent: String? = null, status: String = "running", pending: String? = null, extra: String = "") = ThreadSummary.fromShell(json(
        """{"id":"$id","projectId":"p","title":"Child $id","status":"$status","latestRunId":"r","activityRunStartedAt":"2026-10-23T10:00:05.000Z",
           "createdAt":"2026-10-23T09:00:00.000Z","updatedAt":"2026-10-23T10:00:00.000Z",
           "lineage":{"parentThreadId":${parent?.let { "\"$it\"" } ?: "null"},"relationshipToParent":${if (parent != null) "\"subagent\"" else "null"},"rootThreadId":"root"}
           ${pending?.let { ""","pendingRuntimeRequest":{"id":"q","kind":"$it","createdAt":"2026-10-23T10:00:00.000Z"}""" } ?: ""}$extra}""",
    ), envId = "mac")!!

    @Test fun forkMatchesTheContract() {
        val c = Commands.fork("source", "target", "  Plan fork ")
        assertEquals(
            json("""{"type":"thread.fork","createdBy":"user","creationSource":"mobile","sourceThreadId":"source","targetThreadId":"target",
                     "sourcePoint":{"type":"latest_stable"},"title":"Plan fork"}"""),
            JsonObject(c.filterKeys { it != "commandId" }),
        )
        assertFalse("threadId" in c)
        assertFalse("title" in Commands.fork("s", "t", " "))
    }

    @Test fun cardReadsProviderModelAndEffort() {
        val withEffort = record("a", "c1", "running").toString().dropLast(1) +
            ""","modelSelection":{"instanceId":"claude","model":"claude-opus-5-5","options":[{"id":"effort","value":"medium"}]}}"""
        val r = SubagentRecord.from(json(withEffort))!!
        assertEquals("medium", r.effort)
        assertEquals("Claude · Opus 5.5 · Medium", Subagents.modelLine(r.driver, r.model, r.effort))
        // The legacy object form, and Codex's option id.
        val codex = SubagentRecord.from(json(record("b", "c2", "running").toString().dropLast(1) +
            ""","modelSelection":{"instanceId":"codex","model":"gpt-6-astra","options":{"reasoningEffort":"xhigh"}}}"""))!!
        assertEquals("Codex · GPT-6 Astra · Extra high", Subagents.modelLine("codex", codex.model, codex.effort))
        assertNull(SubagentRecord.from(record("c", "c3", "running"))!!.effort)
        assertEquals("Claude · Haiku 5.5", Subagents.modelLine("claudeAgent", "claude-haiku-5-5", null))
        assertEquals("Working", Subagents.redesignStatus("waiting"))
        assertEquals("Failed", Subagents.redesignStatus("failed"))
        assertEquals("Needs input", Subagents.redesignStatus("running", needsInput = true))
        assertNull(Subagents.redesignStatus("completed"))
    }

    @Test fun rowDetailAndElapsedFollowTheMac() {
        val done = SubagentRecord.from(json(record("a", "c1", "completed").toString().replace("\"result\":null",
            "\"result\":\"- Found `two` [retries](https://x.test/a_(b)) that\\n  drop\",\"progress\":\"Reading\"")))!!
        assertEquals("Found two retries that drop", done.detail)
        assertEquals("Reading", done.copy(status = "running").detail)
        assertNull(Subagents.plainDetail("Child task ended with status failed"))
        assertEquals("45s", Subagents.longElapsed(45_900))
        assertEquals("1m 05s", Subagents.longElapsed(65_000))
        assertEquals("2h 03m", Subagents.longElapsed((2 * 3600 + 3 * 60 + 9) * 1000L))
        val strip = SubagentStrip.make(listOf(SubagentRecord.from(record("a", "c1", "running"))!!), emptyMap(), emptySet(), null)
        assertEquals("Running a subagent", strip.shortTitle())
        assertEquals("Waiting on 3 subagents", SubagentStrip(strip.rows + strip.rows + strip.rows, 3, parentWaiting = true).shortTitle())
    }

    @Test fun recordFallsBackToThePromptAndReadsAParkedChildAsWaiting() {
        val untitled = SubagentRecord.from(record("a", "c1", "running", title = null))!!
        assertEquals("Sleep then reply ok", untitled.title)
        val parked = SubagentRecord.from(json(record("a", "c1", "idle").toString().dropLast(1) + ""","parked":true,"executedModel":"claude-sonnet-5-5"}"""))!!
        assertEquals("waiting", parked.status)
        assertEquals("claude-sonnet-5-5", parked.model)
    }

    @Test fun stripListsLiveRowsNewestFirstThenThisTurnsFinishedOnes() {
        val records = listOf(record("a", "c1", "completed"), record("b", "c2", "running"), record("c", null, "pending"),
            record("d", "c4", "failed"), record("e", "c5", "completed", run = "run-1")).map { SubagentRecord.from(it)!! }
        val children = listOf(shell("c1", "parent", "completed"), shell("c2", "parent"), shell("c4", "parent", "failed")).associateBy { it.id }
        val strip = SubagentStrip.make(records, children, setOf("run-2"), null)
        assertEquals(listOf("Subagent 3", "Subagent 2", "Subagent 4", "Subagent 1"), strip.rows.map { it.label })
        assertEquals(listOf(SubagentStrip.Status.RUNNING, SubagentStrip.Status.RUNNING, SubagentStrip.Status.FAILED, SubagentStrip.Status.DONE), strip.rows.map { it.status })
        // The child's shell title wins over the record's.
        assertEquals(listOf("Task c", "Child c2", "Child c4", "Child c1"), strip.rows.map { it.title })
        assertEquals(2, strip.activeCount)
        assertTrue(strip.visible)
        assertFalse(SubagentStrip.make(records.take(1), children, setOf("run-2"), null).visible)
    }

    @Test fun stopFollowsT3sStopTarget() {
        val app = SubagentRecord.from(record("a", "c1", "running"))!!
        assertTrue(app.stoppable)
        assertFalse(SubagentRecord.from(record("b", null, "running"))!!.stoppable)
        fun native(ref: String, extra: String = "") = SubagentRecord.from(json(
            record("n", null, "running").toString().dropLast(1).replace("\"app_owned\"", "\"provider_native\"") + ""","nativeTaskRef":$ref$extra}""",
        ))!!
        assertTrue(native("""{"driver":"claudeAgent","nativeId":"toolu_1","strength":"strong"}""").stoppable)
        assertFalse(native("""{"driver":"claudeAgent","nativeId":"toolu_1","strength":"weak"}""").stoppable)
        assertFalse(native("null").stoppable)
        assertFalse(native("""{"driver":"claudeAgent","nativeId":"toolu_1","strength":"strong"}""", ""","workflow":{"name":"w"}""").stoppable)

        // The row offers Stop only while it runs.
        val done = SubagentRecord.from(record("d", "c4", "completed"))!!
        val strip = SubagentStrip.make(listOf(app, done), emptyMap(), setOf("run-2"), null)
        assertEquals(listOf(true, false), strip.rows.map { it.stoppable })
        assertEquals("1/2", strip.pillCount)

        // App-owned: subagent.stop on the parent (best effort), then the child's own run.
        val steps = Commands.stopSubagentSteps("parent", app, "child-run")
        assertEquals(
            listOf(
                json("""{"type":"subagent.stop","threadId":"parent","runId":"run-2","subagentId":"a"}""") to false,
                json("""{"type":"run.interrupt","threadId":"c1","runId":"child-run","holdQueue":true}""") to true,
            ),
            steps.map { (c, counts) -> JsonObject(c.filterKeys { it != "commandId" && it != "createdAt" }) to counts },
        )
        assertEquals(1, Commands.stopSubagentSteps("parent", app, null).size)
        // Provider-native: only subagent.stop, and its failure counts.
        val nativeSteps = Commands.stopSubagentSteps("parent", native("""{"driver":"claudeAgent","nativeId":"toolu_1","strength":"strong"}"""), null)
        assertEquals(listOf(true), nativeSteps.map { it.second })
        assertEquals("subagent.stop", nativeSteps.single().first["type"].toString().trim('"'))
        assertEquals("r", shell("c9", "parent", extra = ""","activeRunId":"r"""").activeRunId)
    }

    @Test fun stripFollowsTheChildAndSaysWhatTheParentWaitsOn() {
        val asking = shell("c1", "parent", "running", pending = "user_input")
        val records = listOf(record("a", "c1", "running"), record("b", null, "waiting")).map { SubagentRecord.from(it)!! }
        val idleParent = shell("parent", extra = ""","pendingBackgroundTasks":[{"taskId":"a","kind":"subagent"}]""").copy(pill = StatusPill.WAITING)
        val strip = SubagentStrip.make(records, mapOf("c1" to asking), setOf("run-2"), idleParent)
        assertEquals(listOf(SubagentStrip.Status.WAITING, SubagentStrip.Status.NEEDS_INPUT), strip.rows.map { it.status })
        assertTrue(strip.parentWaiting)
        assertEquals("Waiting on 2 Claude subagents", strip.description { _, _ -> "Claude" })
        assertEquals("Waiting on 2 subagents", strip.summary())
        val running = SubagentStrip.make(records.take(1), emptyMap(), setOf("run-2"), shell("parent"))
        assertEquals("1 claudeAgent subagent running", running.description { _, _ -> null })
        // A settled record whose child thread runs again follows that run.
        val woke = SubagentStrip.make(listOf(SubagentRecord.from(record("a", "c1", "completed"))!!), mapOf("c1" to shell("c1", "parent")), emptySet(), null)
        assertEquals(SubagentStrip.Status.RUNNING, woke.rows.single().status)
    }

    @Test fun labels() {
        assertEquals("Review Api", Subagents.displayTitle("/root/agents/review_api"))
        assertEquals("Check the tests", Subagents.displayTitle("Subagent: Check the tests"))
        assertEquals(listOf("45s", "12m", "1.5h", "1h", "14h"), listOf(45_000L, 725_000L, 5_400_000L, 3_600_000L, 50_400_000L).map(Subagents::compactElapsed))
        assertEquals("Starting", Subagents.barStatus(null, 0))
        assertEquals("Working 12s", Subagents.barStatus(RootTurnStatus("running", 1_000), 13_400))
        assertEquals("Completed in 1m 5s", Subagents.barStatus(RootTurnStatus("completed", 1_000, 66_000), 99_000))
        assertEquals("Failed", Subagents.barStatus(RootTurnStatus("failed", 1, 2), 3))
        assertEquals("Claude Haiku 4.5", Subagents.modelSlugName("claude-haiku-4-5"))
        assertEquals("gpt-6.2-astra", Subagents.modelSlugName("gpt-6.2-astra"))
        assertEquals("16s", Subagents.elapsed("running", 1_000, 0, 17_500))
        assertNull(Subagents.elapsed("completed", 1_000, 0, 17_500))
    }

    @Test fun projectionKeepsRecordsLineageRootTurnAndTheLatestTurn() {
        val p = ThreadProjection("parent")
        p.apply(json("""{"kind":"snapshot","snapshotSequence":5,"projection":{
            "thread":{"id":"parent","title":"T","creationSource":"provider","lineage":{"parentThreadId":"root","relationshipToParent":"subagent","rootThreadId":"root"}},
            "runs":[{"id":"run-1","status":"completed","ordinal":1,"requestedAt":"2026-10-23T09:00:00Z","startedAt":"2026-10-23T09:00:01Z"},
                    {"id":"run-2","status":"completed","ordinal":2,"requestedAt":"2026-10-23T10:00:00Z","startedAt":"2026-10-23T10:00:01Z"},
                    {"id":"run-3","status":"running","ordinal":3,"requestedAt":"2026-10-23T10:05:00Z","startedAt":"2026-10-23T10:05:01Z","workStartedAt":"2026-10-23T10:00:01Z"}],
            "subagents":[${record("a", "c1", "running")}],
            "nodes":[{"id":"n","kind":"root_turn","runId":null,"status":"running","startedAt":"2026-10-23T10:00:00Z","completedAt":null}],
            "visibleTurnItems":[]}}"""))
        assertEquals(listOf("a"), p.subagents().map { it.id })
        assertTrue(p.lineage!!.subagent && p.lineage!!.providerNative)
        assertEquals("root", p.lineage!!.parentThreadId)
        assertEquals("running", p.rootTurn!!.status)
        // A wake run carries its turn's work start, so it does not end the turn.
        assertEquals(setOf("run-2", "run-3"), p.latestTurn())
        val change = p.apply(json("""{"kind":"event","sequence":6,"event":{"type":"subagent.updated","threadId":"parent","payload":${record("a", "c1", "completed")}}}"""))
        assertEquals(ThreadProjection.Change.META, change)
        assertEquals("completed", p.subagents().single().status)
        // The cache carries all of it.
        val restored = ThreadProjection("parent").apply { restore(p.toCache()) }
        assertEquals(p.subagents(), restored.subagents())
        assertEquals(p.lineage, restored.lineage)
        assertEquals(p.latestTurn(), restored.latestTurn())
    }

    @Test fun listsLeaveSubagentsOutAndLiftTheirRequestsToTheParent() {
        val parent = shell("parent", status = "running")
        val child = shell("c1", "parent", pending = "approval")
        val grandchild = shell("c2", "c1", pending = "user_input")
        val model = ThreadListModel.build(emptyMap(), listOf(parent, child, grandchild))
        assertEquals(listOf("parent"), model.groups.flatMap { it.threads }.map { it.id })
        assertEquals(1, model.threadCount)
        assertEquals(StatusPill.INPUT, model.groups.single().threads.single().pill)
        assertEquals("c1", model.find("mac", "c1")?.id)
        assertEquals("parent", model.listedAncestor("mac", "c2"))
        assertEquals("parent", model.listedAncestor("mac", "parent"))
        assertEquals(setOf("c1", "c2"), model.subagentsOn("mac").keys)
        assertEquals(3, shell("p2", extra = ""","runningSubagentCount":3""").runningSubagents)
    }

    @Test fun subagentRowsGroupAndShowThreeThenMore() {
        fun row(id: String, status: String) = TimelineRow(TurnRow.fromItem(json(
            """{"id":"$id","type":"subagent","status":"$status","ordinal":1,"subagentId":"$id","childThreadId":"$id-thread","driver":"codex","prompt":"Inspect $id"}""",
        ))!!, null)
        val tool = TimelineRow(TurnRow.fromItem(json("""{"id":"t","type":"command_execution","status":"completed","ordinal":0,"input":"ls"}"""))!!, null)
        val rows = listOf(tool, row("a", "completed"), row("b", "completed"), row("c", "running"), row("d", "running"), row("bad", "failed"))
        val items = ThreadSession.groupRows(rows)
        assertEquals(2, items.size)
        val group = items[1] as SubagentGroup
        // The failed one always shows; then three more, running before settled, in launch order.
        assertEquals(listOf("a", "c", "d", "bad"), group.shown.map { it.key })
        assertEquals(1, group.hidden)
        assertEquals("a-thread", group.rows.first().row.childThreadId)
        assertEquals("Inspect a", group.rows.first().row.title)
    }

    @Test fun publishedPagesStayOutOfToolFolds() {
        fun tool(id: String) = TimelineRow(TurnRow.fromItem(json("""{"id":"$id","type":"command_execution","status":"completed","ordinal":0,"input":"ls"}"""))!!, null)
        val page = TimelineRow(TurnRow.fromItem(json(
            """{"id":"p","type":"dynamic_tool","status":"completed","ordinal":0,"toolName":"html_render","output":{"structuredContent":{"htmlRender":{"attachmentId":"a","title":"Chart","height":300}}}}""",
        ))!!, null)
        val items = ThreadSession.groupRows(listOf(tool("a"), tool("b"), page, tool("c")))
        assertEquals(listOf("tools:a", "p", "c"), items.map { it.key })
    }
}
