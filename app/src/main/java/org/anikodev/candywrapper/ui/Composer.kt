package org.anikodev.candywrapper.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.roundToIntRect
import org.anikodev.candywrapper.core.composer.ContextReference
import org.anikodev.candywrapper.core.composer.ContextReferences
import org.anikodev.candywrapper.core.composer.SlashAction
import org.anikodev.candywrapper.core.composer.SlashItem
import org.anikodev.candywrapper.core.composer.SlashMenu
import org.anikodev.candywrapper.core.composer.SlashTrigger
import android.webkit.MimeTypeMap
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.anikodev.candywrapper.core.media.ImageRef
import org.anikodev.candywrapper.core.media.Media
import org.anikodev.candywrapper.core.media.MediaKind
import org.anikodev.candywrapper.core.media.MediaItem
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.interaction.collectIsPressedAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.anikodev.candywrapper.core.model.ModelSelection
import org.anikodev.candywrapper.core.model.OptionValue
import org.anikodev.candywrapper.core.model.ServerInfo
import org.anikodev.candywrapper.core.model.Ultrathink

/** The thread's model and modes as the composer shows them. */
data class ComposerSettings(val model: ModelSelection?, val runtimeMode: String, val interactionMode: String)

/**
 * An image, file or voice note picked for the next message, read when it is sent. [id] is the
 * draft's id for it, which names its chip in the prompt.
 */
data class PickedFile(val uri: Uri, val name: String, val mimeType: String, val sizeBytes: Long, val id: String = UUID.randomUUID().toString()) {
    /** Its chip in the prompt (`imageContextReference` / `fileContextReference`). */
    val reference: ContextReference get() = ContextReferences.attachment(id, name, mimeType)
    /** Drawn as a thumbnail pill; anything else keeps the file chip. */
    val isImage: Boolean get() = Media.isRasterMime(mimeType)
    val ref: ImageRef.Local get() = ImageRef.Local("local:$uri", name, uri.toString())
    /** A video, sound or page, which the composer plays or opens instead of a plain chip. */
    val media: MediaItem? get() = (Media.kindOfMime(mimeType) ?: Media.mimeOfName(name)?.let(Media::kindOfMime))
        ?.takeIf { it != MediaKind.IMAGE }?.let { MediaItem(it, ref, mimeType, null) }
}

/** A chip edits as one piece: a backspace or selection that cuts into one removes all of it. */
private val WholeChips = InputTransformation {
    val before = originalText.toString()
    if (!before.contains(ContextReferences.HREF_PREFIX)) return@InputTransformation
    ContextReferences.wholeChipEdit(before, toString())?.let { (next, cursor) -> replace(0, length, next); selection = TextRange(cursor) }
}

/** The field shows each reference as its name on a tint (T3's inline chip); the prompt keeps the Markdown. */
private fun chipsAsLabels(style: SpanStyle) = OutputTransformation {
    val text = toString()
    if (!text.contains(ContextReferences.HREF_PREFIX)) return@OutputTransformation
    for (o in ContextReferences.occurrences(text).asReversed()) {
        val label = "\u00A0" + ContextReferences.middleTruncate(o.label) + "\u00A0"
        replace(o.start, o.end, label)
        addStyle(style, o.start, o.start + label.length)
    }
}

/**
 * The composer's caret, for chips that land after the picker closes (T3 `insertAttachmentReferencesForDraft`,
 * CandyWrapper `addFiles`). Edits go through the field, so the screen's draft follows as it does for typing.
 */
class ComposerCaret {
    internal var field: TextFieldState? = null

    /** Puts the picks' chips at the caret: a file always, an image only when the prompt has text beside chips. */
    fun insertChips(picked: List<PickedFile>) {
        val field = field ?: return
        val text = field.text.toString()
        val imagesGetChips = ContextReferences.strip(text).isNotBlank()
        val refs = picked.map { it.reference }.filter { imagesGetChips || it.kind != "image" }
        if (refs.isEmpty()) return
        val (next, cursor) = ContextReferences.insert(text, field.selection.min, field.selection.max, refs)
        field.edit { replace(0, length, next); selection = TextRange(cursor) }
    }

    /** A removed attachment takes every chip that points at it (`removeComposerImage`). */
    fun removeChips(f: PickedFile) {
        val field = field ?: return
        val text = field.text.toString()
        val (next, cursor) = ContextReferences.remove(text, f.reference.contextId)
        if (next != text) field.edit { replace(0, length, next); selection = TextRange(cursor) }
    }
}

/** A file exists only as its chip: deleting the chip's text drops the file (CandyWrapper `pruneUnreferencedFiles`). */
fun dropUnchipped(before: String, after: String, files: MutableList<PickedFile>) {
    if (!before.contains(ContextReferences.HREF_PREFIX)) return
    val gone = ContextReferences.ids(before) - ContextReferences.ids(after).toSet()
    if (gone.isNotEmpty()) files.removeAll { it.reference.kind == "file" && it.reference.contextId in gone }
}

