package org.anikodev.candywrapper.core.media

import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.long
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str

/** contracts `ChatAttachment` (chatAttachment.ts:149-218): an image or file on a message. */
@Serializable
data class ChatAttachment(val type: String, val id: String, val name: String, val mimeType: String, val sizeBytes: Long = 0) {
    /** Drawn as a picture: an image, or a file whose type is an image (T3 previews both). */
    val isImage: Boolean get() = type == "image" || Media.isRasterMime(mimeType)

    companion object {
        fun from(o: JsonObject): ChatAttachment? = ChatAttachment(
            type = o.str("type") ?: return null,
            id = o.str("id") ?: return null,
            name = o.str("name").orEmpty(),
            mimeType = o.str("mimeType").orEmpty(),
            sizeBytes = o.long("sizeBytes") ?: 0,
        )

        fun list(o: JsonObject): List<ChatAttachment> = o.arr("attachments").orEmpty().mapNotNull { (it as? JsonObject)?.let(::from) }
    }
}

/**
 * An image the thread shows. [key] is the image's identity for the caches, never the signed URL,
 * which changes every hour. An [Asset] is fetched through a signed `assets.createUrl` URL
 * (protocol.md 9.7); a [Direct] one is a plain http(s) or `data:` URL from Markdown. A [Local] one
 * is on the phone, a picked, pasted or stashed image waiting in the composer, read through its
 * `content:` or `file:` [uri].
 */
sealed interface ImageRef {
    val key: String
    val name: String

    data class Asset(override val key: String, override val name: String, val resource: JsonObject) : ImageRef
    data class Direct(override val key: String, override val name: String, val url: String) : ImageRef
    data class Local(override val key: String, override val name: String, val uri: String) : ImageRef
}

/** A signed asset URL, relative to the environment's HTTP base, and the image size the server read from its header. */
data class AssetUrl(val relativeUrl: String, val expiresAtMs: Long, val width: Int = 0, val height: Int = 0) {
    companion object {
        fun from(o: JsonObject): AssetUrl? = AssetUrl(
            relativeUrl = o.str("relativeUrl") ?: return null,
            expiresAtMs = o.long("expiresAt") ?: 0,
            width = o.obj("imageDimensions")?.long("width")?.toInt() ?: 0,
            height = o.obj("imageDimensions")?.long("height")?.toInt() ?: 0,
        )
    }
}

/**
 * Signed URLs by image key, reused until five minutes before they expire, so scrolling back to an
 * image does not ask the computer again. [mint] runs `assets.createUrl`.
 */
class AssetUrls(private val now: () -> Long = System::currentTimeMillis, private val mint: suspend (JsonObject) -> AssetUrl) {
    private val cache = ConcurrentHashMap<String, AssetUrl>()

    suspend fun get(ref: ImageRef.Asset): AssetUrl {
        cache[ref.key]?.takeIf { it.expiresAtMs - now() > MARGIN_MS }?.let { return it }
        return mint(ref.resource).also { cache[ref.key] = it }
    }

    /** The server's size for an image already minted, for sizing its box before the bytes arrive. */
    fun size(key: String): Pair<Int, Int>? = cache[key]?.takeIf { it.width > 0 && it.height > 0 }?.let { it.width to it.height }

    private companion object {
        const val MARGIN_MS = 5 * 60_000L
    }
}

/** What a source shows as: a picture, a player or a page. */
enum class MediaKind(val label: String) { IMAGE("Image"), VIDEO("Video"), AUDIO("Audio"), HTML("Page") }

/**
 * Something the chat plays or shows. [ref] says where the bytes come from (an [ImageRef.Asset] is
 * signed through `assets.createUrl`, an [ImageRef.Direct] loads as is). [copyText] is the path or
 * URL as written, for Copy; null for attachments and `data:` URLs.
 */
data class MediaItem(val kind: MediaKind, val ref: ImageRef, val mimeType: String, val copyText: String?) {
    val key: String get() = ref.key
    val name: String get() = ref.name
}

object Media {
    /** contracts `PROVIDER_SEND_TURN_SUPPORTED_IMAGE_MIME_TYPES`, the raster types T3 previews inline. */
    private val RASTER = setOf("image/gif", "image/jpeg", "image/png", "image/webp")
    private val RASTER_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp")

