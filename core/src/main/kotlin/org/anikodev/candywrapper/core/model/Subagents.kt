package org.anikodev.candywrapper.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.bool
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str

/**
 * One `OrchestrationV2Subagent` record from the thread projection (contracts `orchestrationV2.ts:1157-1205`),
 * trimmed to what the strip and the timeline's cards draw. Times are epoch ms, 0 when absent.
 */
@Serializable
data class SubagentRecord(
    /** The record's node id. */
    val id: String,
    val childThreadId: String? = null,
    val runId: String? = null,
    /** `app_owned` (T3's `delegate_task`) or `provider_native` (the provider's own Task tool). */
    val origin: String = "provider_native",
    val driver: String = "",
    val providerInstanceId: String = "",
    /** The record's title, else its prompt cut to 80 characters (`projectedSubagentsToRuntime`). */
    val title: String,
    /** `executedModel`, else `modelSelection.model`, else `model`. */
    val model: String? = null,
    /** `status`, with a parked `idle` child read as `waiting` (`orchestrationV2SubagentDisplayStatus`). */
    val status: String,
    val startedAt: Long = 0,
    val completedAt: Long = 0,
    /** `modelSelection`'s reasoning effort option, raw ("medium", "xhigh"). */
    val effort: String? = null,
    /** `result` and `progress` as one plain line each ([Subagents.plainDetail]), read once here, off the main thread. */
    val result: String? = null,
    val progress: String? = null,
    /**
     * Its row offers Stop while live (`resolveSubagentStopTarget`, client-runtime threadSubagents.ts:194-239): an
     * app-owned task with a child thread, or a Claude-native task the provider can name. Workflow members stop as a
     * workflow, which this app does not offer.
     */
    val stoppable: Boolean = false,
) {
    /** The row's muted text after the title: a settled subagent's result first, a live one's progress first (`V2LifecycleRow`). */
    val detail: String? get() = if (Subagents.isWorkActive(status) || status == "idle") progress ?: result else result ?: progress

    val live: Boolean get() = Subagents.isWorkActive(status)

    companion object {
        fun from(o: JsonObject): SubagentRecord? {
            val id = o.str("id") ?: return null
            val raw = o.str("status") ?: return null
            val prompt = o.str("prompt").orEmpty()
            val fallback = if (prompt.length > 80) prompt.take(77) + "..." else prompt
            val origin = o.str("origin") ?: "provider_native"
            val native = o.obj("nativeTaskRef")
            val stoppable = o["workflow"] == null && when (origin) {
                "app_owned" -> o.str("childThreadId") != null
                else -> o.str("driver") == "claudeAgent" && o.str("runId") != null && native?.str("strength") == "strong" && native.str("nativeId") != null
            }
            val ran = listOfNotNull(o.str("executedModel"), o.obj("modelSelection")?.str("model")).firstOrNull { it.isNotEmpty() }
            return SubagentRecord(
                id = id,
                childThreadId = o.str("childThreadId"),
                runId = o.str("runId"),
                origin = origin,
                driver = o.str("driver").orEmpty(),
                providerInstanceId = o.str("providerInstanceId").orEmpty(),
                title = o.str("title") ?: fallback,
                model = ran ?: o.str("model"),
                status = if (raw == "idle" && o.bool("parked") == true) "waiting" else raw,
                startedAt = ThreadSummary.time(o.str("startedAt")),
                completedAt = ThreadSummary.time(o.str("completedAt")),
                effort = ModelSelection.from(o.obj("modelSelection"))?.options
                    ?.firstOrNull { it.id in Subagents.EFFORT_OPTIONS }?.text?.takeIf { it.isNotEmpty() },
                result = o.str("result")?.let(Subagents::plainDetail),
                progress = o.str("progress")?.let(Subagents::plainDetail),
                stoppable = stoppable,
            )
        }
    }
}

/** A thread's place under its parent (`lineage`, protocol.md 7.6), kept for subagent and fork threads. */
@Serializable
data class ThreadLineage(
    val parentThreadId: String? = null,
    /** `subagent`, `fork` or null. */
    val relationship: String? = null,
    /** `creationSource == "provider"` on a subagent: the provider runs it and it takes no messages (`isProviderNativeSubagentThread`). */
    val providerNative: Boolean = false,
) {
    val subagent: Boolean get() = relationship == "subagent"

    companion object {
        fun from(thread: JsonObject, previous: ThreadLineage?): ThreadLineage? {
            val l = thread.obj("lineage") ?: return previous
            val relationship = l.str("relationshipToParent")
            val source = thread.str("creationSource")
            return ThreadLineage(
                parentThreadId = l.str("parentThreadId"),
                relationship = relationship,
                providerNative = relationship == "subagent" && (if (source != null) source == "provider" else previous?.providerNative == true),
            )
        }
    }
}

