package org.anikodev.candywrapper.core.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.anikodev.candywrapper.core.markdown.MdBlock
import org.anikodev.candywrapper.core.markdown.Markdown
import org.anikodev.candywrapper.core.model.RootTurnStatus
import org.anikodev.candywrapper.core.model.RowKind
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.ThreadLineage
import org.anikodev.candywrapper.core.model.TurnRow
import org.anikodev.candywrapper.core.rpc.RpcConnection
import org.anikodev.candywrapper.core.store.LocalCache
import org.anikodev.candywrapper.core.store.ThreadMeta
import kotlinx.serialization.json.JsonElement
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str
import org.anikodev.candywrapper.core.timing.Timeline

/** What the thread view draws, one entry per list item. */
sealed interface TimelineItem {
    val key: String
}

/** A row ready to draw: the turn row plus its parsed Markdown. The same instance comes back while the row does not change. */
data class TimelineRow(val row: TurnRow, val markdown: List<MdBlock>?) : TimelineItem {
    override val key: String get() = row.id
    val kind: RowKind get() = row.kind
}

/** Two or more tool calls in a row, drawn as one collapsed line. */
data class ToolGroup(override val key: String, val rows: List<TimelineRow>) : TimelineItem {
    val running: Boolean get() = rows.any { it.row.running }
    val failed: Int get() = rows.count { it.row.failed }
}

/**
 * Subagents launched together, drawn as cards (T3 6316 `MessagesTimeline.logic.ts`, CandyWrapper's
 * InlineSubagentRows): failed and waiting ones always show, then up to [LIMIT] more, running before
 * settled, in launch order; "Show N more" reveals the rest.
 */
data class SubagentGroup(override val key: String, val rows: List<TimelineRow>, val shown: List<TimelineRow>) : TimelineItem {
    val hidden: Int get() = rows.size - shown.size

    companion object {
        const val LIMIT = 3

        fun of(rows: List<TimelineRow>): SubagentGroup {
            fun attention(r: TimelineRow) = r.row.failed || r.row.status == "waiting"
            val picked = HashSet<String>()
            rows.filter(::attention).forEach { picked += it.key }
            val rest = rows.filterNot(::attention)
            (rest.filter { it.row.running } + rest.filterNot { it.row.running }).take(LIMIT).forEach { picked += it.key }
            return SubagentGroup("agents:" + rows.first().key, rows, rows.filter { it.key in picked })
        }
    }
}

/**
 * One open thread: paints from the local cache first, then subscribes with `afterSequence` from
 * that cache so the server replays only what changed (protocol.md 7.7, 8.8). All decoding,
 * reducing and Markdown parsing happen off the main thread; [state] carries immutable lists.
 *
 * The environment session owns it. Screens call [acquire] when they show it and [release] when
 * they stop; the subscription lives only while someone holds it.
 */
