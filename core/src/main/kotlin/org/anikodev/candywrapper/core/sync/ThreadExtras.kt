package org.anikodev.candywrapper.core.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.anikodev.candywrapper.core.json.bool
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.media.GalleryImage
import org.anikodev.candywrapper.core.media.Media
import org.anikodev.candywrapper.core.media.ThreadGallery
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.ThreadCost
import org.anikodev.candywrapper.core.model.ThreadSummary
import org.anikodev.candywrapper.core.model.TurnRow
import org.anikodev.candywrapper.core.timing.Timeline

/**
 * Redesign's header pill data for one open thread: the agent image gallery and the cost at API prices,
 * both with the thread's subagent and delegated child threads. After CandyWrapper's
 * `ThreadImageGalleryController` and `ThreadController.readSubagentCosts` (App/Sources/ThreadSession.swift).
 *
 * Nothing polls. The open thread's cost slice is read when it opens and when it goes idle after a turn;
 * each child is read when the thread opens and when the cost card or the gallery opens, only if its
 * `updatedAt` moved: four record slices for the cost, the whole projection while the gallery shows,
 * for the images. Work runs on [scope], which the app gives a background dispatcher.
 */
class ThreadExtras(
    private val threadId: String,
    private val request: suspend (method: String, params: JsonObject) -> JsonElement?,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    /** How long the thread stays idle before its cost slice is read, so the ended turn's totals have landed. */
    private val settleMs: Long = 1_000,
) {
    data class State(
        /** Newest first, one tile per picture. */
        val images: List<GalleryImage> = emptyList(),
        /** Images arrived since the gallery last closed or the thread opened. */
        val unseen: Boolean = false,
        /** Null hides the figure: nothing priced yet, or a subagent's first read is in flight. */
        val cost: ThreadCost.Breakdown? = null,
    )

    /** A subagent or delegated child thread under the open one, nested ones included. */
    data class ChildThread(
        val id: String,
        val parentId: String,
        val title: String,
        val updatedAt: Long,
        val providerNative: Boolean,
        val order: Long,
        /** The record's model, which prices turns when the slice carries no run model. */
        val model: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val lock = Any()
    private val cache = ThreadGallery.Cache()
    private var own = ThreadGallery.Collected()
    private var ownCost: ThreadCost.Breakdown? = null
    private var ownCostKey: Long? = null
    private var threadModel: String? = null
    private var children: List<ChildThread> = emptyList()
    private val childCosts = HashMap<String, Pair<Long?, ThreadCost.Breakdown?>>()
    private val childImages = HashMap<String, Pair<Long, ThreadGallery.Collected>>()
    private val reading = HashSet<String>()
    // ponytail: per open thread, a number per image item and a hash per loaded tile; share across threads if reopening refetches too much
    private val counts = HashMap<String, Int>()
    private val requested = HashSet<String>()
    private val loadedHashes = HashMap<String, String>()
    private val failed = HashSet<String>()
    private var lookedAt = now()
    private var galleryOpen = false
    private var opened = false
    private var costJob: Job? = null
    private val reads = Semaphore(2)

    /**
     * The open thread changed: its rows, whether a run is active, the shell's `updatedAt`, its model and
     * its child threads. Call it off the main thread; collecting reads only the rows that changed.
     */
    fun update(rows: List<TurnRow>, running: Boolean, updatedAt: Long, model: String?, children: List<ChildThread>) {
        val first: Boolean
        val readOwn: Boolean
        synchronized(lock) {
            own = ThreadGallery.collect(threadId, rows, "Main", cache)
            threadModel = model
            this.children = children
            first = !opened
            opened = true
            readOwn = !running && ownCostKey != updatedAt
            if (readOwn) ownCostKey = updatedAt
            if (running) { costJob?.cancel(); ownCostKey = null }
        }
        if (readOwn) {
            costJob?.cancel()
            costJob = scope.launch { if (!first) delay(settleMs); readOwnCost() }
        }
        if (first) readChildren()
        if (galleryOpen) readChildren()
        fetchCounts(own)
        publish()
    }

    /** The gallery sheet or the full gallery opened or closed. Closing marks what it held as seen. */
    fun setGalleryOpen(open: Boolean) {
        synchronized(lock) {
            if (galleryOpen == open) return
            galleryOpen = open
            if (!open) lookedAt = now()
        }
        if (open) readChildren()
        publish()
    }

    /** The cost card opened: read children whose usage moved. */
    fun costOpened() = readChildren()

    /** A tile's downloaded bytes hashed to [hash]: identical pictures from different sources become one tile. */
    fun recordHash(image: GalleryImage, hash: String) {
        synchronized(lock) {
            if (image.contentHash != null || loadedHashes[image.key] == hash) return
            loadedHashes[image.key] = hash
        }
        publish()
    }

    /** Every source of a tile failed: it leaves the gallery. */
    fun markFailed(image: GalleryImage) {
        synchronized(lock) { if (!failed.add(image.pixelKey)) return }
        publish()
    }

    private suspend fun readOwnCost() {
        val start = Timeline.nowMs()
        val projection = safely { request("orchestration.getThreadProjection", ThreadCost.sliceRequest(threadId)) as? JsonObject } ?: return
        val model = synchronized(lock) { threadModel }
        val b = ThreadCost.own(projection, model)
        Timeline.span("thread.cost.read", start, threadId.take(8))
        synchronized(lock) { ownCost = b }
        publish()
    }

    /** Reads each child whose `updatedAt` moved since its last read, two at a time. */
    private fun readChildren() {
        val images: Boolean
        val stale: List<ChildThread>
        synchronized(lock) {
            images = galleryOpen
            stale = children.filter { c ->
                val moved = childCosts[c.id]?.first != c.updatedAt || (images && childImages[c.id]?.first != c.updatedAt)
                moved && c.id !in reading
            }
            if (stale.isEmpty()) return
            reading += stale.map { it.id }
        }
        publish()
        for (child in stale) scope.launch {
            reads.withPermit {
                val payload = if (images) buildJsonObject { put("threadId", child.id) } else ThreadCost.sliceRequest(child.id)
                val projection = safely { request("orchestration.getThreadProjection", payload) as? JsonObject }
                synchronized(lock) {
                    reading -= child.id
                    if (projection == null) {
                        // A failed read keeps the last good figure and retries on the next open.
                        childCosts[child.id] = null to childCosts[child.id]?.second
                    } else {
                        childCosts[child.id] = child.updatedAt to ThreadCost.own(projection, child.model)
                        if (images) childImages[child.id] = child.updatedAt to ThreadGallery.collectProjection(child.id, projection, "")
                    }
                }
                if (images && projection != null) childImages[child.id]?.second?.let(::fetchCounts)
                publish()
            }
        }
    }

    /** Asks once per item how many output images the server kept (`orchestration.getTurnItem`). */
    private fun fetchCounts(collected: ThreadGallery.Collected) {
        val todo = synchronized(lock) { collected.candidates.filter { counts[it.key] == null && requested.add(it.key) } }
        for (c in todo) scope.launch {
            reads.withPermit {
                val item = safely {
                    (request("orchestration.getTurnItem", buildJsonObject { put("threadId", c.threadId); put("itemId", c.itemId) }) as? JsonObject)?.let { it.obj("item") ?: JsonObject(emptyMap()) }
                }
                synchronized(lock) {
                    if (item == null) requested -= c.key
                    else counts[c.key] = if (item.bool("outputOmitted") == true) 0 else Media.toolOutputImageCount(item["output"])
                }
                publish()
            }
        }
    }

    private fun publish() {
        val next = synchronized(lock) {
            val names = ThreadGallery.agentNames(children.map { ThreadGallery.Child(it.id, it.title, it.providerNative, it.order) })
            val lists = listOf(ThreadGallery.assemble(own, counts = counts)) +
                children.mapNotNull { c -> childImages[c.id]?.second?.let { ThreadGallery.assemble(it, names[c.id] ?: "Subagent", counts) } }
            val images = ThreadGallery.merge(lists, loadedHashes).filter { it.pixelKey !in failed }
            val byParent = children.groupBy { it.parentId }
            val cost = ownCost?.let { mine ->
                ThreadCost.breakdown(mine, threadId) { parent ->
                    byParent[parent].orEmpty().map { c ->
                        ThreadCost.Child(c.id, c.title, childCosts[c.id]?.second, reading = childCosts[c.id] == null && c.id in reading)
                    }
                }
            }
            State(images, !galleryOpen && ThreadGallery.unseen(images, lookedAt) > 0, cost)
        }
        if (next != _state.value) _state.value = next
    }

    private suspend fun <T> safely(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        /**
         * The child threads under [threadId], nested ones included, from the computer's subagent threads
         * ([subagents], by id). [records] are the open thread's subagent records: they say which direct
         * children the provider runs and the order they started; deeper ones follow in list order.
         */
        fun children(threadId: String, subagents: Map<String, ThreadSummary>, records: List<SubagentRecord>): List<ChildThread> {
            val byParent = subagents.values.groupBy { it.subagentOf }
            val recordIndex = HashMap<String, Int>()
            val origin = HashMap<String, String>()
            val model = HashMap<String, String>()
            records.forEachIndexed { i, r -> r.childThreadId?.let { recordIndex.putIfAbsent(it, i); origin[it] = r.origin; r.model?.let { m -> model[it] = m } } }
            val out = ArrayList<ChildThread>()
            val seen = hashSetOf(threadId)
            val queue = ArrayDeque(listOf(threadId))
            while (queue.isNotEmpty()) {
                val parent = queue.removeFirst()
                for (t in byParent[parent].orEmpty().sortedBy { it.id }) {
                    if (!seen.add(t.id)) continue
                    val order = recordIndex[t.id]?.toLong() ?: (records.size + out.size).toLong()
                    out += ChildThread(t.id, parent, t.title, t.updatedAt, origin[t.id] != "app_owned", order, model[t.id])
                    queue.addLast(t.id)
                }
            }
            return out
        }
    }
}