/** The composer's menus. */
enum class Picker { MODEL, ACCESS, SEND, ATTACH }

/** T3's runtime mode labels and descriptions (the access mode picker). */
fun runtimeModeLabel(mode: String) = when (mode) {
    "approval-required" -> "Supervised"
    "auto-accept-edits" -> "Auto-accept edits"
    "auto" -> "Auto"
    else -> "Full access"
}

private fun runtimeModeDetail(mode: String) = when (mode) {
    "approval-required" -> "Ask before commands and file changes."
    "auto-accept-edits" -> "Auto-approve edits, ask before other actions."
    "auto" -> "Supported providers approve routine actions; others still ask."
    else -> "Allow commands and edits without prompts."
}

private fun runtimeModeIcon(mode: String): ImageVector = when (mode) {
    "approval-required" -> Icons.Lock
    "auto-accept-edits" -> Icons.Pencil
    "auto" -> Icons.Sparkles
    else -> Icons.LockOpen
}

fun modelLabel(server: ServerInfo, model: ModelSelection?): String {
    model ?: return "Model"
    return server.provider(model.instanceId)?.model(model.model)?.name ?: model.model
}

/** The provider's brand glyph and its tint: Claude's orange mark as drawn, OpenAI's knot in the foreground. */
@Composable
fun providerIcon(driver: String?): Pair<ImageVector, Color> = when (driver) {
    null -> Icons.Bot to Candy.colors.mutedForeground
    "codex", "openai" -> Icons.BrandOpenAI to Candy.colors.foreground
    else -> Icons.BrandClaudeAI to Color.Unspecified
}

/** The current choice of the model's first select option, usually reasoning effort; "Ultrathink" while the prompt sets it. */
private fun optionLabel(server: ServerInfo, model: ModelSelection?, prompt: String): String? {
    model ?: return null
    val options = server.provider(model.instanceId)?.model(model.model)?.options.orEmpty()
    val descriptor = options.firstOrNull { it.type == "select" } ?: return null
    if (Ultrathink.active(options, prompt)) return "Ultrathink"
    return descriptor.current(model)?.label ?: descriptor.label
}

/** Reads an attachment's display name and size without loading it. */
fun describePick(context: Context, uri: Uri): PickedFile? {
    val resolver = context.contentResolver
    var name = uri.lastPathSegment ?: "image"
    var size = -1L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getString(0)?.let { name = it }
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    val mime = resolver.getType(uri) ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    return PickedFile(uri, name, mime, size)
}

/**
 * Images pasted or inserted by the keyboard. Each stream opens now, while the clipboard's or the
 * keyboard's read grant lasts; the bytes are copied into the app's cache on [Dispatchers.IO] and
 * each image is handed to [add] as soon as its copy is on disk. Anything that is not a picture is
 * skipped. At most [room] are taken.
 */
fun CoroutineScope.receivePasted(context: Context, uris: List<Uri>, room: Int, add: (PickedFile) -> Unit) {
    val resolver = context.contentResolver
    val opened = uris.asSequence().mapNotNull { uri ->
        val mime = resolver.getType(uri)?.takeIf(Media::isRasterMime) ?: return@mapNotNull null
        val input = runCatching { resolver.openInputStream(uri) }.getOrNull() ?: return@mapNotNull null
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "png"
        val name = describePick(context, uri)?.name?.takeIf { '.' in it } ?: "Pasted image.$ext"
        Triple(input, mime, name)
    }.take(room).toList()
    if (opened.isEmpty()) return
    launch {
        for ((input, mime, name) in opened) {
            val file = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "composer-paste").apply { mkdirs() }
                // ponytail: drafts live in memory, so a day-old paste has no composer left; index them if pastes pile up
                dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000L }?.forEach { it.delete() }
                val out = File(dir, "${UUID.randomUUID()}.${name.substringAfterLast('.')}")
                runCatching { input.use { i -> out.outputStream().use { i.copyTo(it) } } }.getOrNull() ?: return@withContext null
                out
            } ?: continue
            add(PickedFile(Uri.fromFile(file), name, mime, file.length()))
        }
    }
}

suspend fun readPick(context: Context, file: PickedFile): ByteArray = withContext(Dispatchers.IO) {
    context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() } ?: throw java.io.IOException("Could not read ${file.name}.")
}

