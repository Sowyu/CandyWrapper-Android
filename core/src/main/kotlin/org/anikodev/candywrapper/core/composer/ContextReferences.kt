package org.anikodev.candywrapper.core.composer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A chip in the prompt: `![label](t3-context://v1/image/<id>)` or `[label](t3-context://v1/<kind>/<id>)`. */
data class ContextReference(val kind: String, val contextId: String, val label: String)

/** A reference as written in the prompt, with its UTF-16 range. */
data class ContextOccurrence(val kind: String, val contextId: String, val label: String, val image: Boolean, val start: Int, val end: Int)

/**
 * Inline context references (T3 shared `composerContextReferences.ts`, web
 * `lib/composerContextReferences.ts`; CandyWrapper `ComposerContext`). The prompt carries the chip as
 * Markdown and `message.dispatch` carries the record under `context.records`, bound by `contextId`.
 */
object ContextReferences {
    const val HREF_PREFIX = "t3-context://v1/"
    /** contracts `COMPOSER_CONTEXT_LABEL_MAX_CHARS`, in UTF-16 units. */
    const val LABEL_MAX = 200
    private val KIND = Regex("^[a-z][a-z0-9-]{0,39}$")
    private val ID = Regex("^[a-z0-9_-]{1,128}$", RegexOption.IGNORE_CASE)
    private val LINK = Regex("""(!?)\[([^\[\]\n]{0,512})\]\((${Regex.escape(HREF_PREFIX)}[^\s)]{1,200})\)""")
    private val FENCE_LINE = Regex("""^[ \t>]*(?:`{3,}|~{3,})[ \t\r]*$""")
    private val FENCE_OPEN = Regex("""^[ \t>]*(?:`{3,}|~{3,})""")

    fun href(kind: String, contextId: String) = "$HREF_PREFIX$kind/$contextId"

    fun parseHref(href: String): Pair<String, String>? {
        if (!href.startsWith(HREF_PREFIX)) return null
        val parts = href.substring(HREF_PREFIX.length).split('/')
        if (parts.size != 2 || !KIND.matches(parts[0]) || !ID.matches(parts[1])) return null
        return parts[0] to parts[1]
    }