class ThreadSession internal constructor(
    private val environment: EnvironmentSession,
    val threadId: String,
    private val traceName: String,
    private val cache: LocalCache,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** The environment's open socket, if any, read when the cache load finishes. */
    private val liveConnection: () -> RpcConnection?,
) {
    enum class Phase { LOADING, CACHED, SYNCING, LIVE, DELETED }

    data class State(
        val items: List<TimelineItem> = emptyList(),
        val title: String? = null,
        val phase: Phase = Phase.LOADING,
        val meta: ThreadMeta = ThreadMeta(),
        /** The run Stop interrupts, null when nothing can be stopped. */
        val stoppableRunId: String? = null,
        /** True while a run is active, so a new message queues or steers. */
        val running: Boolean = false,
        val queued: List<QueuedMessage> = emptyList(),
        val pending: List<PendingRequest> = emptyList(),
        val hasMoreHistory: Boolean = false,
        val loadingOlder: Boolean = false,
        val olderError: String? = null,
        /** True when the thread has no user message yet, so the first one seeds the title. */
        val empty: Boolean = true,
        /** The projection's subagent records, for the strip over the composer. */
        val subagents: List<SubagentRecord> = emptyList(),
        /** The runs of the latest turn ([ThreadProjection.latestTurn]). */
        val latestTurn: Set<String> = emptySet(),
        val lineage: ThreadLineage? = null,
        val rootTurn: RootTurnStatus? = null,
        /** The proposed plan row that shows Implement and Refine, if any. */
        val actionablePlanId: String? = null,
        /** Queued messages wait on a held queue with nothing running; Resume releases them. */
        val queueHeld: Boolean = false,
    )

    val envId: String get() = environment.id

    private val lock = Any()
    private val projection = ThreadProjection(threadId)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val loaded = CompletableDeferred<Unit>()
    private var loadStarted = false
    private var refs = 0
    private var subscription: RpcConnection.Subscription? = null
    private var subscribedOn: RpcConnection? = null
    private var rendered = HashMap<String, TimelineRow>()
    private var saveJob: Job? = null
    private var openedAtMs = 0.0
    private var reportedLive = false
    /** Stream failures on one socket since the last good item; past [MAX_RESUBSCRIBES] it stops retrying there. */
    private var failures = 0

    val held: Boolean get() = synchronized(lock) { refs > 0 }

    /**
     * Starts showing the thread: loads the cache, then subscribes on the open socket. A socket that
     * opens later attaches through [attach].
     */
    fun acquire() {
        val first = synchronized(lock) {
            refs++
            if (refs == 1) {
                openedAtMs = Timeline.nowMs()
                reportedLive = false
            }
            refs == 1
        }
        if (!first) return
        Timeline.mark("$traceName.open")
        val needsLoad = synchronized(lock) { !loadStarted.also { loadStarted = true } }
        scope.launch(io) {
            if (needsLoad) load()
            loaded.await()
            liveConnection()?.let(::attach)
        }
    }

    /**
     * Reads the cache on the calling thread, so the thread a cold start reopens has its rows before
     * the first frame. [acquire] then finds it loaded.
     */
    fun preload() {
        val needsLoad = synchronized(lock) { !loadStarted.also { loadStarted = true } }
        if (needsLoad) load()
    }

    fun release() {
        val last = synchronized(lock) {
            refs = (refs - 1).coerceAtLeast(0)
            if (refs == 0) {
                subscription?.cancel()
                subscription = null
                subscribedOn = null
            }
            refs == 0
        }
        if (last) save(0)
    }

    /** Subscribes on [connection] if the thread is shown and not already subscribed there. */
    fun attach(connection: RpcConnection) {
        if (!loaded.isCompleted) return
        synchronized(lock) {
            if (refs == 0 || (subscribedOn === connection && subscription != null) || connection.isClosed) return
            subscription?.cancel()
            projection.resetLive()
            val payload: JsonObject = buildJsonObject {
                put("threadId", threadId)
                if (projection.sequence > 0) put("afterSequence", projection.sequence)
                put("requestCompletionMarker", true)
                put("acceptBoundedSnapshot", true)
                put("acceptCompactTurnItems", true)
            }
            if (subscribedOn !== connection) failures = 0
            subscribedOn = connection
            subscription = connection.subscribe("orchestration.subscribeThread", payload, onEnd = { onEnded(connection, it) }) { values ->
                onValues(values.mapNotNull { it as? JsonObject })
            }
        }
        publish(Phase.SYNCING)
    }

    private fun load() {
        val start = Timeline.nowMs()
        val cached = runCatching { cache.thread(envId, threadId) }.getOrNull()
        if (cached != null) {
            synchronized(lock) { projection.restore(cached) }
            publish(Phase.CACHED)
            Timeline.span("$traceName.cache.loaded", start, "${cached.rows.size} rows")
        } else {
            Timeline.span("$traceName.cache.miss", start)
        }
        loaded.complete(Unit)
    }

    private fun onValues(values: List<JsonObject>) {
        var changed = false
        var live = false
        synchronized(lock) {
            failures = 0
            for (v in values) when (projection.apply(v)) {
                ThreadProjection.Change.ROWS, ThreadProjection.Change.META -> changed = true
                ThreadProjection.Change.LIVE -> live = true
                ThreadProjection.Change.NONE -> Unit
            }
        }
        if (!changed && !live) return
        publish(if (projection.live) Phase.LIVE else Phase.SYNCING)
        if (live && !reportedLive) {
            reportedLive = true
            Timeline.span("$traceName.live", openedAtMs, "since open")
            save(0)
        } else if (changed && projection.live) {
            save(SAVE_DEBOUNCE_MS)
        }
    }

    private fun onEnded(connection: RpcConnection, error: Throwable?) {
        val retry = synchronized(lock) {
            if (subscribedOn !== connection) return
            subscription = null
            failures++
            failures <= MAX_RESUBSCRIBES
        }
        // A stream that failed on a live socket (the server's live buffer filled) resumes from the cursor.
        // One that keeps failing (the thread is gone) stops, and the next socket tries again.
        if (error != null && !connection.isClosed) {
            Timeline.mark("$traceName.stream.ended", error.message?.take(120))
            if (retry) {
                synchronized(lock) { subscribedOn = null }
                attach(connection)
            }
        }
    }

    private fun publish(phase: Phase) {
        synchronized(lock) {
            // List keys must be unique; drop a repeated id rather than crash the view.
            val seen = HashSet<String>()
            val rows = projection.rows().filter { seen.add(it.id) }
            val nextRendered = HashMap<String, TimelineRow>(rows.size * 2)
            val out = rows.map { row ->
                val prev = rendered[row.id]
                val r = if (prev != null && prev.row == row) prev else TimelineRow(row, markdownFor(row))
                nextRendered[row.id] = r
                r
            }
            rendered = nextRendered
            val prev = _state.value
            State(
                items = group(out),
                title = projection.title,
                phase = if (projection.deleted) Phase.DELETED else phase,
                meta = projection.meta,
                stoppableRunId = projection.interruptibleRunId(),
                running = projection.activeRunId() != null,
                queued = projection.queued().let { if (it == prev.queued) prev.queued else it },
                pending = projection.pending().let { if (it == prev.pending) prev.pending else it },
                hasMoreHistory = projection.hasMoreHistory,
                loadingOlder = prev.loadingOlder,
                olderError = prev.olderError,
                empty = rows.none { it.type == "user_message" },
                subagents = projection.subagents().let { if (it == prev.subagents) prev.subagents else it },
                latestTurn = projection.latestTurn().let { if (it == prev.latestTurn) prev.latestTurn else it },
                lineage = projection.lineage,
                rootTurn = projection.rootTurn,
                actionablePlanId = projection.actionablePlan()?.id,
                queueHeld = projection.queueHeld(),
            ).also { _state.value = it }
        }
    }

    /** Changes only the paging fields, under the lock so a concurrent [publish] cannot drop them. */
    private fun setPaging(loading: Boolean, error: String?) = synchronized(lock) {
        _state.value = _state.value.copy(loadingOlder = loading, olderError = error)
    }

    private fun currentPhase(): Phase = _state.value.phase.let { if (it == Phase.LOADING) Phase.CACHED else it }

    // Actions. Each throws with a message the composer shows; nothing retries on its own (protocol.md 8.8).

    /**
     * Sends a message: starts a run, or queues or steers behind the active one. A [mode] that
     * differs from the thread's is set first, as T3's `persistThreadSettingsForNextTurn` does; with
     * plan mode off that is `default`.
     */
    suspend fun send(
        text: String, attachments: List<UploadedAttachment> = emptyList(), delivery: Delivery = Delivery.AUTO, mode: String? = null,
        sourcePlanId: String? = null,
    ) {
        val s = _state.value
        if (mode != null && mode != s.meta.interactionMode) environment.dispatch(Commands.setInteractionMode(threadId, mode))
        val command = Commands.sendMessage(
            threadId, text, attachments,
            activeRunId = synchronized(lock) { projection.activeRunId() },
            delivery = delivery,
            serverResolvesDelivery = environment.server.value.serverResolvesDelivery,
            titleSeed = if (s.empty) text.lineSequence().firstOrNull { it.isNotBlank() }?.take(80) else null,
            sourcePlanId = sourcePlanId,
        )
        environment.dispatch(command)
    }

    /**
     * Implement: the plan's text in default mode with `sourcePlanRef`, so the server marks the plan
     * completed (protocol.md 7.3 `message.dispatch`; T3 `onSubmitPlanFollowUp` with an empty draft).
     */
    suspend fun implementPlan() {
        val plan = synchronized(lock) { projection.actionablePlan() } ?: return
        send(Commands.implementPlanText(plan.text.orEmpty()), mode = "default", sourcePlanId = plan.planId)
    }

    /** Refine: the user's notes as a plan-mode turn, which proposes a new plan. */
    suspend fun refinePlan(text: String) = send(text.trim(), mode = "plan")

    suspend fun stop() {
        val runId = synchronized(lock) { projection.interruptibleRunId() } ?: return
        environment.dispatch(Commands.interrupt(threadId, runId))
    }

    /** Stops one subagent of this thread; [childRunId] is its child thread's `activeRunId` from the shell. */
    suspend fun stopSubagent(subagentId: String, childRunId: String?) {
        val record = synchronized(lock) { projection.subagents().firstOrNull { it.id == subagentId } } ?: return
        var failure: Throwable? = null
        for ((command, counts) in Commands.stopSubagentSteps(threadId, record, childRunId)) {
            try { environment.dispatch(command) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (counts) failure = e }
        }
        failure?.let { throw it }
    }

    suspend fun resumeQueue() = environment.dispatch(Commands.resumeQueue(threadId))

    suspend fun cancelQueued(runId: String) = environment.dispatch(Commands.cancelQueued(threadId, runId))

    /**
     * Send now on a queued row: steers it into the active run, or with nothing running starts it as
     * its own turn (CandyWrapper `sendQueued`, QueuedRunsControl.tsx).
     */
    suspend fun steerQueued(runId: String) {
        val target = synchronized(lock) { projection.activeRunId() }
        environment.dispatch(if (target == null) Commands.startQueued(threadId, runId) else Commands.promoteToSteer(threadId, runId, target))
    }

    suspend fun editQueued(runId: String, text: String) = environment.dispatch(Commands.editQueued(threadId, runId, text))

    suspend fun reorderQueued(runId: String, beforeRunId: String?) = environment.dispatch(Commands.reorderQueued(threadId, runId, beforeRunId))

    suspend fun approve(requestId: String, decision: String) = environment.dispatch(Commands.approve(threadId, requestId, decision))

    suspend fun answer(requestId: String, answers: Map<String, Any>) = environment.dispatch(Commands.answer(threadId, requestId, answers))

    suspend fun dismissQuestion(requestId: String) = environment.dispatch(Commands.dismissQuestion(threadId, requestId))

    suspend fun setRuntimeMode(mode: String) = environment.dispatch(Commands.setRuntimeMode(threadId, mode))

    suspend fun setInteractionMode(mode: String) = environment.dispatch(Commands.setInteractionMode(threadId, mode))

    suspend fun setModel(model: org.anikodev.candywrapper.core.model.ModelSelection) = environment.dispatch(
        Commands.setModel(threadId, _state.value.meta.providerInstanceId ?: _state.value.meta.model?.instanceId, model,
            environment.server.value.serverResolvesDelivery),
    )

    suspend fun rename(title: String) = environment.dispatch(Commands.rename(threadId, title))

    /** Loads the next older page of the timeline (protocol.md 7.7 History paging). */
    suspend fun loadOlder() {
        val cursor = synchronized(lock) {
            if (_state.value.loadingOlder) return
            projection.historyCursor
        } ?: return
        setPaging(true, null)
        val start = Timeline.nowMs()
        try {
            val page = environment.getJson("/api/orchestration/threads/$threadId/history", mapOf("cursor" to cursor))
            val applied = synchronized(lock) { projection.prependHistory(cursor, page) }
            Timeline.span("$traceName.history.page", start, if (applied) "${page["items"]?.let { (it as? kotlinx.serialization.json.JsonArray)?.size }} items" else "stale")
            setPaging(false, null)
            publish(currentPhase())
            save(0)
        } catch (e: kotlinx.coroutines.CancellationException) {
            setPaging(false, null)
            throw e
        } catch (e: Exception) {
            setPaging(false, EnvironmentSession.describe(e))
        }
    }

    /** The full item behind a row whose output or diff the stream left out (`orchestration.getTurnItem`, protocol.md 7.5). */
    suspend fun fullItem(itemId: String): JsonObject? =
        (environment.request("orchestration.getTurnItem", buildJsonObject {
            put("threadId", threadId)
            put("itemId", itemId)
        }) as? JsonObject)?.obj("item")

    /**
     * The unified diff of the run a checkpoint closed (protocol.md 8.4): `getFullThreadDiff` for the
     * first run, else `getTurnDiff` from the run before.
     */
    suspend fun checkpointDiff(checkpointId: String): String? {
        val turn = synchronized(lock) { projection.checkpointTurn(checkpointId) } ?: return null
        val result: JsonElement? = if (turn <= 1) {
            environment.request("orchestration.getFullThreadDiff", buildJsonObject {
                put("threadId", threadId); put("toTurnCount", turn); put("ignoreWhitespace", false)
            }, timeoutMs = 30_000)
        } else {
            environment.request("orchestration.getTurnDiff", buildJsonObject {
                put("threadId", threadId); put("fromTurnCount", turn - 1); put("toTurnCount", turn); put("ignoreWhitespace", false)
            }, timeoutMs = 30_000)
        }
        return (result as? JsonObject)?.str("diff")
    }

    /** Drops the stream and subscribes again from the cursor: pull to refresh. */
    fun resubscribe() {
        val conn = environment.liveConnection()
        if (conn == null) {
            environment.wake()
            return
        }
        synchronized(lock) {
            subscription?.cancel()
            subscription = null
            subscribedOn = null
        }
        attach(conn)
    }

    private fun group(rows: List<TimelineRow>): List<TimelineItem> = groupRows(rows)

    companion object {
        private const val SAVE_DEBOUNCE_MS = 5_000L
        private const val MAX_RESUBSCRIBES = 2

        /**
         * Folds runs of two or more tool rows into a [ToolGroup] keyed by its first row, and runs of subagent
         * rows into a [SubagentGroup]. An `html_render` row with its page breaks a run and stands alone.
         */
        fun groupRows(rows: List<TimelineRow>): List<TimelineItem> {
            val out = ArrayList<TimelineItem>(rows.size)
            var i = 0
            while (i < rows.size) {
                var j = i
                if (rows[i].kind == RowKind.SUBAGENT) {
                    while (j < rows.size && rows[j].kind == RowKind.SUBAGENT) j++
                    out += SubagentGroup.of(rows.subList(i, j).toList())
                    i = j
                    continue
                }
                // A published page stays out of the fold, as T3 draws it as its own timeline row.
                while (j < rows.size && rows[j].kind == RowKind.TOOL && rows[j].row.htmlPage == null) j++
                when {
                    j - i >= 2 -> { out += ToolGroup("tools:" + rows[i].key, rows.subList(i, j).toList()); i = j }
                    else -> { out += rows[i]; i++ }
                }
            }
            return out
        }
    }

    private fun markdownFor(row: TurnRow): List<MdBlock>? = when (row.kind) {
        RowKind.ASSISTANT, RowKind.PLAN -> row.text?.let(Markdown::parse)
        else -> null
    }

    /** Writes the cache after [delayMs], folding writes that land inside it. */
    private fun save(delayMs: Long) {
        synchronized(lock) {
            if (saveJob?.isActive == true && delayMs > 0) return
            saveJob?.cancel()
            saveJob = scope.launch(io) {
                if (delayMs > 0) delay(delayMs)
                val snapshot = synchronized(lock) { if (projection.sequence > 0) projection.toCache() else null } ?: return@launch
                runCatching { cache.saveThread(envId, threadId, snapshot) }
            }
        }
    }
}
