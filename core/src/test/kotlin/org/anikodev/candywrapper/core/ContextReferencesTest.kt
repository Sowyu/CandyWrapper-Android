package org.anikodev.candywrapper.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.anikodev.candywrapper.core.composer.ContextReference
import org.anikodev.candywrapper.core.composer.ContextReferences as R
import org.anikodev.candywrapper.core.json.str
import org.anikodev.candywrapper.core.sync.Commands
import org.anikodev.candywrapper.core.sync.UploadedAttachment

/** T3's inline context references (`composerContextReferences.ts`): format, insertion at the caret, removal and the wire record. */
class ContextReferencesTest {
    private val img = R.attachment("d1", "shot.png", "image/png")
    private val doc = R.attachment("d2", "notes.txt", "text/plain")

    @Test fun aVoiceNoteCarriesAVisibleAskToTranscribeIt() {
        val note = R.attachment("v1", "Voice note.m4a", "audio/mp4")
        val alone = R.withVoiceNote("  ", note)
        assertEquals("${R.VOICE_ASK} ${R.format(note)}", alone)
        assertEquals("Fix the header\n\n${R.VOICE_ASK} ${R.format(note)}", R.withVoiceNote("Fix the header\n", note))
        assertEquals(listOf(note.contextId), R.ids(alone))
    }

    @Test fun formatsLikeT3AndTheMac() {
        assertEquals("![shot.png](t3-context://v1/image/image_d1)", R.format(img))
        assertEquals("[notes.txt](t3-context://v1/file/file_d2)", R.format(doc))
        assertEquals("[a b c](t3-context://v1/file/x)", R.format(ContextReference("file", "x", " a[b]\n c ")))
        assertEquals("file", R.sanitizeLabel(" [] ", "file"))
        assertEquals(200, R.sanitizeLabel("x".repeat(300), "file").length)
        // The cut never splits a surrogate pair.
        assertEquals(199, R.sanitizeLabel("x".repeat(199) + "😀" + "y", "file").length)
    }

    @Test fun idsHashLikeT3() {
        // Values from T3's fnv1a64 run under Node.
        assertEquals("dca5a391a21fd346", R.fnv1a64("image_a b.png"))
        assertEquals("633e772603c2f58d", R.fnv1a64("thread_x/y"))
        assertEquals("6c0b6c4452eb94af", R.fnv1a64("é"))
        assertEquals("image_d1", R.kindScopedId("image", "d1"))
        assertEquals("image_a-b-png-dca5a391a21fd346", R.kindScopedId("image", "a b.png"))
        assertEquals("image_0f3a-uuid", R.attachment("0f3a-uuid", "a.png", "image/png").contextId)
    }

    @Test fun insertsAtTheCaretWithT3Spacing() {
        val chip = R.format(img)
        // Mid-word caret: a space before, one after.
        assertEquals("look $chip at this" to 5 + chip.length + 1, R.insert("look at this", 4, 4, listOf(img)))
        // After whitespace no extra space, and the following space is reused.
        assertEquals("look $chip at", R.insert("look  at", 5, 5, listOf(img)).first)
        assertEquals("$chip ", R.insert("", 0, 0, listOf(img)).first)
        // Several chips join with spaces; a selection is replaced.
        assertEquals("a ${R.format(img)} ${R.format(doc)} c", R.insert("a XX c", 2, 4, listOf(img, doc)).first)
        // After a closing fence the chip starts a new line; after an opening one it stays on the line.
        assertEquals("```\ncode\n```\n$chip ", R.insert("```\ncode\n```", 12, 12, listOf(img)).first)
        assertEquals("``` $chip \ncode\n```", R.insert("```\ncode\n```", 3, 3, listOf(img)).first)
    }

    @Test fun collectsStripsAndRemoves() {
        val text = "see ${R.format(img)} and ${R.format(doc)} then ${R.format(img)}"
        assertEquals(listOf("image_d1", "file_d2"), R.ids(text))
        assertEquals("see  and  then ", R.strip(text))
        val (removed, cursor) = R.remove(text, "image_d1")
        assertEquals("see and ${R.format(doc)} then", removed)
        assertEquals(4, cursor)
        assertEquals("x" to 1, R.remove("x", "image_d1"))
        // Inside a fenced block it is code, not a chip.
        assertEquals(emptyList(), R.ids("```\n${R.format(img)}\n```"))
    }

    @Test fun truncatesNamesLikeT3() {
        assertEquals("short.png", R.middleTruncate("short.png"))
        val cut = R.middleTruncate("a-very-long-screenshot-name-from-yesterday.png")
        assertEquals(36, cut.length)
        assertEquals("a-very-long-screensho…-yesterday.png", cut)
    }

    @Test fun aChipEditsAsOnePiece() {
        val chip = R.format(img)
        val text = "a $chip b"
        // Backspace at the chip's end takes all of it.
        assertEquals("a  b" to 2, R.wholeChipEdit(text, text.removeRange(1 + chip.length, 2 + chip.length)))
        // Typing beside it or deleting plain text leaves it alone.
        assertEquals(null, R.wholeChipEdit(text, "a ${chip}x b"))
        assertEquals(null, R.wholeChipEdit(text, " $chip b"))
        // A selection across part of it takes the chip and keeps what was typed.
        assertEquals("aZ b" to 2, R.wholeChipEdit(text, "aZ" + text.substring(5)))
    }

    @Test fun ensureAppendsOnlyMissingChips() {
        val start = "hi ${R.format(img)} "
        assertEquals("$start${R.format(doc)} ", R.ensure(start, listOf(img, doc)))
        assertEquals(start, R.ensure(start, listOf(img)))
    }

    @Test fun dispatchCarriesTheRecordsBoundToUploads() {
        val text = "look ${R.format(img)} "
        val c = Commands.sendMessage("t", text, listOf(
            UploadedAttachment("up-1", "shot.png", "image/png", 10, img.contextId),
            UploadedAttachment("up-2", "old.png", "image/png", 5),
        ))
        assertEquals(text, c.str("text"))
        val context = c["context"]!!.jsonObject
        assertEquals("1", context["version"].toString())
        val record = context["records"]!!.jsonArray.single() as JsonObject
        assertEquals("image", record.str("kind"))
        assertEquals("image_d1", record.str("contextId"))
        assertEquals("up-1", record.str("attachmentId"))
        assertEquals("shot.png", record.str("label"))
        assertEquals("image/png", record.str("mimeType"))
        assertEquals("10", record["sizeBytes"].toString())
        assertEquals(setOf("version", "kind", "contextId", "label", "attachmentId", "name", "mimeType", "sizeBytes"), record.keys)
        // No chips, no key (`optional`, protocol.md 3).
        assertFalse("context" in Commands.sendMessage("t", "hi", listOf(UploadedAttachment("u", "a.png", "image/png", 1))))
        val launch = Commands.launchThread("t", "p", org.anikodev.candywrapper.core.model.ModelSelection("codex", "m"), "full-access", "default",
            kotlinx.serialization.json.buildJsonObject {}, text, listOf(UploadedAttachment("up-1", "shot.png", "image/png", 10, img.contextId)))
        assertEquals("image_d1", launch["initialMessage"]!!.jsonObject["context"]!!.jsonObject["records"]!!.jsonArray.single().jsonObject.str("contextId"))
    }
}
