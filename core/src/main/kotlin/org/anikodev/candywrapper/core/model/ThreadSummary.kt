package org.anikodev.candywrapper.core.model

import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.long
import org.anikodev.candywrapper.core.json.bool
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str

/** The sidebar pill (protocol.md 7.9). [NONE] is a thread that never ran. */
enum class StatusPill { WORKING, WAITING, APPROVAL, INPUT, FAILED, LIMITED, READY, NONE }

/**
 * One thread-list row, reduced from `OrchestrationV2ThreadShell` to what the list draws and sorts
 * by. Times are epoch milliseconds, 0 when absent. It is also the cached row, so a cold start
 * draws the list without decoding JSON.
 */
data class ThreadSummary(
    val id: String,
    val projectId: String,
    val title: String,
    val pill: StatusPill,
    val unread: Boolean,
    /** 0 pinned, 1 active, 3 settled. A snooze is on top of this; see [sectionAt]. */
    val section: Int,
    /** `pinOrderKey` or `activeOrderKey` for the section, fractional-index strings compared with `<`. */
    val orderKey: String?,
    /** What the section sorts by when there is no key (see [ThreadOrder]). */
    val sortTime: Long,
    /** The row's time label: `latestUserMessageAt ?: updatedAt`. */
    val activityAt: Long,
    /** `activityRunStartedAt` while working, for the "working 3m" label. */
    val workingSince: Long,
    /** `updatedAt`, the watermark `thread.visit` sends (protocol.md 7.9 Unread). */
    val updatedAt: Long = 0,
    /** `lastVisitedAt`, 0 when never visited or the server predates visit tracking. */
    val visitedAt: Long = 0,
    /** The computer the thread lives on. Thread ids are unique only within one. */
    val envId: String = "",
    /** `snoozedUntil`, 0 when not snoozed or when the thread raised its hand while snoozed. */
    val snoozedUntil: Long = 0,
    /** When a snoozed thread raised its hand (client-runtime `threadWokeAt`), else 0. */
    val wokeAt: Long = 0,
    /** The thread's git branch, the card's third line. */
    val branch: String? = null,
    /** `providerInstanceId`, for the provider glyph. */
    val providerInstanceId: String? = null,
    /** When it last came back to the user (`sortInboxThreadsByReturn`): created, un-settled, run requested or completed. */
    val returnTime: Long = 0,
    /** When the user last sent to it (`sortWorkingThreadsBySend`): created, or the last authored message. */
    val sendTime: Long = 0,
    /** The parent thread of a subagent thread (`lineage.relationshipToParent == "subagent"`), else null. Such rows stay out of the lists. */
    val subagentOf: String? = null,
    /** `runningSubagentCount`: subagents still working under this thread, for the card's badge. */
    val runningSubagents: Int = 0,
    /** The usage-limit recovery banner's facts, only while the thread is [StatusPill.LIMITED]. */
    val limit: UsageLimit? = null,
    /** The pull request the thread's badge shows. */
    val pullRequest: PullRequestBadge? = null,
    /** `latestRunCompletedAt` while waiting, for the sidebar's "Waiting 16s" (mobile thread-list-items `timerStartedAt`). */
    val waitingSince: Long = 0,
    /** `activeRunId`: the run in progress, which a subagent row's Stop interrupts on its child thread. */
    val activeRunId: String? = null,
) {
    /**
     * client-runtime `isThreadWorking`: busy without the user, so the Working shelf takes it. A run
     * in progress, or one parked on background work; approvals, questions and failures stay out.
     */
    // ponytail: no settled-plan check; add it if a waiting plan hides in Working. A subagent's question lifts the parent's pill (ThreadListModel.build).
    val working: Boolean get() = pill == StatusPill.WORKING || pill == StatusPill.WAITING

    /** Listed in the sidebar: not a subagent (`isListedThreadLineage`). */
    val listed: Boolean get() = subagentOf == null

    /** `env:thread`, unique across computers. */
    val key: String get() = "$envId:$id"

    /** The section at [nowMs]: 2 while the snooze runs (client-runtime `effectiveSnoozed`). */
    fun sectionAt(nowMs: Long): Int = if (snoozedUntil > nowMs) 2 else section

    /** `threadWokeAt`: a hand raised during the snooze, or the wake time once it has passed. 0 when it has not woken. */
    fun wokeAtAt(nowMs: Long): Long = when {
        wokeAt > 0 -> wokeAt
        snoozedUntil in 1..nowMs -> snoozedUntil
        else -> 0
    }

    /** Woke after the last visit and not settled since (SidebarThreadRow `isWoke`). */
    fun isWoke(nowMs: Long): Boolean {
        val woke = wokeAtAt(nowMs)
        return woke > 0 && (visitedAt == 0L || visitedAt < woke) && section != 3
    }

    /**
     * The `thread.visit` viewing this thread sends (protocol.md 7.9), or null when [sentMs] or the
     * server's watermark already covers it. A wake goes at once at its wake time, so opening the
     * thread clears Woke as CandyWrapper's `ThreadSession.syncVisit` does: a timer wake is later
     * than `updatedAt`, so a visit at `updatedAt` alone would never clear it. An unseen completion
     * goes at once too, other activity after [VISIT_THROTTLE_MS].
     */
    fun visitOnView(nowMs: Long, sentMs: Long = 0): Visit? {
        val seen = maxOf(visitedAt, sentMs)
        if (isWoke(nowMs)) maxOf(updatedAt, wokeAtAt(nowMs)).let { at -> if (at > seen) return Visit(at, 0) }
        if (updatedAt <= seen) return null
        return Visit(updatedAt, if (unread) 0 else VISIT_THROTTLE_MS)
    }

    /** This row as a visit at [atMs] leaves it, before the server's echo. */
    fun visited(atMs: Long): ThreadSummary =
        if (atMs <= visitedAt) this else copy(visitedAt = atMs, unread = unread && atMs < updatedAt)

    data class Visit(val atMs: Long, val delayMs: Long)

    companion object {
        /** `VISIT_DISPATCH_THROTTLE_MS` (ChatView.tsx:622): activity on the open thread is visited after this much quiet. */
        const val VISIT_THROTTLE_MS = 10_000L

        /**
         * Decodes a shell thread. Null for archived or deleted ones and anything without an id; the archived
         * list passes [archived] to keep its rows. Subagent threads decode with [subagentOf] set, and
         * [ThreadListModel] keeps them out of the lists.
         */
        fun fromShell(o: JsonObject, nowMs: Long = System.currentTimeMillis(), archived: Boolean = false, envId: String = ""): ThreadSummary? {
            val id = o.str("id") ?: return null
            val projectId = o.str("projectId") ?: return null
            val lineage = o.obj("lineage")
            val subagentOf = if (lineage?.str("relationshipToParent") == "subagent") lineage.str("parentThreadId") ?: "" else null
            if ((o.str("archivedAt") != null && !archived) || o.str("deletedAt") != null) return null
            val pill = pill(o)
            val createdAt = time(o.str("createdAt"))
            val updatedAt = time(o.str("updatedAt"))
            val latestUser = time(o.str("latestUserMessageAt"))
            val pinned = o.str("pinnedAt") != null
            val settled = o.str("settledOverride") == "settled"
            val section = when {
                settled -> 3
                pinned -> 0
                else -> 1
            }
            val sortTime = when (section) {
                0 -> createdAt
                1 -> maxOf(createdAt, time(o.str("unsettledAt")))
                else -> time(o.str("settledAt")).takeIf { it > 0 }
                    ?: maxOf(latestUser, time(o.str("latestRunRequestedAt")), time(o.str("latestRunStartedAt")), time(o.str("latestRunCompletedAt"))).takeIf { it > 0 }
                    ?: updatedAt
            }
            val requested = time(o.str("latestRunRequestedAt"))
            val status = o.str("status")
            // client-runtime `presentThreadShell`: servers without the field complete an idle or finished run at `updatedAt`.
            val completed = if (o.containsKey("latestRunCompletedAt")) time(o.str("latestRunCompletedAt"))
                else if (o.str("latestRunId") != null && status in setOf("idle", "completed", "interrupted", "failed", "cancelled", "rolled_back")) updatedAt else 0
            val authored = if (o.containsKey("latestUserAuthoredMessageAt")) time(o.str("latestUserAuthoredMessageAt")) else requested
            val snoozedUntil = time(o.str("snoozedUntil"))
            val wokeEarly = if (snoozedUntil > 0) raisedHandAt(o, pill) else 0
            return ThreadSummary(
                id = id,
                projectId = projectId,
                title = o.str("title").orEmpty().ifBlank { "Untitled thread" },
                pill = pill,
                unread = unread(o, pill, updatedAt),
                section = section,
                orderKey = when (section) { 0 -> o.str("pinOrderKey"); 1 -> o.str("activeOrderKey"); else -> null },
                sortTime = sortTime,
                activityAt = if (latestUser > 0) latestUser else updatedAt,
                workingSince = if (pill == StatusPill.WORKING) time(o.str("activityRunStartedAt")) else 0,
                updatedAt = updatedAt,
                visitedAt = time(o.str("lastVisitedAt")),
                envId = envId,
                snoozedUntil = if (wokeEarly != 0L) 0 else snoozedUntil,
                wokeAt = wokeEarly,
                branch = o.str("branch"),
                providerInstanceId = o.str("providerInstanceId") ?: o.obj("modelSelection")?.str("instanceId"),
                returnTime = maxOf(createdAt, time(o.str("unsettledAt")), requested, completed),
                sendTime = maxOf(createdAt, authored),
                subagentOf = subagentOf,
                runningSubagents = o.long("runningSubagentCount")?.toInt() ?: 0,
                activeRunId = o.str("activeRunId"),
                limit = if (pill == StatusPill.LIMITED) UsageLimit.from(o, completed.takeIf { it > 0 } ?: updatedAt, settled) else null,
                pullRequest = PullRequestBadge.from(o),
                waitingSince = if (pill == StatusPill.WAITING) completed else 0,
            )
        }

        /**
         * client-runtime `threadRaisedHandWhileSnoozed` and the early branch of `threadWokeAt`: a
         * request for the user, or a failure after the snooze began, ends it early. Returns when, or
         * 0 when the hand is down. A raised hand with no usable time reports 1, still "woken".
         */
        private fun raisedHandAt(o: JsonObject, pill: StatusPill): Long {
            val snoozedAt = time(o.str("snoozedAt"))
            val failedAt = if (pill == StatusPill.FAILED || pill == StatusPill.LIMITED) {
                time(o.str("latestRunCompletedAt")).takeIf { it > 0 } ?: updatedAtOf(o)
            } else 0
            val failedSince = failedAt > 0 && (snoozedAt == 0L || failedAt > snoozedAt)
            if (failedSince) return failedAt
            if (o.obj("pendingRuntimeRequest") == null) return 0
            return updatedAtOf(o).takeIf { it > 0 } ?: snoozedAt.takeIf { it > 0 } ?: 1
        }

        private fun updatedAtOf(o: JsonObject) = time(o.str("updatedAt"))

        /** `resolveSidebarThreadStatus` (apps/web/src/components/Sidebar.logic.ts:983-1013). */
        fun pill(o: JsonObject): StatusPill {
            val pending = o.obj("pendingRuntimeRequest")?.str("kind")
            if (pending == "user_input") return StatusPill.INPUT
            if (pending != null && pending != "auth_refresh") return StatusPill.APPROVAL
            return when (runtimeStatus(o)) {
                null -> StatusPill.NONE
                "preparing", "queued", "starting", "running", "waiting" -> StatusPill.WORKING
                "idle" -> StatusPill.WAITING
                "failed" -> if (o.str("lastErrorClass") == "usage_limit") StatusPill.LIMITED else StatusPill.FAILED
                else -> StatusPill.READY
            }
        }

        /** client-runtime `state/models.ts:174-199`: subagents, monitors and unknown kinds hold completion; `command` does not. */
        private fun runtimeStatus(o: JsonObject): String? {
            val holds = o.arr("pendingBackgroundTasks").orEmpty().any { (it as? JsonObject)?.str("kind") != "command" }
            if (o.str("latestRunId") == null && o.str("activeProviderThreadId") == null && !holds) return null
            val status = o.str("status") ?: "idle"
            return if (holds && status != "failed") "idle" else o.str("activityRunStatus") ?: status
        }

        /** Finished after the last visit. A thread never visited is not unread; an unreadable visit time is. */
        private fun unread(o: JsonObject, pill: StatusPill, updatedAt: Long): Boolean {
            val visited = o.str("lastVisitedAt") ?: return false
            val visitedAt = time(visited).takeIf { it > 0 } ?: return true
            val completed = time(o.str("latestRunCompletedAt")).takeIf { it > 0 } ?: if (pill == StatusPill.READY) updatedAt else 0
            return completed > visitedAt
        }

        fun time(iso: String?): Long = if (iso == null) 0 else runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0)
    }
}

