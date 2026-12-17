package org.anikodev.candywrapper.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.WireJson
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str
import org.anikodev.candywrapper.core.sync.Commands
import org.anikodev.candywrapper.core.sync.Delivery
import org.anikodev.candywrapper.core.sync.QueueRules
import org.anikodev.candywrapper.core.sync.ThreadProjection

class QueueTest {
    private fun json(s: String) = WireJson.parseToJsonElement(s) as JsonObject
    private fun shape(o: JsonObject) = JsonObject(o.filterKeys { it != "commandId" })

    /** The dispatched commands in 07-queue, recorded from CandyWrapper on a real `t3 serve`. */
    private val sent = Transcripts.load("07-queue")
        .filter { it.dir == "send" && it.body.str("tag") == "orchestration.dispatchCommand" }
        .map { it.body.obj("payload")!! }

    @Test
    fun queueCommandsMatchTheRecording() {
        val edit = sent.first { it.str("type") == "queued-run.edit" }
        assertEquals(shape(edit), shape(Commands.editQueued(edit.str("threadId")!!, edit.str("runId")!!, edit.str("text")!!)))
        val reorders = sent.filter { it.str("type") == "queued-run.reorder" }
        assertEquals(2, reorders.size)
        for (r in reorders) {
            assertEquals(shape(r), shape(Commands.reorderQueued(r.str("threadId")!!, r.str("runId")!!, r.str("beforeRunId"))))
        }
        assertEquals(json("""{"type":"queued-run.start","threadId":"t","runId":"r"}"""), shape(Commands.startQueued("t", "r")))
    }

    @Test
    fun recordedEditAndReorderReachTheStrip() {
        val frames = Transcripts.load("07-queue")
        val stream = Transcripts.requestId(frames, "orchestration.subscribeThread")!!
        val p = ThreadProjection(sent.first().str("threadId")!!)
        val texts = mutableListOf<List<String>>()
        for (values in Transcripts.chunks(frames, stream)) for (v in values) {
            p.apply(v as JsonObject)
            val now = p.queued().map { it.text }
            if (now.isNotEmpty() && now.none { it.isEmpty() } && now != texts.lastOrNull()) texts += now
        }
        // The edit lands as new text on the first queued message.
        assertTrue(texts.any { "Reply with one word: alpha2" in it }, texts.toString())
        // A reorder moved a later message ahead of the edited one.
        assertTrue(texts.any { it.size >= 2 && it.first() != "Reply with one word: alpha2" && "Reply with one word: alpha2" in it }, texts.toString())
    }

    @Test
    fun movesFollowThreadWorkflows() {
        val ids = listOf("a", "b", "c")
        assertNull(QueueRules.moves(listOf("a"), 0))
        assertEquals(QueueRules.Moves(up = null, down = QueueRules.Before("c")), QueueRules.moves(ids, 0))
        assertEquals(QueueRules.Moves(up = QueueRules.Before("a"), down = QueueRules.Before(null)), QueueRules.moves(ids, 1))
        assertEquals(QueueRules.Moves(up = QueueRules.Before("b"), down = null), QueueRules.moves(ids, 2))
    }

    @Test
    fun sendQueuesDuringARunUnlessSteerIsTheDefault() {
        assertEquals(Delivery.AUTO, QueueRules.delivery(running = false, alternate = false, steerByDefault = false))
        assertEquals(Delivery.AUTO, QueueRules.delivery(running = false, alternate = true, steerByDefault = true))
        assertEquals(Delivery.QUEUE, QueueRules.delivery(running = true, alternate = false, steerByDefault = false))
        assertEquals(Delivery.STEER, QueueRules.delivery(running = true, alternate = true, steerByDefault = false))
        assertEquals(Delivery.STEER, QueueRules.delivery(running = true, alternate = false, steerByDefault = true))
        assertEquals(Delivery.QUEUE, QueueRules.delivery(running = true, alternate = true, steerByDefault = true))
    }

    @Test
    fun pastThreeTwoShow() {
        assertEquals(3, QueueRules.visibleCount(3, showAll = false))
        assertEquals(2, QueueRules.visibleCount(4, showAll = false))
        assertEquals(4, QueueRules.visibleCount(4, showAll = true))
    }

    @Test
    fun queuedImagesComeFromTheMessage() {
        val p = ThreadProjection("t")
        p.apply(json("""{"kind":"event","sequence":1,"event":{"type":"run.updated","threadId":"t","payload":{"id":"r1","threadId":"t","status":"queued","queuePosition":1,"userMessageId":"m1","ordinal":1}}}"""))
        p.apply(json("""{"kind":"event","sequence":2,"event":{"type":"message.updated","threadId":"t","payload":{"id":"m1","threadId":"t","role":"user","text":"look",
            "attachments":[{"type":"image","id":"img1","name":"a.png","mimeType":"image/png","sizeBytes":3},{"type":"file","id":"f1","name":"b.txt","mimeType":"text/plain","sizeBytes":3}]}}}"""))
        val q = p.queued().single()
        assertEquals("look", q.text)
        assertEquals(listOf("img1"), q.images.map { it.id })
    }
}