/**
 * T3's composer (ChatComposer.tsx): a `rounded-[20px]` card on `--card` with the prompt on top
 * and the run controls under it: attach, stash, access and plan mode, then the round send button.
 * The model and its effort sit in one pill under the card, whose menu holds both. Each control opens T3's menu above it. While a run is active
 * an empty prompt turns send into a red Stop; a typed message queues or steers (long press).
 *
 * [locked] keeps the card but disables it, with T3's "Resolve this approval request to continue".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Composer(
    text: String,
    onText: (String) -> Unit,
    settings: ComposerSettings,
    server: ServerInfo,
    running: Boolean,
    canStop: Boolean,
    files: List<PickedFile>,
    busy: String?,
    error: String?,
    connected: Boolean,
    onModel: (ModelSelection) -> Unit,
    onRuntimeMode: (String) -> Unit,
    onTogglePlan: (() -> Unit)?,
    onAttach: () -> Unit,
    onRemoveFile: (PickedFile) -> Unit,
    onSend: () -> Unit,
    onQueue: (() -> Unit)?,
    onSteer: (() -> Unit)?,
    onStop: () -> Unit,
    onDismissError: () -> Unit,
    locked: String? = null,
    initialMenu: Picker? = null,
    trayAbove: Boolean = false,
    onStash: (() -> Unit)? = null,
    stashCount: Int = 0,
    onOpenStash: (() -> Unit)? = null,
    onPaste: ((List<Uri>) -> Unit)? = null,
    workspace: String? = null,
    canCompact: Boolean = false,
    onScanWorkspace: ((instanceId: String, cwd: String) -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    onAttachFiles: (() -> Unit)? = null,
    onVoice: ((note: PickedFile, send: Boolean) -> Unit)? = null,
    /** Where the screen puts attachment chips; the field binds it. */
    caret: ComposerCaret? = null,
    /** The composer holds a queued message: Send saves it (`queued-run.edit`) and shows a check. */
    editingQueued: Boolean = false,
    /** `followUpBehavior`: during a run Send steers instead of queueing, and the menu offers Queue. */
    steerByDefault: Boolean = false,
) {
    val c = Candy.colors
    val images = LocalImages.current
    // The field edits its own state; the screen's draft follows it, and a send, restore or stash sets it back.
    val field = rememberTextFieldState(text)
    SideEffect { caret?.field = field }
    val sent = remember { arrayOf(text) }
    val latestOnText by rememberUpdatedState(onText)
    SideEffect { if (text != sent[0]) { sent[0] = text; field.setTextAndPlaceCursorAtEnd(text) } }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect { if (it != sent[0]) { sent[0] = it; latestOnText(it) } }
    }
    var menu by remember { mutableStateOf(initialMenu) }
    val context = LocalContext.current
    val recorder = remember { VoiceRecorder(context.applicationContext) }
    DisposableEffect(recorder) { onDispose { recorder.cancel() } }
    var voiceError by remember { mutableStateOf<String?>(null) }
    val startVoice = { if (!recorder.start()) voiceError = "The microphone could not start. Another app may be using it." }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoice() else voiceError = "Allow microphone access in Android settings to record a voice note."
    }
    val onMic = {
        voiceError = null
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startVoice()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    if (recorder.recording) BackHandler { recorder.cancel() }
    val canSend = connected && busy == null && locked == null && (text.isNotBlank() || files.isNotEmpty())
    val canStash = busy == null && locked == null && (text.isNotBlank() || files.isNotEmpty())
    val provider = settings.model?.let { server.provider(it.instanceId) }
    val shape = RoundedCornerShape(Radius.composer)

    // T3's slash command menu: a `/word` under the caret opens it; a tap outside or Back shuts it
    // until the caret leaves that word.
    val slashWord by remember(field) { derivedStateOf { SlashMenu.detect(field.text.toString(), field.selection.start, field.selection.end) } }
    var dismissed by remember { mutableStateOf<SlashTrigger?>(null) }
    LaunchedEffect(slashWord?.start) { if (dismissed?.start != slashWord?.start) dismissed = null }
    val slash = slashWord?.takeIf { locked == null && menu == null && !it.sameWord(dismissed) }
    val slashItems = slash?.let { SlashMenu.items(field.text.toString(), it, provider, workspace, onTogglePlan != null, canCompact && files.isEmpty()) }
    val scanFor = settings.model?.instanceId?.takeIf { slash != null }
    LaunchedEffect(scanFor, workspace) { if (scanFor != null && workspace != null) onScanWorkspace?.invoke(scanFor, workspace) }
    // Registered as the menu opens; the last handler registered gets Back first.
    if (slash != null) BackHandler { dismissed = slash }
    val pickSlash: (SlashItem) -> Unit = pick@{ item ->
        val word = slash ?: return@pick
        val picked = SlashMenu.pick(field.text.toString(), word, item)
        field.edit { replace(0, length, picked.text); selection = TextRange(picked.cursor) }
        when (picked.action) {
            SlashAction.OPEN_MODEL_PICKER -> menu = Picker.MODEL
            SlashAction.PLAN_MODE -> if (settings.interactionMode != "plan") onTogglePlan?.invoke()
            SlashAction.DEFAULT_MODE -> if (settings.interactionMode == "plan") onTogglePlan?.invoke()
            SlashAction.NONE -> Unit
        }
    }
    // The card's place in the window, read only by the open menu so moving it recomposes nothing else.
    val anchor = remember { mutableStateOf(IntRect.Zero) }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp, top = if (trayAbove) 0.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (error != null) Alert(error, NoticeTone.ERROR, action = "Dismiss", onAction = onDismissError)
        voiceError?.let { Alert(it, NoticeTone.ERROR, action = "Dismiss", onAction = { voiceError = null }) }
        Column(
            Modifier.fillMaxWidth()
                .onGloballyPositioned { anchor.value = it.boundsInWindow().roundToIntRect() }
                .let {
                    when {
                        // Redesign: Capy's prompt bar, frosted over the art with the pills' rim and shadow.
                        c.redesign -> it.floating(shape)
                        c.dark -> it
                        else -> it.shadow(12.dp, shape, ambientColor = Color.Black.copy(alpha = 0.04f), spotColor = Color.Black.copy(alpha = 0.1f))
                    }
                }
                .clip(shape).let { if (c.redesign) it else it.background(c.card).border(1.dp, c.border, shape) },
        ) {
            SlashCommandMenu(slashItems, { anchor.value }, onPick = pickSlash, onDismiss = { dismissed = slash })
            if (files.isNotEmpty()) {
                val refs = remember(files.toList()) { files.filter { it.isImage }.map { it.ref } }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (f in files) {
                        if (f.isImage) ImagePill(f, onOpen = { images?.open(refs, refs.indexOf(f.ref)) }) { onRemoveFile(f) }
                        else {
                            // A voice note or other sound plays in place, as T3's composer chip does.
                            val media = f.media
                            if (media?.kind == MediaKind.AUDIO) AudioRow(media, Modifier.width(240.dp), onRemove = { onRemoveFile(f) })
                            else AttachmentChip(f, onOpen = media?.let { m -> { images?.openMedia(m) } }) { onRemoveFile(f) }
                        }
                    }
                }
            }
            BasicTextField(
                field,
                Modifier.fillMaxWidth().heightIn(min = 60.dp, max = 220.dp).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
                    .semantics { contentDescription = "Message" }
                    // Clipboard paste and keyboard image insertion: picture URIs go to the screen, text stays in the field.
                    .let { m ->
                        if (onPaste == null || locked != null) m else m.contentReceiver { content ->
                            if (!content.hasMediaType(MediaType.Image)) return@contentReceiver content
                            val uris = mutableListOf<Uri>()
                            val rest = content.consume { item -> item.uri?.also { uris += it } != null }
                            if (uris.isNotEmpty()) onPaste(uris)
                            rest
                        }
                    },
                enabled = locked == null,
                inputTransformation = WholeChips,
                outputTransformation = remember(c.primary) { chipsAsLabels(SpanStyle(color = c.primary, background = c.primary.copy(alpha = 0.12f))) },
                textStyle = CandyType.chat.merge(TextStyle(color = c.foreground)),
                cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                decorator = { inner ->
                    Box {
                        if (field.text.isEmpty()) Txt(
                            when {
                                locked != null -> locked
                                !connected -> "Waiting for the computer"
                                running -> "Ask for follow-up changes"
                                settings.interactionMode == "plan" -> "Describe what to plan"
                                else -> "Ask anything"
                            },
                            CandyType.chat, c.placeholder, maxLines = 2,
                        )
                        inner()
                    }
                },
            )
            if (!recorder.recording) BoxWithConstraints(Modifier.fillMaxWidth()) {
            // T3's resting strip shows every control that fits; on a phone mode and access move into ⋯ (CompactComposerControlsMenu).
            // The model and its effort sit in the pill under the card, so the strip keeps attach and stash at the left, ⋯ and send at the right.
            val compact = maxWidth < 520.dp
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    val canAttach = connected && busy == null && locked == null
                    // T3 mobile's one "+" (ComposerAttachmentMenu): Photo Library and Choose Files.
                    Box {
                        IconButton(Icons.Plus, "Attach", enabled = canAttach, size = 18.dp) {
                            if (onAttachFiles == null) onAttach() else menu = Picker.ATTACH
                        }
                        Menu(menu == Picker.ATTACH, { menu = null }, side = MenuSide.ABOVE, minWidth = 200.dp) {
                            MenuItem("Photo Library", Icons.Image) { menu = null; onAttach() }
                            onAttachFiles?.let { MenuItem("Choose Files", Icons.Paperclip) { menu = null; it() } }
                        }
                    }
                    if (onStash != null) StashButton(stashCount, canStash, locked == null, onStash, onOpenStash)
                    if (compact) {
                        if (settings.interactionMode == "plan" && onTogglePlan != null) PlanToggle(true, locked == null, onTogglePlan)
                    } else {
                        ControlDivider()
                        Box {
                            SelectChip(
                                runtimeModeLabel(settings.runtimeMode), icon = runtimeModeIcon(settings.runtimeMode), description = "Access",
                                enabled = locked == null, open = menu == Picker.ACCESS,
                            ) { menu = Picker.ACCESS }
                            AccessMenu(menu == Picker.ACCESS, server, settings, onRuntimeMode) { menu = null }
                        }
                        if (onTogglePlan != null) PlanToggle(settings.interactionMode == "plan", locked == null, onTogglePlan)
                    }
                }
                if (compact) {
                    Box {
                        IconButton(Icons.Ellipsis, "More composer controls", enabled = locked == null, size = 16.dp, box = 32.dp) { menu = Picker.ACCESS }
                        Menu(menu == Picker.ACCESS, { menu = null }, side = MenuSide.ABOVE, alignEnd = true, minWidth = 260.dp) {
                            if (onTogglePlan != null) {
                                MenuLabel("Mode")
                                MenuItem("Chat", selected = settings.interactionMode != "plan") { menu = null; if (settings.interactionMode == "plan") onTogglePlan() }
                                MenuItem("Plan", selected = settings.interactionMode == "plan") { menu = null; if (settings.interactionMode != "plan") onTogglePlan() }
                                MenuSeparator()
                            }
                            AccessItems(server, settings, plain = true) { mode -> menu = null; onRuntimeMode(mode) }
                        }
                    }
                }
                // CandyWrapper `ComposerLogic.primaryAction`: the check while editing a queued message, Stop on an
                // empty prompt during a run, else what Send does during the run: queue, or steer when that is the default.
                val face = when {
                    editingQueued -> SendFace.UPDATE
                    running && canStop && text.isBlank() && files.isEmpty() -> SendFace.STOP
                    running && onQueue != null -> if (steerByDefault && onSteer != null) SendFace.STEER else SendFace.QUEUE
                    else -> SendFace.SEND
                }
                val stop = face == SendFace.STOP
                if (onVoice != null) IconButton(Icons.Mic, "Record a voice note", enabled = connected && busy == null && locked == null, size = 18.dp, onClick = onMic)
                Box {
                    SendButton(face, canSend, onClick = if (stop) onStop else onSend, onLongClick = if (onQueue != null && !stop && !editingQueued && canSend) ({ menu = Picker.SEND }) else null)
                    Menu(menu == Picker.SEND, { menu = null }, side = MenuSide.ABOVE, alignEnd = true, minWidth = 240.dp) {
                        MenuLabel("Send during this run")
                        onQueue?.let { MenuItem("Queue", Icons.ListPlus, detail = "Starts when the current run finishes", selected = face == SendFace.QUEUE) { menu = null; it() } }
                        onSteer?.let { MenuItem("Steer now", Icons.CornerUpRight, detail = "Sends into the run that is going", selected = face == SendFace.STEER) { menu = null; it() } }
                    }
                }
            }
            }
        }
        if (recorder.recording && onVoice != null) VoiceBar(
            recorder, canSend = connected && locked == null,
            onDiscard = { recorder.cancel() },
            onStop = { recorder.finish()?.let { onVoice(it, false) } },
            onSend = { recorder.finish()?.let { onVoice(it, true) } },
        )
        // The row under the card: the model pill, then under Redesign the machine row and the waiting pill, inside its corners.
        else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < 360.dp
            Row(Modifier.fillMaxWidth().padding(horizontal = if (c.redesign) Pill.inset else 0.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box {
                    ModelPill(
                        server, settings, text, provider?.driver, enabled = server.providers.isNotEmpty() && locked == null, open = menu == Picker.MODEL,
                        nameMax = if (narrow) 72.dp else 120.dp,
                    ) { menu = Picker.MODEL }
                    // The Ultrathink switch and an effort pick rewrite the prompt's prefix.
                    ModelMenu(menu == Picker.MODEL, server, settings, onModel, text, { field.setTextAndPlaceCursorAtEnd(it) }) { menu = null }
                }
                if (footer != null && c.redesign) footer()
            }
        }
        // Real progress only: "Uploading 2 of 3", "Sending", "Stopping".
        if (busy != null) Txt(busy, CandyType.xs, c.mutedForeground, modifier = Modifier.padding(start = 12.dp))
    }
}