    fun isRasterMime(mime: String) = mime.lowercase() in RASTER

    fun isRasterPath(path: String) = path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in RASTER_EXTENSIONS

    /** A message attachment, served inline with its real name and type. */
    fun attachment(a: ChatAttachment) = ImageRef.Asset("attachment:${a.id}", a.name, buildJsonObject {
        put("_tag", "attachment")
        put("attachmentId", a.id)
        if (a.name.isNotBlank()) put("fileName", a.name.take(255))
        if (a.mimeType.isNotBlank()) put("mimeType", a.mimeType.take(100))
        put("disposition", "inline")
    })

    /** A page an agent published with `html_render`, served inline as HTML (CandyWrapper `webAssetURL`). */
    fun htmlPage(page: org.anikodev.candywrapper.core.model.HtmlPage) =
        MediaItem(MediaKind.HTML, attachment(ChatAttachment("file", page.attachmentId, page.fileName, "text/html")), "text/html", null)

    /** A file on the computer: absolute, or relative to the thread's workspace (contracts `media-file`). */
    fun mediaFile(threadId: String, path: String) = ImageRef.Asset("media-file:$threadId:$path", path.substringAfterLast('/'), buildJsonObject {
        put("_tag", "media-file")
        put("threadId", threadId)
        put("path", path)
    })

    /** The [index]th image of a tool's stored output (contracts `tool-output-image`). */
    fun toolOutput(threadId: String, itemId: String, index: Int) = ImageRef.Asset("tool-output-image:$threadId:$itemId:$index", "Tool output ${index + 1}", buildJsonObject {
        put("_tag", "tool-output-image")
        put("threadId", threadId)
        put("itemId", itemId)
        put("index", index)
    })

    /** A file the workspace serves with its folder, so a page's relative CSS, scripts and images load (contracts `workspace-file`). */
    fun workspaceFile(threadId: String, path: String) = ImageRef.Asset("workspace-file:$threadId:$path", path.substringAfterLast('/'), buildJsonObject {
        put("_tag", "workspace-file")
        put("threadId", threadId)
        put("path", path)
    })

    /** Where a Markdown source points: a URL the phone loads itself, or a path on the computer. */
    private sealed interface Source {
        data class Direct(val url: String) : Source
        data class HostPath(val path: String, val absolute: Boolean) : Source
    }

    /**
     * shared `classifyMarkdownImageSource`: http(s) and `data:` load directly, host paths go
     * through the computer, anything else (other schemes, `~/`, fragments) is blocked and null.
     */
    private fun classify(src: String): Source? {
        var source = src.trim()
        if (source.startsWith("<") && source.endsWith(">")) source = source.substring(1, source.length - 1)
        if (source.isEmpty() || source.startsWith("#") || source.startsWith("?")) return null
        val lower = source.lowercase()
        if (lower.startsWith("http:") || lower.startsWith("https:") || lower.startsWith("data:")) return Source.Direct(source)
        if (source.startsWith("//")) return Source.Direct("https:$source")
        var path = if (lower.startsWith("file://")) source.substring(7) else source
        path = path.substringBefore('?').substringBefore('#')
        path = runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
        if (Regex("^/[A-Za-z]:[/\\\\]").containsMatchIn(path)) path = path.drop(1)
        if (path.isEmpty()) return null
        val absolute = path.startsWith("/") || Regex("^[A-Za-z]:[/\\\\]").containsMatchIn(path)
        if (!absolute && (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(path) || path.startsWith("~/") || path.startsWith("~\\"))) return null
        return Source.HostPath(path, absolute)
    }

    /**
     * Where a Markdown image's bytes come from (client-runtime `classifyMarkdownImageSource`):
     * http(s) and `data:image/` load directly, host paths become `media-file` assets, anything else
     * is blocked and returns null. Relative paths resolve against the thread's workspace on the server.
     */
    fun markdownImage(src: String, alt: String, threadId: String?): ImageRef? {
        val source = classify(src) ?: return null
        val name = alt.ifBlank { src.trim().removeSurrounding("<", ">").substringAfterLast('/').substringBefore('?') }
        return when (source) {
            is Source.Direct -> if (source.url.lowercase().let { it.startsWith("data:") && !it.startsWith("data:image/") }) null else ImageRef.Direct(source.url, name, source.url)
            is Source.HostPath -> threadId?.let { mediaFile(it, source.path) }
        }
    }