/** A provider-native subagent thread's own runless root turn (`ProviderSubagentStatus`, RT/threadExecution.ts:123-147). */
@Serializable
data class RootTurnStatus(val status: String, val startedAt: Long = 0, val completedAt: Long = 0)

/**
 * The subagent strip over the composer: the open thread's subagents, live ones newest first, then the
 * ones that finished in the latest turn. Ported from CandyWrapper's `SubagentStrip` (T3Store/SubagentStrip.swift),
 * each row following its child thread's live run as Lineage does (ThreadRelationshipsControl.tsx:178-200).
 */
data class SubagentStrip(val rows: List<Row> = emptyList(), val activeCount: Int = 0, val parentWaiting: Boolean = false) {
    enum class Status { RUNNING, WAITING, NEEDS_INPUT, DONE, FAILED }

    data class Row(
        val id: String,
        /** Its place among the thread's subagents by first appearance: "Subagent N". */
        val number: Int,
        val childThreadId: String?,
        val title: String,
        val status: Status,
        val driver: String,
        val providerInstanceId: String,
        val model: String?,
        val startedAt: Long,
        val completedAt: Long,
        val effort: String? = null,
        /** Stop shows on the row: it runs and T3 has a way to stop it alone ([SubagentRecord.stoppable]). */
        val stoppable: Boolean = false,
    ) {
        val finished: Boolean get() = status == Status.DONE || status == Status.FAILED
        val label: String get() = "Subagent $number"
    }

    /** The pill's "live/total": rows still working over every row shown. */
    val pillCount: String get() = "$activeCount/${rows.size}"

    /** It shows only while a subagent still works or waits. */
    val visible: Boolean get() = activeCount > 0

    /** T3's line over the composer: "Waiting on 3 subagents", or "3 subagents running" while the thread works itself. */
    fun summary(): String {
        val n = rows.count { !it.finished }
        val noun = if (n == 1) "subagent" else "subagents"
        return if (parentWaiting) "Waiting on $n $noun" else "$n $noun running"
    }

    /** Redesign's quiet indicator under the composer (`BackgroundWorkPresentation.shortTitle`): "Waiting on 3 subagents", "Running a subagent". */
    fun shortTitle(): String {
        val n = rows.count { !it.finished }
        return if (parentWaiting) "Waiting on " + (if (n == 1) "subagent" else "$n subagents")
        else "Running " + (if (n == 1) "a subagent" else "$n subagents")
    }

    /**
     * The Mac's Redesign wording, by provider: "Waiting on 2 Claude subagents" while the thread waits on them, else "1 Codex subagent running".
     * [providerName] names an instance as the model picker does; unknown ones fall back to the driver, then "other".
     */
    fun description(providerName: (instanceId: String, driver: String) -> String?): String {
        val live = rows.filter { !it.finished }
        val groups = LinkedHashMap<String, Int>()
        for (r in live) {
            val name = providerName(r.providerInstanceId, r.driver) ?: r.driver.ifEmpty { "other" }
            groups[name] = (groups[name] ?: 0) + 1
        }
        val parts = groups.map { (name, n) -> "$n $name" }
        val list = if (parts.size <= 2) parts.joinToString(" and ") else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        val noun = if (live.size == 1) "subagent" else "subagents"
        return if (parentWaiting) "Waiting on $list $noun" else "$list $noun running"
    }

    companion object {
        /** Finished rows from the latest turn; older ones stay in the timeline. */
        // ponytail: finished rows cap at 6 as on the Mac; raise it if users want more
        const val FINISHED_CAP = 6

        /**
         * [records] in creation order; [children] the environment's subagent threads by id, live status
         * included; [latestTurn] the runs of the thread's latest turn; [parent] the thread itself.
         */
        fun make(records: List<SubagentRecord>, children: Map<String, ThreadSummary>, latestTurn: Set<String>, parent: ThreadSummary?): SubagentStrip {
            if (records.isEmpty()) return SubagentStrip()
            // One row per child thread: a follow-up task on the same child replaces its row and keeps its number.
            val order = ArrayList<String>()
            val latest = HashMap<String, SubagentRecord>()
            for (r in records) {
                val key = r.childThreadId?.let { "thread:$it" } ?: "agent:${r.id}"
                val old = latest[key]
                if (old == null) order += key else if (old.live && !r.live) continue
                latest[key] = r
            }
            val active = ArrayList<Row>()
            val finished = ArrayList<Row>()
            for ((index, key) in order.withIndex()) {
                val record = latest[key] ?: continue
                val child = record.childThreadId?.let(children::get)
                val agent = following(record, child)
                val status = when {
                    agent.live && (child?.pill == StatusPill.INPUT || child?.pill == StatusPill.APPROVAL) -> Status.NEEDS_INPUT
                    agent.live -> if (agent.status == "waiting") Status.WAITING else Status.RUNNING
                    agent.status in FAILED -> Status.FAILED
                    else -> Status.DONE
                }
                val row = Row(
                    record.id, index + 1, record.childThreadId, Subagents.displayTitle(child?.title ?: record.title), status,
                    record.driver, record.providerInstanceId, record.model, agent.startedAt, agent.completedAt, record.effort,
                    stoppable = agent.live && record.stoppable,
                )
                if (agent.live) active += row else if (record.runId != null && record.runId in latestTurn) finished += row
            }
            val waiting = parent != null && active.isNotEmpty() && parent.pill == StatusPill.WAITING
            return SubagentStrip(active.asReversed() + finished.asReversed().take(FINISHED_CAP), active.size, waiting)
        }

        /** `liveSubagent`: a settled record whose child thread runs again follows that run. */
        fun following(record: SubagentRecord, child: ThreadSummary?): SubagentRecord {
            if (record.live || child == null || !child.working) return record
            return record.copy(status = if (child.pill == StatusPill.WAITING) "waiting" else "running", startedAt = child.workingSince, completedAt = 0)
        }

        private val FAILED = setOf("failed", "cancelled", "interrupted", "error")
    }
}