/** A model's name without its maker, for the pill: "Claude Opus 5.5" reads "Opus 5.5". */
fun shortModelName(name: String) = name.removePrefix("Claude ")

/**
 * The model pill under the composer: the provider's glyph, the model's short name and its effort,
 * "Opus 5.5 · High". The name truncates first; the effort always shows. A tap opens the model menu,
 * which also holds the effort. Redesign floats it as a frosted pill; T3's look keeps the strip's
 * ghost chip.
 */
@Composable
private fun ModelPill(server: ServerInfo, settings: ComposerSettings, prompt: String, driver: String?, enabled: Boolean, open: Boolean, nameMax: Dp, onClick: () -> Unit) {
    val c = Candy.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val (glyph, brandTint) = providerIcon(driver)
    // Redesign draws Claude's spark white, like the rest of its chips.
    val tint = if (c.redesign && brandTint == Color.Unspecified) c.foreground else brandTint
    val name = shortModelName(modelLabel(server, settings.model))
    val effort = optionLabel(server, settings.model, prompt)
    val text = when {
        !enabled -> c.mutedForeground.copy(alpha = 0.64f)
        pressed || open -> c.foreground
        c.redesign -> c.secondaryLabel
        else -> c.mutedForeground
    }
    val shape = RoundedCornerShape(Radius.md)
    Box(
        Modifier.heightIn(min = 44.dp).clickable(source, null, enabled = enabled, role = Role.Button, onClickLabel = "Choose model and effort", onClick = onClick)
            .semantics { contentDescription = "Model" },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(if (c.redesign) Pill.height else 32.dp)
                .let { if (c.redesign) it.floating(shape) else it.clip(shape).background(if (pressed || open) c.accent else Color.Transparent) }
                .padding(horizontal = if (c.redesign) 10.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(glyph, tint, 14.dp)
            Txt(name, CandyType.sm, text, maxLines = 1, modifier = Modifier.widthIn(max = nameMax))
            if (effort != null) {
                // The Mac's Redesign chip reads "Haiku 5.5 Medium"; T3's look keeps the dot.
                if (!c.redesign) Txt("·", CandyType.sm, text.copy(alpha = text.alpha * 0.6f), maxLines = 1)
                Txt(effort, CandyType.sm, text, maxLines = 1)
            }
        }
    }
}