/**
 * T3's `UsageLimitRecoveryBanner` (`limitRecoveryScheduleState`): the run that hit the limit, the
 * reset time as the shell sent it, whether auto-resume can be scheduled and whether it is.
 */
data class UsageLimit(val runId: String, val resetAt: String?, val canSchedule: Boolean, val autoResume: Boolean) {
    val resetAtMs: Long get() = ThreadSummary.time(resetAt)

    /** "Resumes {time}" while an auto-resume is ahead, "Reset {time}" once passed, else "Resets {time}". */
    fun description(nowMs: Long, format: (Long) -> String): String {
        val reset = resetAtMs.takeIf { it > 0 } ?: return "Reset time unavailable; retry manually"
        // ponytail: ignores a snooze past the reset (T3 then shows the later snooze time); read snoozedUntil if that confuses anyone.
        return when {
            autoResume && reset > nowMs -> "Resumes ${format(reset)}"
            reset <= nowMs -> "Reset ${format(reset)}"
            else -> "Resets ${format(reset)}"
        }
    }

    companion object {
        fun from(o: JsonObject, stoppedAt: Long, settled: Boolean): UsageLimit? {
            val runId = o.str("latestRunId") ?: return null
            val resetAt = o.str("usageLimitResetAt")
            val reset = ThreadSummary.time(resetAt)
            // The server refuses recovery changes while a request is pending.
            val canSchedule = !settled && o.obj("pendingRuntimeRequest") == null && reset > 0 && reset > stoppedAt
            val recovery = o.obj("limitRecovery")
            val auto = canSchedule && recovery?.str("runId") == runId && recovery.str("resetAt") == resetAt &&
                recovery.bool("autoResume") == true
            return UsageLimit(runId, resetAt, canSchedule, auto)
        }
    }
}

