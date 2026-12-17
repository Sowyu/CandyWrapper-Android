package org.anikodev.candywrapper.core.media

import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.str
import org.anikodev.candywrapper.core.model.TurnRow

/**
 * One picture in Redesign's image gallery, after CandyWrapper's `GalleryImage`
 * (Features/Thread/ThreadImageGallery.swift): what an agent of the thread looked at or showed.
 * [ref] loads it; [stored] is the server's kept copy of a viewed file (`tool-output-image` 0), which
 * outlives the file and loads first. [key] is the picture's identity whichever thread saw it.
 */
data class GalleryImage(
    val ref: ImageRef,
    val key: String,
    /** The thread whose agent saw it. */
    val threadId: String,
    /** "Main", "Subagent 2" or a delegated task's title. */
    val agent: String,
    /** The timeline row that showed it. */
    val entryId: String,
    val atMs: Long,
    /** The tool item that showed it, null for a reply's image. */
    val itemId: String? = null,
    val stored: ImageRef.Asset? = null,
    /** The SHA-256 of its bytes, once a download hashed them. */
    val contentHash: String? = null,
    /** How many times agents viewed these same bytes; the tile stands for all of them. */
    val views: Int = 1,
) {
    /** One tile per picture: the content when known, else the source. */
    val dedupeKey: String get() = contentHash?.let { "sha256:$it" } ?: key

    /** A file overwritten and viewed again, like a screenshot, gets a new time and so new pixels. */
    val pixelKey: String get() = "gallery:$key@$atMs"

    /** Where the tile loads from, in order: the server's copy, then the file, URL or tool output. */
    val attempts: List<ImageRef> get() = listOfNotNull(stored, ref)

    val name: String get() = when {
        ref is ImageRef.Direct && ref.url.startsWith("data:", ignoreCase = true) -> "Inline image"
        else -> ref.name.ifBlank { key.substringAfterLast('/') }
    }
}

/**
 * The gallery's rules, ported from CandyWrapper's `ThreadImageGallery`: collect a thread's images from
 * its rows, join the server's stored output counts, merge threads newest first with one tile per
 * picture, and name the child threads. Pure, so JUnit checks it.
 */
object ThreadGallery {
    /**
     * A tool item whose stored output may hold images the stream leaves out: every `dynamic_tool`
     * arrives with `outputOmitted` and no image blocks, while the server still serves them by item and
     * index. Its count comes from `orchestration.getTurnItem`, once per item.
     */
    data class Candidate(val threadId: String, val itemId: String, val entryId: String, val atMs: Long) {
        val key: String get() = itemKey(threadId, itemId)
    }

    data class Collected(val images: List<GalleryImage> = emptyList(), val candidates: List<Candidate> = emptyList())

    fun itemKey(threadId: String, itemId: String) = "$threadId|$itemId"

    private val TOOL_TYPES = setOf("dynamic_tool", "command_execution", "file_search", "file_change", "web_search")

    /**
     * Each row's share of [collect], kept by row instance: rows keep their instance while the item does
     * not change, so an update of the open thread reads only the rows that changed. It holds only the
     * rows of the last collect.
     */
    class Cache {
        internal var owner: String? = null
        internal var rows = HashMap<String, Pair<TurnRow, Collected>>()
    }

    /**
     * The images of one thread's rows, oldest first, and the tool items whose stored output may hold
     * more: items that viewed an image and tools named like screenshots. Inherited rows belong to the
     * parent thread, which collects them itself.
     */
    // ponytail: no toolSurface (browser and computer tools) in TurnRow, so those count only when named like a capture; keep the field if their screenshots go missing
    fun collect(threadId: String, rows: List<TurnRow>, agent: String, cache: Cache? = null): Collected {
        if (cache != null && cache.owner != "$threadId|$agent") { cache.owner = "$threadId|$agent"; cache.rows = HashMap() }
        val seen = HashMap<String, Pair<TurnRow, Collected>>()
        val images = ArrayList<GalleryImage>()
        val candidates = ArrayList<Candidate>()
        for (row in rows) {
            if (row.visibility != "local") continue
            val tool = row.type in TOOL_TYPES || row.viewedImagePath != null
            val reply = row.type == "assistant_message" && !row.streaming && row.text?.contains("![") == true
            if (!tool && !reply) continue
            val kept = cache?.rows?.get(row.id)?.takeIf { it.first === row }
            val part = kept?.second ?: collectRow(threadId, row, agent)
            images += part.images
            candidates += part.candidates
            if (cache != null) seen[row.id] = row to part
        }
        if (cache != null) cache.rows = seen
        return Collected(images, candidates)
    }

    private fun collectRow(threadId: String, row: TurnRow, agent: String): Collected {
        if (row.type == "assistant_message") {
            val images = markdownImages(row.text.orEmpty()).mapNotNull { (alt, src) ->
                val ref = Media.markdownImage(src, alt, threadId) ?: return@mapNotNull null
                val key = when (ref) {
                    is ImageRef.Asset -> "media-file:" + ref.resource.str("path")
                    is ImageRef.Direct -> ref.url
                    is ImageRef.Local -> ref.key
                }
                GalleryImage(ref, key, threadId, agent, row.id, row.atMs)
            }
            return Collected(images)
        }
        val images = ArrayList<GalleryImage>()
        val viewed = row.viewedImagePath
        if (viewed != null) images += GalleryImage(Media.mediaFile(threadId, viewed), "media-file:$viewed", threadId, agent, row.id, row.atMs, row.id)
        // Claude's Read keeps no bytes: its image output is no block the server serves, so ingest strips it.
        val candidate = row.type == "dynamic_tool" && !row.running && row.title != "Read" && (viewed != null || looksLikeCapture(row.title))
        return Collected(images, if (candidate) listOf(Candidate(threadId, row.id, row.id, row.atMs)) else emptyList())
    }