/**
 * The stash's bookmark in the strip (T3's stash shortcut). A tap stashes the draft; with nothing to
 * stash, or on a long press, it opens the stash list. A count badge shows while prompts wait.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StashButton(count: Int, canStash: Boolean, enabled: Boolean, onStash: () -> Unit, onOpen: (() -> Unit)?) {
    val c = Candy.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val tapOpens = !canStash && count > 0 && onOpen != null
    val active = enabled && (canStash || tapOpens)
    Box(
        Modifier.size(44.dp).combinedClickable(
            source, null,
            enabled = active, role = Role.Button,
            onClickLabel = if (tapOpens) "Open stash" else "Stash prompt",
            onLongClickLabel = if (onOpen != null) "Open stash" else null,
            onLongClick = onOpen,
            onClick = if (tapOpens) onOpen else onStash,
        ).semantics { contentDescription = if (count > 0) "Stash prompt, $count stashed" else "Stash prompt" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).pressScale(source).clip(RoundedCornerShape(Radius.md)).background(if (pressed) c.accent else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Bookmark, if (active) c.iconMuted else c.iconMuted.copy(alpha = 0.64f), 18.dp) }
        if (count > 0) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 3.dp).heightIn(min = 16.dp).widthIn(min = 16.dp)
                    .clip(CircleShape).background(c.primary).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) { Txt(if (count > 99) "99+" else "$count", CandyType.xxs.merge(TextStyle(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")), c.primaryForeground, maxLines = 1) }
        }
    }
}

/** The 1px rule T3 draws between composer controls. */
@Composable
private fun ControlDivider() {
    // Capy's chips have no dividers.
    if (Candy.redesign) return
    Box(Modifier.padding(horizontal = 2.dp).width(1.dp).height(16.dp).background(Candy.colors.border))
}