    /**
     * What `![alt](src)` shows (ChatMarkdown.tsx `img`, client-runtime `resolveMediaSource`): a
     * video or audio file by its extension or `data:` type plays, anything else is an image, as T3
     * treats an embed without a known extension. Null when the source is blocked.
     */
    fun markdownEmbed(src: String, alt: String, threadId: String?): MediaItem? {
        val source = classify(src) ?: return null
        val mime = mimeOfSource(source)
        val kind = mime?.let(::kindOfMime)?.takeIf { it == MediaKind.VIDEO || it == MediaKind.AUDIO } ?: MediaKind.IMAGE
        if (kind == MediaKind.IMAGE) return markdownImage(src, alt, threadId)?.let { MediaItem(MediaKind.IMAGE, it, mime ?: "image/*", copyText(source)) }
        return item(source, kind, mime!!, alt, threadId)
    }

    /**
     * A link that points at a video, audio or HTML file (`[demo](out/demo.mp4)`), which the chat
     * shows as a player under its paragraph. Other links, images included, stay links.
     */
    fun markdownLink(href: String, label: String, threadId: String?): MediaItem? {
        val source = classify(href) ?: return null
        if (source is Source.Direct && source.url.startsWith("data:", ignoreCase = true)) return null
        val mime = mimeOfSource(source) ?: return null
        val kind = kindOfMime(mime)?.takeIf { it != MediaKind.IMAGE } ?: return null
        return item(source, kind, mime, label, threadId)
    }

    /** The media links of a paragraph's spans, each source once, in order. */
    fun linkedMedia(spans: List<org.anikodev.candywrapper.core.markdown.MdSpan>, threadId: String?): List<MediaItem> =
        spans.asSequence().filter { it.link != null && it.style and org.anikodev.candywrapper.core.markdown.MdSpan.IMAGE == 0 }
            .mapNotNull { markdownLink(it.link!!, "", threadId) }.distinctBy { it.ref.key }.toList()

    private fun item(source: Source, kind: MediaKind, mime: String, alt: String, threadId: String?): MediaItem? = when (source) {
        is Source.Direct -> {
            val name = alt.ifBlank { fileNameOf(source.url) ?: kind.label }
            MediaItem(kind, ImageRef.Direct(source.url, name, source.url), mime, copyText(source))
        }
        is Source.HostPath -> threadId?.let {
            // A page's relative CSS and scripts load only when the workspace serves its folder.
            val ref = if (kind == MediaKind.HTML && !source.absolute) workspaceFile(it, source.path) else mediaFile(it, source.path)
            MediaItem(kind, ref, mime, source.path)
        }
    }

    private fun copyText(source: Source) = when (source) {
        is Source.Direct -> source.url.takeUnless { it.startsWith("data:", ignoreCase = true) }
        is Source.HostPath -> source.path
    }