/** Labels and times for subagents, after T3's `subagentDisplay.ts`, `orchestrationTiming.ts` and `AgentElapsed.tsx`. */
object Subagents {
    /** The option ids providers use for reasoning effort: Claude's `effort`, Codex's `reasoningEffort`. */
    val EFFORT_OPTIONS = setOf("effort", "reasoningEffort")

    /**
     * Redesign's status word before the time (the Mac's `SubagentLineView.redesignStatus`): "Working" while it runs,
     * "Failed", "Needs input" while the child waits on the user, and nothing once it is done.
     */
    fun redesignStatus(status: String, needsInput: Boolean = false): String? = when {
        needsInput -> "Needs input"
        isWorkActive(status) -> "Working"
        status == "failed" -> "Failed"
        else -> null
    }

    /** `formatElapsedSeconds` as the Mac writes it: "45s", "1m 05s", "2h 03m". */
    fun longElapsed(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val m = s / 60
        if (m == 0L) return "${s}s"
        val h = m / 60
        return if (h == 0L) "${m}m ${"%02d".format(s % 60)}s" else "${h}h ${"%02d".format(m % 60)}m"
    }

    private val CHILD_TASK_ENDED = Regex("^Child task ended with status\\b", RegexOption.IGNORE_CASE)
    private val MD_LINK = Regex("!?\\[([^\\]]+)]\\((?:\\\\.|[^\\\\()]|\\((?:\\\\.|[^\\\\()])*\\))*\\)")
    private val LIST_MARK = Regex("(?m)^[ \\t]*[-*][ \\t]+")
    private val SPACE = Regex("\\s+")

    /** `subagentCardDetail`: link text for links, no backticks or list marks, one line; null when empty or a bare "Child task ended". */
    fun plainDetail(text: String): String? {
        val t = text.trim()
        if (t.isEmpty() || CHILD_TASK_ENDED.containsMatchIn(t)) return null
        return t.replace(MD_LINK, "$1").replace("`", "").replace(LIST_MARK, "").replace(SPACE, " ").trim().ifEmpty { null }
    }

    /** The provider's name from its driver, as the card's second line shows it. */
    fun providerName(driver: String?): String? = when (driver) {
        null, "" -> null
        "claudeAgent", "claude" -> "Claude"
        "codex" -> "Codex"
        "opencode" -> "OpenCode"
        else -> driver.replaceFirstChar { it.uppercase() }
    }

    /** "Opus 5.5" for `claude-opus-5-5` (the provider is named before it), "GPT-6 Astra" for `gpt-6-astra`. */
    fun cardModelName(slug: String): String {
        val gpt = Regex("^(?i)gpt-([\\d.]+)(?:-(.+))?$").matchEntire(slug)
        if (gpt != null) {
            val rest = gpt.groupValues[2].split("-").filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            return "GPT-" + gpt.groupValues[1] + if (rest.isEmpty()) "" else " $rest"
        }
        return modelSlugName(slug).removePrefix("Claude ")
    }

    /** "Medium", "Extra high" for `xhigh`. */
    fun effortLabel(value: String): String = if (value == "xhigh") "Extra high" else value.replaceFirstChar { it.uppercase() }

    /** "Claude · Opus 5.5 · Medium", leaving out what the record lacks: the Details list's second line. */
    fun modelLine(driver: String?, model: String?, effort: String?): String =
        listOfNotNull(providerName(driver), model?.let(::cardModelName), effort?.let(::effortLabel)).joinToString(" · ")
    /** `isOrchestrationV2WorkActive`. */
    fun isWorkActive(status: String) = status == "pending" || status == "running" || status == "waiting"