/**
 * An attached image as T3's composer tile (ComposerAttachmentStrip.tsx): `h-16 w-16 rounded-lg border
 * border-border/80 bg-background` with the picture cropped to fill, decoded off the main thread at
 * the tile's size, and `media-close`'s dark remove button at the top right. A tap opens the viewer.
 */
@Composable
private fun ImagePill(f: PickedFile, onOpen: () -> Unit, onRemove: () -> Unit) {
    val c = Candy.colors
    val shape = RoundedCornerShape(Radius.lg)
    val px = with(LocalDensity.current) { 64.dp.roundToPx() }
    Box(Modifier.size(64.dp)) {
        RemoteImage(
            f.ref, px,
            Modifier.matchParentSize().clip(shape).background(c.background).border(1.dp, c.border.copy(alpha = c.border.alpha * 0.8f), shape),
            crop = true, onClick = onOpen,
        )
        // A 32dp target in the corner; the 24dp button inside sits 4dp from the edges, as T3's `right-1 top-1`.
        Box(
            Modifier.align(Alignment.TopEnd).size(32.dp)
                .clickable(role = Role.Button, onClickLabel = "Remove ${f.name}", onClick = onRemove)
                .semantics { contentDescription = "Remove ${f.name}" },
            contentAlignment = Alignment.Center,
        ) {
            val button = RoundedCornerShape(8.dp)
            Box(
                Modifier.size(24.dp).clip(button).background(Color.Black.copy(alpha = 0.65f)).border(1.dp, Color.White.copy(alpha = 0.2f), button),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.X, Color.White, 14.dp) }
        }
    }
}