    internal fun looksLikeCapture(name: String): Boolean {
        val lower = name.lowercase()
        return listOf("screenshot", "snapshot", "capture", "view_image", "viewimage").any { it in lower }
    }

    /** A child thread's images from its `orchestration.getThreadProjection` answer, as [collect] reads the open one. */
    fun collectProjection(threadId: String, projection: JsonObject, agent: String): Collected {
        val rows = projection.arr("visibleTurnItems").orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val visibility = o.str("visibility") ?: "local"
            if (visibility != "local" && o.str("sourceThreadId") != threadId) return@mapNotNull null
            o["item"]?.let { it as? JsonObject }?.let { TurnRow.fromItem(it) }
        }
        return collect(threadId, rows, agent)
    }

    private val IMAGE = Regex("""!\[([^\]\n]*)\]\(\s*<?([^)\s>]+)>?(?:\s+"[^"]*")?\s*\)""")

    /** `![alt](src "title")` as (alt, src), angle brackets dropped. */
    // ponytail: a regex, not the Markdown parser, as on the Mac; parse with Markdown if code blocks show false tiles
    fun markdownImages(text: String): List<Pair<String, String>> =
        if ("![" !in text) emptyList() else IMAGE.findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()

    /**
     * Joins the server's stored output image counts ([counts], by [itemKey]) to the collected images. A
     * viewed image whose item kept an output image loads that first; a candidate gets one tile per stored
     * image past the viewed one.
     */
    fun assemble(collected: Collected, agent: String? = null, counts: Map<String, Int>): List<GalleryImage> {
        val viewedItems = HashSet<String>()
        val images = collected.images.mapTo(ArrayList()) { image ->
            var out = if (agent != null) image.copy(agent = agent) else image
            val item = image.itemId
            if (item != null && image.key.startsWith("media-file:")) {
                val key = itemKey(image.threadId, item)
                viewedItems += key
                if ((counts[key] ?: 0) > 0) out = out.copy(stored = Media.toolOutput(image.threadId, item, 0))
            }
            out
        }
        for (c in collected.candidates) {
            val n = counts[c.key] ?: 0
            val first = if (c.key in viewedItems) 1 else 0
            for (index in first until n) {
                val ref = Media.toolOutput(c.threadId, c.itemId, index)
                images += GalleryImage(ref, ref.key, c.threadId, agent ?: images.firstOrNull()?.agent ?: "Main", c.entryId, c.atMs, c.itemId)
            }
        }
        return images
    }

    /**
     * The gallery: every thread's images newest first, one tile per picture, its newest view counting
     * the others. [loaded] adds hashes learned from downloads (by [GalleryImage.key]), so a server copy
     * and a tool output with the same bytes are one tile.
     */
    fun merge(lists: List<List<GalleryImage>>, loaded: Map<String, String> = emptyMap()): List<GalleryImage> {
        val all = lists.flatten().map { if (it.contentHash == null && loaded[it.key] != null) it.copy(contentHash = loaded[it.key]) else it }
            .withIndex().sortedWith(compareByDescending<IndexedValue<GalleryImage>> { it.value.atMs }.thenByDescending { it.index }).map { it.value }
        // A path seen before its hash is known shares the hash its other views carry.
        val hashByKey = HashMap<String, String>()
        for (image in all) image.contentHash?.let { hashByKey[image.key] = it }
        val index = HashMap<String, Int>()
        val out = ArrayList<GalleryImage>()
        for (raw in all) {
            val image = if (raw.contentHash == null && hashByKey[raw.key] != null) raw.copy(contentHash = hashByKey[raw.key]) else raw
            val at = index[image.dedupeKey]
            if (at != null) { out[at] = out[at].copy(views = out[at].views + image.views); continue }
            index[image.dedupeKey] = out.size
            out += image
        }
        return out
    }

    /** A child thread as the gallery names it. [order] is when it started, or its place among its siblings. */
    data class Child(val id: String, val title: String, val providerNative: Boolean, val order: Long)

    /** Provider subagents count up in the order they started; delegated tasks keep their titles. */
    fun agentNames(children: List<Child>): Map<String, String> {
        var n = 0
        val names = HashMap<String, String>()
        for (child in children.sortedBy { it.order }) {
            names[child.id] = if (child.providerNative) "Subagent ${++n}" else child.title.ifEmpty { "Task" }
        }
        return names
    }

    /** The button's dot: images an agent looked at after [sinceMs], the last time the gallery closed or the thread opened. */
    fun unseen(images: List<GalleryImage>, sinceMs: Long): Int = images.count { it.atMs > sinceMs }

    /** A tile's caption: "Subagent 2 · 3m", ending in "2×" for a picture viewed twice; [long] says "viewed 2×". */
    fun caption(image: GalleryImage, ago: String, long: Boolean = false): String {
        val views = if (image.views > 1) (if (long) " · viewed ${image.views}×" else " · ${image.views}×") else ""
        return (if (ago.isEmpty()) image.agent else "${image.agent} · $ago") + views
    }
}