/**
 * Section order at [nowMs] (protocol.md 7.9, client-runtime `threadSort.ts`): pinned by key then
 * newest, active keyless-newest then by key, snoozed by wake time, settled newest first. Ties go by
 * id, then computer, so every client draws equal keys the same way.
 */
class ThreadOrder(private val nowMs: Long) : Comparator<ThreadSummary> {
    override fun compare(a: ThreadSummary, b: ThreadSummary): Int {
        val sa = a.sectionAt(nowMs)
        val sb = b.sectionAt(nowMs)
        if (sa != sb) return sa - sb
        return when (sa) {
            0 -> keyedFirst(a, b) { x, y -> y.sortTime.compareTo(x.sortTime) }
            1 -> keylessFirst(a, b)
            2 -> a.snoozedUntil.compareTo(b.snoozedUntil)
            else -> b.sortTime.compareTo(a.sortTime)
        }.let { if (it != 0) it else a.id.compareTo(b.id) }.let { if (it != 0) it else a.envId.compareTo(b.envId) }
    }

    private fun keyedFirst(a: ThreadSummary, b: ThreadSummary, keyless: (ThreadSummary, ThreadSummary) -> Int): Int = when {
        a.orderKey != null && b.orderKey != null -> a.orderKey.compareTo(b.orderKey)
        a.orderKey != null -> -1
        b.orderKey != null -> 1
        else -> keyless(a, b)
    }

