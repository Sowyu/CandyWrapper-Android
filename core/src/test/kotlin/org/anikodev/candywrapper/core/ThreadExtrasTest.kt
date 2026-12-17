package org.anikodev.candywrapper.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.WireJson
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.str
import org.anikodev.candywrapper.core.media.GalleryImage
import org.anikodev.candywrapper.core.media.ImageRef
import org.anikodev.candywrapper.core.media.ThreadGallery
import org.anikodev.candywrapper.core.model.SubagentRecord
import org.anikodev.candywrapper.core.model.ThreadCost
import org.anikodev.candywrapper.core.model.ThreadSummary
import org.anikodev.candywrapper.core.model.TurnRow
import org.anikodev.candywrapper.core.sync.ThreadExtras

/** Redesign's header pill: the image gallery's collection and dedupe, the cost estimate and its subagent sums. */
class ThreadExtrasTest {
    private fun json(s: String) = WireJson.parseToJsonElement(s) as JsonObject

    private fun row(id: String, type: String, at: String, extra: String = "") = TurnRow.fromItem(json(
        """{"id":"$id","type":"$type","ordinal":1,"status":"completed","completedAt":"$at","updatedAt":"$at"$extra}""",
    ))!!

    // Gallery

    @Test
    fun collectsViewedImagesRepliesAndCaptureCandidates() {
        val rows = listOf(
            row("t1", "dynamic_tool", "2026-12-01T10:00:00Z", ""","toolName":"view_image","viewedImagePath":"/tmp/a.png""""),
            row("t2", "dynamic_tool", "2026-12-01T10:01:00Z", ""","toolName":"browser_screenshot""""),
            row("t3", "dynamic_tool", "2026-12-01T10:02:00Z", ""","toolName":"Read","title":"Read""""),
            row("m1", "assistant_message", "2026-12-01T10:03:00Z", ""","text":"Here: ![shot](/tmp/b.png) and ![web](https://x.test/c.png)""""),
            row("u1", "user_message", "2026-12-01T10:04:00Z", ""","text":"![no](/tmp/user.png)""""),
        )
        val c = ThreadGallery.collect("th", rows, "Main")
        assertEquals(listOf("media-file:/tmp/a.png", "media-file:/tmp/b.png", "https://x.test/c.png"), c.images.map { it.key })
        assertEquals(setOf("t1", "t2"), c.candidates.map { it.itemId }.toSet())
        assertTrue(c.images[2].ref is ImageRef.Direct)
    }

    @Test
    fun cacheReusesUnchangedRows() {
        val a = row("t1", "dynamic_tool", "2026-12-01T10:00:00Z", ""","viewedImagePath":"/tmp/a.png"""")
        val cache = ThreadGallery.Cache()
        val first = ThreadGallery.collect("th", listOf(a), "Main", cache)
        val second = ThreadGallery.collect("th", listOf(a), "Main", cache)
        assertTrue(first.images[0] === second.images[0])
    }

    @Test
    fun assembleAddsStoredCopiesAndToolOutputTiles() {
        val rows = listOf(
            row("t1", "dynamic_tool", "2026-12-01T10:00:00Z", ""","toolName":"view_image","viewedImagePath":"/tmp/a.png""""),
            row("t2", "dynamic_tool", "2026-12-01T10:01:00Z", ""","toolName":"screenshot""""),
        )
        val c = ThreadGallery.collect("th", rows, "Main")
        val images = ThreadGallery.assemble(c, counts = mapOf("th|t1" to 2, "th|t2" to 3))
        // The viewed file loads the server's copy first, and its item's second image gets its own tile.
        val viewed = images.first { it.key == "media-file:/tmp/a.png" }
        assertEquals("tool-output-image:th:t1:0", viewed.stored?.key)
        assertEquals(listOf("tool-output-image:th:t1:1", "tool-output-image:th:t2:0", "tool-output-image:th:t2:1", "tool-output-image:th:t2:2"),
            images.drop(1).map { it.key })
    }

    @Test
    fun mergeIsNewestFirstWithOneTilePerPicture() {
        fun img(key: String, at: Long, agent: String = "Main", hash: String? = null) =
            GalleryImage(ImageRef.Direct(key, key, key), key, "th", agent, "e", at, contentHash = hash)
        val merged = ThreadGallery.merge(
            listOf(
                listOf(img("a", 1), img("b", 2), img("a", 5)),
                listOf(img("c", 3, "Subagent 1"), img("d", 4, "Subagent 1")),
            ),
            loaded = mapOf("c" to "h1", "d" to "h1"),
        )
        assertEquals(listOf("a", "d", "b"), merged.map { it.key })
        assertEquals(listOf(2, 2, 1), merged.map { it.views })
        assertEquals(5, merged[0].atMs)
    }

    @Test
    fun namesProviderSubagentsInOrderAndTasksByTitle() {
        val names = ThreadGallery.agentNames(listOf(
            ThreadGallery.Child("b", "Second", true, 2),
            ThreadGallery.Child("t", "Fix the build", false, 1),
            ThreadGallery.Child("a", "First", true, 0),
        ))
        assertEquals(mapOf("a" to "Subagent 1", "b" to "Subagent 2", "t" to "Fix the build"), names)
    }

    // Cost

    private val projection = json(
        """{"thread":{"modelSelection":{"model":"claude-opus-5-5"}},
            "runs":[{"id":"r1","ordinal":1,"modelSelection":{"model":"claude-opus-5-5"}},{"id":"r2","ordinal":2,"modelSelection":{"model":"mystery-1"}}],
            "attempts":[{"id":"a1","runId":"r1"},{"id":"a2","runId":"r2"}],
            "nodes":[],
            "providerTurns":[
              {"runAttemptId":"a1","status":"completed","turnTokenUsage":{"inputTokens":1000000,"cachedInputTokens":500000,"cacheCreationTokens":100000,"outputTokens":100000}},
              {"runAttemptId":"a1","status":"completed","tokenUsage":{"inputTokens":200000,"outputTokens":0}},
              {"runAttemptId":"a1","status":"running","tokenUsage":{"inputTokens":9000000,"outputTokens":9000000}},
              {"runAttemptId":"a2","status":"completed","turnTokenUsage":{"inputTokens":10,"outputTokens":10}}]}""",
    )

    @Test
    fun ownPricesEndedTurnsByTheirRunsModel() {
        val b = ThreadCost.own(projection)
        // Opus 5.5: 400K uncached at $4, 500K cached at $0.20, 100K writes at $5, 100K output at $20, then a partial 200K input.
        assertEquals(1.6 + 0.1 + 0.5 + 2.0 + 0.8, b.usd, 1e-9)
        assertEquals(listOf("claude-opus-5-5"), b.models)
        assertEquals(listOf("mystery-1"), b.unpricedModels)
        assertEquals(1, b.partialTurns)
        assertTrue(b.isLowerBound)
        assertEquals("≥ $5.00", b.label)
    }

    @Test
    fun priceIgnoresContextTagAndDate() {
        assertNotNull(ThreadCost.price("claude-haiku-4-5-20251001"))
        assertNotNull(ThreadCost.price("claude-opus-5-5[1m]"))
        assertNull(ThreadCost.price("claude-unknown"))
    }

    @Test
    fun breakdownSumsNestedSubagentsAndWaitsForFirstReads() {
        val mine = ThreadCost.own(json("""{"runs":[],"attempts":[],"nodes":[],"providerTurns":[{"status":"completed","turnTokenUsage":{"inputTokens":1000000,"outputTokens":0}}]}"""), "claude-sonnet-5-5")
        assertEquals(2.0, mine.usd, 1e-9)
        val child = ThreadCost.own(json("""{"runs":[{"id":"r","ordinal":1,"modelSelection":{"model":"claude-haiku-5-5"}}],"attempts":[],"nodes":[{"id":"n","runId":"r"}],
            "providerTurns":[{"nodeId":"n","status":"completed","turnTokenUsage":{"inputTokens":0,"outputTokens":1000000}}]}"""))
        val tree = mapOf("root" to listOf("a"), "a" to listOf("b", "c"))
        val owns = mapOf("a" to child, "b" to child, "c" to null)
        fun kids(reading: Set<String>) = { p: String -> tree[p].orEmpty().map { ThreadCost.Child(it, "Agent $it", owns[it], it in reading) } }
        val b = ThreadCost.breakdown(mine, "root", kids(emptySet()))!!
        assertEquals(2.0 + 0.5 + 0.5, b.usd, 1e-9)
        assertEquals(listOf("Agent a", "Agent b"), b.subagents.map { it.title })
        assertEquals(1, b.subagentsUnread)
        assertNull(ThreadCost.breakdown(mine, "root", kids(setOf("c"))))
        assertEquals("$3.00", b.copy(subagentsUnread = 0).label)
    }

    @Test
    fun formatsMoneyAndTokens() {
        assertEquals("$0.0040", ThreadCost.money(0.004))
        assertEquals("$1.23", ThreadCost.money(1.234))
        assertEquals("804K", ThreadCost.tokensLabel(804_000.0))
        assertEquals("1.50M", ThreadCost.tokensLabel(1_500_000.0))
        assertEquals("999", ThreadCost.tokensLabel(999.0))
    }

    @Test
    fun sliceAsksForTheFourRecordArrays() {
        val s = ThreadCost.sliceRequest("th")
        assertEquals("th", s.str("threadId"))
        assertEquals(listOf("runs", "attempts", "nodes", "providerTurns"), s.arr("fields")!!.map { (it as kotlinx.serialization.json.JsonPrimitive).content })
    }

    // The controller

    private fun shell(id: String, parent: String, title: String) = ThreadSummary.fromShell(json(
        """{"id":"$id","projectId":"p","title":"$title","status":"completed","createdAt":"2026-12-01T09:00:00Z","updatedAt":"2026-12-01T10:00:00Z",
           "lineage":{"parentThreadId":"$parent","relationshipToParent":"subagent","rootThreadId":"root"}}""",
    ), envId = "mac")!!

    @Test
    fun childrenWalkNestedThreadsAndTellTasksFromSubagents() {
        val subs = listOf(shell("a", "root", "A"), shell("b", "a", "B"), shell("t", "root", "Task"), shell("x", "other", "X")).associateBy { it.id }
        val records = listOf(
            SubagentRecord.from(json("""{"id":"s1","childThreadId":"t","origin":"app_owned","status":"completed","title":"Task"}"""))!!,
            SubagentRecord.from(json("""{"id":"s2","childThreadId":"a","origin":"provider_native","status":"completed","title":"A"}"""))!!,
        )
        val kids = ThreadExtras.children("root", subs, records)
        assertEquals(listOf("a", "t", "b"), kids.map { it.id })
        assertEquals(listOf(true, false, true), kids.map { it.providerNative })
        assertEquals(listOf(1L, 0L), kids.take(2).map { it.order })
        assertEquals("a", kids[2].parentId)
    }

    @Test
    fun controllerReadsCostAndChildImagesThenMarksUnseen() = runBlocking {
        val asked = ArrayList<String>()
        val child = """{"runs":[],"attempts":[],"nodes":[],"providerTurns":[{"status":"completed","turnTokenUsage":{"inputTokens":0,"outputTokens":100000}}],
            "visibleTurnItems":[{"visibility":"local","item":{"id":"c1","type":"dynamic_tool","toolName":"view_image","viewedImagePath":"/tmp/child.png","ordinal":1,"status":"completed","completedAt":"2026-12-01T11:00:00Z","updatedAt":"2026-12-01T11:00:00Z"}}]}"""
        val request: suspend (String, JsonObject) -> JsonElement? = { method, params ->
            synchronized(asked) { asked += method + ":" + params.str("threadId") + (if (params["fields"] != null) ":slice" else "") }
            when {
                method == "orchestration.getTurnItem" -> json("""{"item":{"id":"x","type":"dynamic_tool","output":{"content":[]}}}""")
                params.str("threadId") == "root" -> json("""{"runs":[],"attempts":[],"nodes":[],"providerTurns":[{"status":"completed","turnTokenUsage":{"inputTokens":1000000,"outputTokens":0}}]}""")
                else -> json(child)
            }
        }
        var clock = ThreadSummary.time("2026-12-01T10:30:00Z")
        val extras = ThreadExtras("root", request, CoroutineScope(SupervisorJob() + Dispatchers.Default), now = { clock }, settleMs = 0)
        val kids = listOf(ThreadExtras.ChildThread("kid", "root", "Kid", 5, providerNative = true, order = 0, model = "claude-sonnet-5-5"))
        val rows = listOf(row("t1", "dynamic_tool", "2026-12-01T10:00:00Z", ""","viewedImagePath":"/tmp/a.png""""))
        extras.update(rows, running = false, updatedAt = 1, model = "claude-sonnet-5-5", children = kids)
        val priced = withTimeout(5_000) { extras.state.first { it.cost != null } }
        // Sonnet 5.5's 1M input at $2 and the child's 100K output at Sonnet's $10.
        assertEquals(3.0, priced.cost!!.usd, 1e-9)
        assertEquals(1, priced.images.size)
        assertFalse(priced.unseen)

        // Opening the gallery reads the child's whole projection for its images.
        extras.setGalleryOpen(true)
        val both = withTimeout(5_000) { extras.state.first { it.images.size == 2 } }
        assertEquals(listOf("Subagent 1", "Main"), both.images.map { it.agent })
        assertTrue(synchronized(asked) { "orchestration.getThreadProjection:kid" in asked && "orchestration.getThreadProjection:kid:slice" in asked })
        clock = ThreadSummary.time("2026-12-01T11:30:00Z")
        extras.setGalleryOpen(false)
        assertFalse(extras.state.value.unseen)

        // A newer image after the close lights the dot.
        val newer = rows + row("t2", "dynamic_tool", "2026-12-01T12:00:00Z", ""","viewedImagePath":"/tmp/new.png"""")
        extras.update(newer, running = false, updatedAt = 1, model = null, children = kids)
        assertTrue(withTimeout(5_000) { extras.state.first { it.images.size == 3 } }.unseen)

        // A tile whose every source failed leaves the gallery.
        extras.markFailed(extras.state.value.images.first())
        assertEquals(2, extras.state.value.images.size)
    }
}