    /** `sanitizeComposerContextLabel`: no brackets, backslashes or line breaks, single spaces, at most 200 units, never empty. */
    fun sanitizeLabel(label: String, kind: String): String {
        val normalized = label.replace(Regex("""[\[\]\\\r\n]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (normalized.length <= LABEL_MAX) return normalized.ifEmpty { kind }
        // ponytail: cuts at a code point, T3 also backs off to a grapheme boundary; add if emoji labels get split
        var end = LABEL_MAX
        if (Character.isHighSurrogate(normalized[end - 1]) && Character.isLowSurrogate(normalized[end])) end -= 1
        return normalized.substring(0, end).trimEnd().ifEmpty { kind }
    }

    /** `formatComposerContextReference`. */
    fun format(r: ContextReference): String =
        "${if (r.kind == "image") "!" else ""}[${sanitizeLabel(r.label, r.kind)}](${href(r.kind, r.contextId)})"

    /** `fnv1a64`: two 32-bit FNV-1a passes over UTF-16 units, forward and reversed with another basis. */
    internal fun fnv1a64(value: String): String {
        var forward = 0x811c9dc5.toInt()
        var reverse = 0x9dc5811c.toInt()
        for (i in value.indices) {
            forward = (forward xor value[i].code) * 0x01000193
            reverse = (reverse xor value[value.length - 1 - i].code) * 0x01000193
        }
        return "%08x%08x".format(forward, reverse)
    }

    /** `toComposerContextId`: a valid id passes through, anything else becomes a slug plus a hash. */
    fun contextId(producerId: String): String {
        if (ID.matches(producerId)) return producerId
        val slug = producerId.replace(Regex("[^a-zA-Z0-9_-]+"), "-").replace(Regex("^-+|-+$"), "").take(48)
        return "${slug.ifEmpty { "ctx" }}-${fnv1a64(producerId)}"
    }

    /** `toKindScopedComposerContextId`. */
    fun kindScopedId(kind: String, producerId: String) = contextId("${kind}_$producerId")

    /** An attachment's kind on the wire, as `ChatAttachment.type`. */
    fun attachmentKind(mimeType: String) = if (mimeType.startsWith("image/")) "image" else "file"

    /** The chip for a draft attachment (`imageContextReference` / `fileContextReference`). */
    fun attachment(draftId: String, name: String, mimeType: String): ContextReference {
        val kind = attachmentKind(mimeType)
        return ContextReference(kind, kindScopedId(kind, draftId), name)
    }

    /**
     * The draft with a voice note's chip and a visible ask to transcribe it, so an agent that gets only
     * the text still knows the file is speech to act on (the user on the phone, 2026-12-17).
     */
    fun withVoiceNote(draft: String, note: ContextReference): String {
        val chip = format(note)
        val base = draft.trimEnd()
        return if (base.isEmpty()) "$VOICE_ASK $chip" else "$base\n\n$VOICE_ASK $chip"
    }

    const val VOICE_ASK = "Transcribe this voice note and do what it says:"

    /** `ImageContextRecord` / `FileContextRecord` bound to the uploaded attachment's id. */
    fun attachmentRecord(contextId: String, attachmentId: String, name: String, mimeType: String, sizeBytes: Long): JsonObject {
        val kind = attachmentKind(mimeType)
        return buildJsonObject {
            put("version", 1)
            put("kind", kind)
            put("contextId", contextId)
            put("label", sanitizeLabel(name, kind))
            put("attachmentId", attachmentId)
            put("name", name)
            put("mimeType", mimeType)
            put("sizeBytes", sizeBytes)
        }
    }

    /** `OrchestrationMessageContext`, or null with no records, since `message.dispatch` omits the key then. */
    fun messageContext(records: List<JsonObject>): JsonObject? = if (records.isEmpty()) null else buildJsonObject {
        put("version", 1)
        put("records", buildJsonArray { records.forEach { add(it) } })
    }

    /** UTF-16 ranges of closed fenced code blocks; a reference inside one is code, not a chip. */
    private fun fences(text: String): List<IntRange> {
        // ponytail: closed fences only, T3 also skips inline code spans and parses list or quote nesting; add if refs in backticks show up
        val out = ArrayList<IntRange>()
        var open = -1
        var at = 0
        for (line in text.split('\n')) {
            if (open < 0 && FENCE_OPEN.containsMatchIn(line)) open = at
            else if (open >= 0 && FENCE_LINE.matches(line)) { out += open until at + line.length; open = -1 }
            at += line.length + 1
        }
        return out
    }

    /** `collectComposerContextReferences`. */
    fun occurrences(text: String): List<ContextOccurrence> {
        if (!text.contains(HREF_PREFIX)) return emptyList()
        val code = fences(text)
        return LINK.findAll(text).mapNotNull { m ->
            if (code.any { m.range.first in it }) return@mapNotNull null
            val (kind, id) = parseHref(m.groupValues[3]) ?: return@mapNotNull null
            ContextOccurrence(kind, id, sanitizeLabel(m.groupValues[2], kind), m.groupValues[1] == "!", m.range.first, m.range.last + 1)
        }.toList()
    }

    /** `collectInlineContextIds`. */
    fun ids(text: String): List<String> = occurrences(text).map { it.contextId }.distinct()

    /** `stripInlineContextReferences`. */
    fun strip(text: String): String {
        var out = text
        for (o in occurrences(text).asReversed()) out = out.removeRange(o.start, o.end)
        return out
    }

    /** `leadingBoundary`: a space unless the caret follows whitespace, a line break after a closing fence. */
    private fun leadingBoundary(text: String, start: Int): String {
        val lineStart = text.lastIndexOf('\n', start - 1) + 1
        if (FENCE_LINE.matches(text.substring(lineStart, start))) {
            // Text after a closing fence on its line keeps the block open and swallows the chip.
            val lineEnd = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            if (fences(text).any { it.last + 1 == lineEnd }) return "\n"
        }
        return if (start == 0 || text[start - 1].isWhitespace()) "" else " "
    }

    /** `inlineContextReferenceReplacement`: what replaces the selection, a single space after the chips. */
    fun replacement(text: String, start: Int, end: Int, refs: List<ContextReference>): Triple<Int, Int, String> {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        return Triple(s, if (text.getOrNull(e) == ' ') e + 1 else e, leadingBoundary(text, s) + refs.joinToString(" ", transform = ::format) + " ")
    }

    /** `insertInlineContextReference` for several chips at once: the new text and the caret after them. */
    fun insert(text: String, start: Int, end: Int, refs: List<ContextReference>): Pair<String, Int> {
        val (s, e, insert) = replacement(text, start, end, refs)
        return (text.substring(0, s) + insert + text.substring(e)) to s + insert.length
    }

    /** `removeInlineContextReference`: every chip for [contextId] and one space beside it. */
    fun remove(text: String, contextId: String): Pair<String, Int> {
        val found = occurrences(text).filter { it.contextId == contextId }
        if (found.isEmpty()) return text to text.length
        var out = text
        var cursor = text.length
        for (o in found.asReversed()) {
            var s = o.start
            var e = o.end
            if (out.getOrNull(e) == ' ') e += 1 else if (out.getOrNull(s - 1) == ' ') s -= 1
            out = out.removeRange(s, e)
            cursor = s
        }
        if (cursor >= out.length) { out = out.trimEnd(); cursor = out.length }
        return out to cursor
    }

    /** `middleTruncateAttachmentName`: at most [max] code points, the end kept since it holds the extension. */
    fun middleTruncate(name: String, max: Int = 36): String {
        val cps = name.codePoints().toArray()
        if (cps.size <= max) return name
        if (max <= 0) return ""
        if (max == 1) return "…"
        val available = max - 1
        val suffix = minOf(available - 1, if (available >= 18) 14 else (available + 1) / 2)
        fun str(a: IntArray) = String(a, 0, a.size)
        return str(cps.copyOfRange(0, available - suffix)) + "…" + str(cps.copyOfRange(cps.size - suffix, cps.size))
    }

    /**
     * A chip edits as one piece: an edit from [before] to [after] that cuts into a chip, like a
     * backspace at its end, takes the whole chip. Returns the new text and caret, or null when no chip
     * was cut.
     */
    fun wholeChipEdit(before: String, after: String): Pair<String, Int>? {
        if (before == after) return null
        val prefix = before.commonPrefixWith(after).length
        val suffix = minOf(before.length, after.length).minus(prefix).let { room -> before.commonSuffixWith(after).length.coerceAtMost(room) }
        var start = prefix
        var end = before.length - suffix
        val inserted = after.substring(prefix, after.length - suffix)
        var cut = false
        for (o in occurrences(before)) {
            val overlaps = if (start == end) o.start < start && start < o.end else o.start < end && start < o.end
            if (overlaps && (o.start < start || o.end > end)) {
                start = minOf(start, o.start); end = maxOf(end, o.end); cut = true
            }
        }
        if (!cut) return null
        return before.substring(0, start) + inserted + before.substring(end) to start + inserted.length
    }

    /** `ensureInlineContextReferences`: appends the chips the prompt lacks. */
    fun ensure(text: String, refs: List<ContextReference>): String {
        val have = ids(text).toMutableSet()
        var out = text
        for (r in refs) if (have.add(r.contextId)) out = insert(out, out.length, out.length, listOf(r)).first
        return out
    }
}