    private fun keylessFirst(a: ThreadSummary, b: ThreadSummary): Int = when {
        a.orderKey == null && b.orderKey == null -> b.sortTime.compareTo(a.sortTime)
        a.orderKey == null -> -1
        b.orderKey == null -> 1
        else -> a.orderKey.compareTo(b.orderKey)
    }
}

/**
 * A project and its threads, in list order. [machine] names the computer when the list shows
 * several and another computer has a project of the same title.
 */
data class ProjectGroup(val project: ProjectSummary?, val threads: List<ThreadSummary>, val machine: String? = null) {
    val key: String get() = project?.key ?: "${threads.firstOrNull()?.envId.orEmpty()}:none"
}

/**
 * One computer's thread list: projects with their threads for the legacy tree, and every known
 * project (with or without threads) for the new sidebar's project filter and new-thread picker.
 */
data class ThreadListModel(
    val groups: List<ProjectGroup> = emptyList(),
    val threadCount: Int = 0,
    val projects: List<ProjectSummary> = emptyList(),
    /** Subagent threads by [ThreadSummary.key]. The lists leave them out; the strip and the parent link read them. */
    val subagents: Map<String, ThreadSummary> = emptyMap(),
) {
    /** A listed or subagent thread by computer and id. */
    fun find(envId: String, id: String): ThreadSummary? =
        subagents["$envId:$id"] ?: groups.firstNotNullOfOrNull { g -> g.threads.firstOrNull { it.id == id && it.envId == envId } }

    /** The subagent threads of one computer by id, for [SubagentStrip.make]. */
    fun subagentsOn(envId: String): Map<String, ThreadSummary> = subagents.values.filter { it.envId == envId }.associateBy { it.id }

    /**
     * The listed thread that stands for [id]: itself, or for a subagent the nearest listed ancestor
     * (`resolveListedAncestorThreadRef`), so the sidebar marks the parent while a child is open. A broken
     * chain resolves to [id].
     */
    fun listedAncestor(envId: String, id: String): String {
        var current = id
        val seen = HashSet<String>()
        while (true) {
            val t = subagents["$envId:$current"] ?: return current
            val parent = t.subagentOf?.takeIf { it.isNotEmpty() } ?: return id
            if (!seen.add(current)) return id
            current = parent
        }
    }

    companion object {
        /**
         * Projects with recent activity first; threads in [ThreadOrder]. Threads of unknown projects go last.
         * Subagent threads stay out of the groups; a question or approval in one shows on its listed
         * ancestor's pill (`pendingSubagentRequestsByThread`, threadShell.ts:48-89).
         */
        fun build(projects: Map<String, ProjectSummary>, threads: Collection<ThreadSummary>, nowMs: Long = System.currentTimeMillis()): ThreadListModel {
            val order = ThreadOrder(nowMs)
            val subagents = threads.filter { !it.listed }.associateBy { it.key }
            val lifted = HashMap<String, StatusPill>()
            for (child in subagents.values) {
                if (child.pill != StatusPill.INPUT && child.pill != StatusPill.APPROVAL) continue
                var parent = child.subagentOf
                val seen = HashSet<String>()
                while (parent != null && seen.add(parent)) {
                    val p = subagents["${child.envId}:$parent"] ?: break
                    parent = p.subagentOf
                }
                if (parent == null) continue
                // A question outranks an approval, as T3's request kinds do.
                if (lifted[parent] != StatusPill.INPUT) lifted[parent] = child.pill
            }
            val listed = threads.filter { it.listed }.map { t ->
                val pill = lifted[t.id]
                if (pill != null && t.pill != StatusPill.INPUT && t.pill != StatusPill.APPROVAL) t.copy(pill = pill) else t
            }
            val byProject = listed.groupBy { it.projectId }
            val groups = byProject.map { (projectId, list) -> ProjectGroup(projects[projectId], list.sortedWith(order)) }
                .sortedWith(compareBy<ProjectGroup> { it.project == null }.thenByDescending { g -> g.threads.maxOf { it.activityAt } })
            return ThreadListModel(groups, listed.size, projects.values.toList(), subagents)
        }

        /**
         * Every computer's tree in one, for "All machines" in the legacy sidebar: projects by recent
         * activity across computers, each tagged with its computer's label when another computer
         * has a project of the same title.
         */
        fun merge(models: List<Pair<String, ThreadListModel>>): ThreadListModel {
            if (models.size == 1) return models[0].second
            val titles = HashMap<String, MutableSet<String>>()
            for ((label, m) in models) for (g in m.groups) titles.getOrPut(g.project?.title ?: "") { HashSet() } += label
            val groups = models.flatMap { (label, m) ->
                m.groups.map { g -> if ((titles[g.project?.title ?: ""]?.size ?: 0) > 1) g.copy(machine = label) else g }
            }.sortedWith(compareBy<ProjectGroup> { it.project == null }.thenByDescending { g -> g.threads.maxOf { it.activityAt } })
            return ThreadListModel(groups, models.sumOf { it.second.threadCount }, models.flatMap { it.second.projects }, models.fold(emptyMap()) { acc, m -> acc + m.second.subagents })
        }
    }
}