    /** `formatSubagentDisplayTitle`: drops "Subagent:" and turns a Codex task path `/root/.../task_name` into "Task Name". */
    fun displayTitle(title: String): String {
        val display = title.replace(Regex("^(?i)Subagent:\\s*"), "")
        val m = Regex("/root/(?:[^/]+/)*([^/]+)/?").matchEntire(display) ?: return display
        val titled = m.groupValues[1].replace(Regex("[_\\s]+"), " ").trim()
            .split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        return titled.ifEmpty { display }
    }

    /** `formatCompactElapsedSeconds`: "45s", "12m", "1.5h", "14h", rounded down. */
    fun compactElapsed(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        if (s < 60) return "${s}s"
        val m = s / 60
        if (m < 60) return "${m}m"
        if (m >= 600) return "${m / 60}h"
        val tenths = m / 6
        return if (tenths % 10 == 0L) "${tenths / 10}h" else "${tenths / 10}.${tenths % 10}h"
    }

    /** A card's elapsed label: live ones run to [nowMs], settled ones to their end; null without a start. */
    fun elapsed(status: String, startedAt: Long, completedAt: Long, nowMs: Long): String? {
        if (startedAt <= 0) return null
        val end = if (isWorkActive(status)) nowMs else completedAt.takeIf { it > 0 } ?: return null
        return compactElapsed(end - startedAt)
    }

    /** `threadRelationshipStatusLabel` (ThreadRelationshipIcon.tsx:6-43), the card's status word. */
    fun statusLabel(status: String?): String = when (status) {
        "preparing", "starting" -> "Starting"
        "running", "in_progress" -> "Running"
        "pending", "queued" -> "Queued"
        "waiting", "blocked" -> "Waiting"
        "completed" -> "Done"
        "failed", "error" -> "Failed"
        "cancelled", "interrupted" -> "Stopped"
        "idle" -> "Idle"
        else -> "Unknown"
    }

    /** `formatProviderSubagentStatus` (RT/threadExecution.ts:186-222): "Working 12s", "Completed in 34s", or the status. */
    fun barStatus(status: RootTurnStatus?, nowMs: Long): String {
        status ?: return "Starting"
        val label = when (status.status) {
            "idle" -> "Idle"
            "pending", "running" -> "Working"
            "waiting" -> "Waiting"
            "completed" -> "Completed"
            "interrupted" -> "Interrupted"
            "failed" -> "Failed"
            "cancelled", "rolled_back" -> "Cancelled"
            else -> status.status
        }
        val live = isWorkActive(status.status)
        if (!live && status.status != "completed") return label
        if (status.startedAt <= 0) return label
        val end = if (live) nowMs else status.completedAt.takeIf { it > 0 } ?: return label
        // Whole seconds, so a ticking label does not flicker through tenths.
        val elapsed = formatDuration(maxOf(1_000L, (end - status.startedAt) / 1_000 * 1_000))
        return if (live) "$label $elapsed" else "$label in $elapsed"
    }

    /** `formatDuration` (packages/shared/src/orchestrationTiming.ts:36-53). */
    fun formatDuration(ms: Long): String {
        if (ms < 0) return "0ms"
        if (ms < 1_000) return "${maxOf(1, ms)}ms"
        if (ms < 10_000) {
            val tenths = Math.round(ms / 100.0)
            return if (tenths >= 100) "10s" else "${tenths / 10}.${tenths % 10}s"
        }
        val total = Math.round(ms / 1_000.0)
        if (total < 60) return "${total}s"
        val h = total / 3_600
        val m = (total % 3_600) / 60
        val s = total % 60
        return listOfNotNull(h.takeIf { it > 0 }?.let { "${it}h" }, m.takeIf { it > 0 }?.let { "${it}m" }, s.takeIf { it > 0 }?.let { "${it}s" }).joinToString(" ")
    }

    /** `formatModelSlugName` (model.ts:315-329): `claude-haiku-4-5` reads "Claude Haiku 4.5"; other slugs stay. */
    fun modelSlugName(slug: String): String {
        val cut = slug.lastIndexOf('/') + 1
        val prefix = slug.substring(0, cut)
        val name = slug.substring(cut)
        if (!Regex("^(?i)(claude-(opus|sonnet|haiku|fable)|gemini|grok|composer)-\\d.*").matches(name)) return slug
        val dotted = Regex("^((?i)claude-[a-z]+-\\d+)-(\\d{1,2})(?=-|\\[|$)").replace(name) { "${it.groupValues[1]}.${it.groupValues[2]}" }
        return prefix + dotted.split("-").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }
}