@Composable
private fun AttachmentChip(f: PickedFile, onOpen: (() -> Unit)? = null, onRemove: () -> Unit) {
    val c = Candy.colors
    Row(
        Modifier.clip(RoundedCornerShape(Radius.md)).background(c.accent).border(1.dp, c.border, RoundedCornerShape(Radius.md))
            .let { if (onOpen != null) it.clickable(role = Role.Button, onClickLabel = "Open ${f.name}", onClick = onOpen) else it }.padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (onOpen == null) Icons.File else if (f.media?.kind == MediaKind.HTML) Icons.FileCode2 else Icons.Play, c.mutedForeground, 14.dp)
        Spacer(Modifier.width(6.dp))
        Txt(f.name, CandyType.xs, c.foreground, maxLines = 1, modifier = Modifier.width(110.dp))
        IconButton(Icons.X, "Remove ${f.name}", size = 14.dp, box = 28.dp, onClick = onRemove)
    }
}

/** What the send button does now (CandyWrapper `ComposerLogic.PrimaryAction`). */
enum class SendFace { SEND, STOP, QUEUE, STEER, UPDATE }

/**
 * T3's send button: a 36dp circle in the send colour with a white arrow, muted while there is
 * nothing to send, and a red circle with a white square while Stop is what it does. During a run it
 * shows what Send does there, list-plus to queue or corner-up-right to steer, and a check while it
 * saves an edited queued message (ComposerPrimaryButton.swift).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SendButton(face: SendFace, canSend: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val c = Candy.colors
    val stop = face == SendFace.STOP
    val label = when (face) {
        SendFace.STOP -> "Stop"
        SendFace.QUEUE -> "Queue"
        SendFace.STEER -> "Steer"
        SendFace.UPDATE -> "Update queued message"
        SendFace.SEND -> "Send"
    }
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).combinedClickable(
            source, null,
            enabled = stop || canSend, role = Role.Button,
            onClickLabel = label,
            onLongClickLabel = if (onLongClick != null) "Queue or steer" else null,
            onLongClick = onLongClick,
            onClick = onClick,
        ).semantics { contentDescription = if (stop) "Stop the run" else label },
        contentAlignment = Alignment.Center,
    ) {
        val fill = when {
            stop -> c.error
            canSend -> c.send
            else -> c.send.copy(alpha = 0.4f)
        }
        // Redesign: Capy's rounded square in the accent, its glyph in the accent's own text colour.
        val shape = if (c.redesign) RoundedCornerShape(Radius.md) else CircleShape
        val glyph = if (c.redesign && !stop) c.primaryForeground else Color.White
        Box(Modifier.size(if (c.redesign) 34.dp else 36.dp).pressScale(source).clip(shape).background(fill), contentAlignment = Alignment.Center) {
            when (face) {
                SendFace.STOP -> Box(Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
                SendFace.QUEUE -> Icon(Icons.ListPlus, glyph, 16.dp)
                SendFace.STEER -> Icon(Icons.CornerUpRight, glyph, 16.dp)
                SendFace.UPDATE -> Icon(Icons.Check, glyph, 16.dp)
                SendFace.SEND -> Icon(Icons.ArrowUp, glyph, 18.dp)
            }
        }
    }
}

@Composable
private fun PlanToggle(on: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val c = Candy.colors
    val source = remember { MutableInteractionSource() }
    Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.height(32.dp).clip(RoundedCornerShape(Radius.md)).background(if (on) c.infoSurface else Color.Transparent)
                .combinedClickable(source, null, enabled = enabled, role = Role.Switch, onClickLabel = if (on) "Turn off plan mode" else "Plan first", onClick = onToggle)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.ListTodo, if (on) c.infoForeground else c.mutedForeground, 16.dp)
            Txt("Plan", CandyType.sm, if (on) c.infoForeground else c.mutedForeground)
        }
    }
}

/** T3's model picker (13-model-picker): models grouped by provider, each with its glyph. */
@Composable
private fun ModelMenu(
    open: Boolean, server: ServerInfo, settings: ComposerSettings, onModel: (ModelSelection) -> Unit,
    prompt: String, onPrompt: (String) -> Unit, onDismiss: () -> Unit,
) {
    if (Candy.redesign) {
        if (open) RedesignModelSheet(server, settings, onModel, onDismiss, prompt, onPrompt)
        return
    }
    Menu(open, onDismiss, side = MenuSide.ABOVE, minWidth = 260.dp) {
        if (server.providers.isEmpty()) MenuLabel("The computer has not listed its models yet.")
        for ((i, p) in server.providers.withIndex()) {
            if (i > 0) MenuSeparator()
            MenuLabel(p.name)
            val (glyph, glyphTint) = providerIcon(p.driver)
            for (m in p.models) {
                val selected = settings.model?.instanceId == p.instanceId && settings.model.model == m.slug
                MenuItem(m.name, glyph, iconTint = glyphTint, detail = if (!p.ready) "Not ready on the computer" else null, selected = selected, enabled = p.ready) {
                    // Keep option picks the new model also offers, with values it lists.
                    onModel(settings.model?.switchedTo(p.instanceId, m) ?: ModelSelection(p.instanceId, m.slug))
                    onDismiss()
                }
            }
        }
        OptionItems(server, settings, onModel, prompt, onPrompt, onDismiss)
    }
}