    private fun fileNameOf(url: String): String? =
        url.substringBefore('#').substringBefore('?').substringAfterLast('/').let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }.takeIf { it.isNotBlank() }

    private fun mimeOfSource(source: Source): String? = when (source) {
        is Source.Direct -> {
            Regex("^data:((?:image|video|audio)/[\\w.+-]+)[;,]", RegexOption.IGNORE_CASE).find(source.url)?.let { return it.groupValues[1].lowercase() }
            fileNameOf(source.url)?.let(::mimeOfName)
        }
        is Source.HostPath -> mimeOfName(source.path.substringAfterLast('/').substringAfterLast('\\'))
    }

    /** shared `mediaMimeTypeFromExtension`, `audioMimeTypeFromExtension` and the browser types: the type a file name implies. */
    fun mimeOfName(name: String): String? {
        val dot = name.lastIndexOf('.')
        if (dot < 0) return null
        return EXTENSION_MIME[name.substring(dot + 1).lowercase()]
    }

    fun kindOfMime(mime: String): MediaKind? {
        val m = mime.substringBefore(';').trim().lowercase()
        return when {
            m.startsWith("image/") -> MediaKind.IMAGE
            m.startsWith("video/") && m !in GENERIC -> MediaKind.VIDEO
            m.startsWith("audio/") -> MediaKind.AUDIO
            m == "text/html" || m == "application/xhtml+xml" -> MediaKind.HTML
            else -> null
        }
    }

    /**
     * How a message attachment shows (TimelineUserMessageRow.tsx, shared `videoMimeType` and
     * `filePreviewKind`): a known type decides, a generic or missing one falls back to the name.
     */
    fun attachmentKind(a: ChatAttachment): MediaKind? {
        if (a.isImage) return MediaKind.IMAGE
        val mime = a.mimeType.substringBefore(';').trim().lowercase()
        if (mime.isNotEmpty() && mime !in GENERIC) return kindOfMime(mime)?.takeIf { it != MediaKind.IMAGE }
        return mimeOfName(a.name)?.let(::kindOfMime)?.takeIf { it != MediaKind.IMAGE }
    }

    /** A message attachment as something to play or show, or null for a plain file. */
    fun attachmentMedia(a: ChatAttachment): MediaItem? {
        val kind = attachmentKind(a)?.takeIf { it != MediaKind.IMAGE } ?: return null
        val mime = a.mimeType.substringBefore(';').trim().lowercase().takeIf { it.isNotEmpty() && it !in GENERIC } ?: mimeOfName(a.name) ?: return null
        return MediaItem(kind, attachment(a.copy(mimeType = mime)), mime, null)
    }

    /** shared image.ts `GENERIC_MIME_TYPES`: labels that say nothing about the content. */
    private val GENERIC = setOf("application/octet-stream", "binary/octet-stream", "application/unknown", "video/mp2t", "video/vnd.dlna.mpeg-tts")

    /** shared mediaPreview.ts, video.ts and filePreview.ts extension tables (images, videos, audio, HTML). */
    private val EXTENSION_MIME = mapOf(
        "apng" to "image/apng", "avif" to "image/avif", "bmp" to "image/bmp", "heic" to "image/heic", "heif" to "image/heif",
        "gif" to "image/gif", "ico" to "image/x-icon", "jfif" to "image/jpeg", "jpeg" to "image/jpeg", "jpg" to "image/jpeg",
        "png" to "image/png", "svg" to "image/svg+xml", "tif" to "image/tiff", "tiff" to "image/tiff", "webp" to "image/webp",
        "avi" to "video/x-msvideo", "m2t" to "video/mp2t", "m2ts" to "video/mp2t", "m4v" to "video/mp4", "mkv" to "video/x-matroska",
        "mov" to "video/quicktime", "mp4" to "video/mp4", "ogv" to "video/ogg", "webm" to "video/webm",
        "mp3" to "audio/mpeg", "wav" to "audio/wav", "ogg" to "audio/ogg", "oga" to "audio/ogg", "flac" to "audio/flac",
        "aac" to "audio/aac", "m4a" to "audio/mp4", "opus" to "audio/ogg", "aiff" to "audio/aiff", "weba" to "audio/webm",
        "htm" to "text/html", "html" to "text/html",
    )

    /**
     * shared `toolOutputImages`: the readable images of a tool's output (a block, a list of blocks,
     * or an MCP result's `content`), at most 8. Their order is the asset index.
     */
    fun toolOutputImageCount(output: JsonElement?): Int {
        val blocks: List<JsonElement> = when (output) {
            is JsonArray -> output
            is JsonObject -> output.arr("content") ?: listOf(output)
            else -> return 0
        }
        return minOf(8, blocks.count { (it as? JsonObject)?.let(::isReadableImage) == true })
    }

    /** `readToolOutputImage`: an MCP `{type: image, data, mimeType}` or Anthropic base64 `source` of a raster type. */
    fun isReadableImage(block: JsonObject): Boolean {
        if (block.str("type") != "image") return false
        val source = block.obj("source")
        if (source != null && source.str("type") != "base64") return false
        val mime = (if (source != null) source.str("media_type") else block.str("mimeType")) ?: return false
        return isRasterMime(mime)
    }

    /**
     * The box an image takes before its bytes arrive: its natural size scaled to fit [maxW] by
     * [maxH], ratio kept, never enlarged. Unknown sizes take T3's 16:9 loading slot.
     */
    fun fit(width: Int, height: Int, maxW: Float, maxH: Float): Pair<Float, Float> {
        if (width <= 0 || height <= 0) return maxW to maxW * 9f / 16f
        val scale = minOf(1f, maxW / width, maxH / height)
        return width * scale to height * scale
    }
}