/**
 * The traits (41-traits-picker) under the models in the model menu: each of the model's options, effort first.
 * A prompt-injected effort (Claude's Ultrathink) is a switch under the levels instead of a level.
 */
@Composable
private fun OptionItems(
    server: ServerInfo, settings: ComposerSettings, onModel: (ModelSelection) -> Unit,
    prompt: String, onPrompt: (String) -> Unit, onDismiss: () -> Unit,
) {
    val model = settings.model ?: return
    val options = server.provider(model.instanceId)?.model(model.model)?.options.orEmpty()
    val primary = options.firstOrNull { it.type == "select" }
    val ultrathink = Ultrathink.active(options, prompt)
    val locked = ultrathink && Ultrathink.inBody(prompt)
    for (d in options) {
        MenuSeparator()
        MenuLabel(d.label)
        if (d.type == "boolean") {
            val on = model.option(d.id)?.flag == true
            MenuItem(if (on) "On" else "Off", trailing = { Switch(on) }) { onModel(model.withOption(OptionValue(d.id, flag = !on))) }
        } else {
            val effort = d === primary
            if (effort && locked) UltrathinkLockedNote(Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            val current = if (effort && ultrathink) null else d.current(model)?.id
            for (choice in d.selectableChoices) {
                MenuItem(choice.label, selected = choice.id == current, enabled = !(effort && locked), trailing = if (choice.isDefault) ({ DefaultTag() }) else null) {
                    // client-runtime `getTraitSelectChange`: a level replaces the prompt's Ultrathink prefix.
                    if (effort && ultrathink) onPrompt(Ultrathink.stripPrefix(prompt))
                    onModel(model.withOption(OptionValue(d.id, text = choice.id)))
                    onDismiss()
                }
            }
            if (effort && d.promptInjectedValues.isNotEmpty()) {
                MenuItem("Ultrathink", enabled = !locked && (ultrathink || Ultrathink.canTurnOn(prompt)), trailing = { Switch(ultrathink) }) {
                    onPrompt(Ultrathink.toggle(prompt, !ultrathink))
                }
            }
        }
    }
}

/** The access mode picker (42-access-mode-picker), in T3's words. */
@Composable
private fun AccessMenu(open: Boolean, server: ServerInfo, settings: ComposerSettings, onRuntimeMode: (String) -> Unit, onDismiss: () -> Unit) {
    Menu(open, onDismiss, side = MenuSide.ABOVE, minWidth = 280.dp) {
        AccessItems(server, settings) { mode -> onRuntimeMode(mode); onDismiss() }
    }
}

@Composable
private fun AccessItems(server: ServerInfo, settings: ComposerSettings, plain: Boolean = false, onPick: (String) -> Unit) {
    val supported = settings.model?.let { server.provider(it.instanceId)?.runtimeModes }.orEmpty()
    if (plain || !Candy.redesign) MenuLabel("Access")
    for (mode in ServerInfo.RUNTIME_MODES.filter { supported.isEmpty() || it in supported }) {
        if (plain) MenuItem(runtimeModeLabel(mode), selected = mode == settings.runtimeMode) { onPick(mode) }
        else MenuItem(runtimeModeLabel(mode), runtimeModeIcon(mode), detail = runtimeModeDetail(mode), selected = mode == settings.runtimeMode) { onPick(mode) }
    }
}

/** T3's note while the prompt's own text names ultrathink, which pins the effort (ComposerModelEffort.tsx `ULTRATHINK_IN_BODY_NOTE`). */
@Composable
internal fun UltrathinkLockedNote(modifier: Modifier = Modifier) {
    Txt("Your prompt contains \"ultrathink\" in the text. Remove it to change this option.", CandyType.xs, Candy.colors.mutedForeground, modifier = modifier)
}

/**
 * T3's switch (switch.tsx): 36x20, the thumb inset 2dp. Read-only; the row around it takes the tap.
 * Redesign measured Capy's: the accent track, off on Capy's `--muted` #353537 in dark, and a solid
 * #131314 knob in dark (white in light) with no shadow.
 */
@Composable
fun Switch(on: Boolean) {
    val c = Candy.colors
    val off = if (c.redesign && c.dark) Color(0xFF353537) else c.input
    val knob = if (c.redesign && c.dark) Color(0xFF131314) else Color.White
    Box(
        Modifier.size(width = 36.dp, height = 20.dp).clip(CircleShape).background(if (on) c.primary else off).padding(2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(16.dp).clip(CircleShape).background(knob))
    }
}
