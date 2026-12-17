package org.anikodev.candywrapper.ui

import org.anikodev.candywrapper.core.composer.ContextReferences
import org.anikodev.candywrapper.core.model.ProjectSummary
import org.anikodev.candywrapper.core.stash.Restored
import org.anikodev.candywrapper.core.stash.NewStashImage
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.anikodev.candywrapper.AppGraph
import org.anikodev.candywrapper.core.diff.ItemDetail
import org.anikodev.candywrapper.core.model.StatusPill
import org.anikodev.candywrapper.core.model.UsageLimit
import org.anikodev.candywrapper.core.model.PullRequestBadge
import org.anikodev.candywrapper.core.sync.Commands
import org.anikodev.candywrapper.core.model.InteractionModeChoice
import org.anikodev.candywrapper.core.sync.ConnectionState
import org.anikodev.candywrapper.core.sync.Delivery
import org.anikodev.candywrapper.core.sync.QueueRules
import org.anikodev.candywrapper.core.sync.QueuedMessage
import org.anikodev.candywrapper.core.sync.EnvironmentSession
import org.anikodev.candywrapper.core.sync.ThreadSession
import org.anikodev.candywrapper.core.sync.TimelineItem
import org.anikodev.candywrapper.core.sync.TimelineRow
import org.anikodev.candywrapper.core.composer.SlashMenu
import org.anikodev.candywrapper.core.sync.ToolGroup
import org.anikodev.candywrapper.core.sync.SubagentGroup
import org.anikodev.candywrapper.core.model.SubagentStrip
import org.anikodev.candywrapper.core.model.Subagents
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.anikodev.candywrapper.core.sync.UploadedAttachment
import org.anikodev.candywrapper.core.sync.VcsRef
import org.anikodev.candywrapper.core.sync.WorkspaceChoice
import org.anikodev.candywrapper.core.timing.Timeline

/** The most images one message takes from the picker; T3's limit is 100, a phone needs fewer. */
private const val MAX_PICKS = 6
/** `PROVIDER_SEND_TURN_MAX_FILE_BYTES` (protocol.md 5.3). */
private const val MAX_FILE_BYTES = 50 * 1024 * 1024
private const val MAX_IMAGE_BYTES = 10L * 1024 * 1024

/** T3's `--chat-content-max-width` (46rem): the lane messages and the composer keep to on a wide screen. */
val ChatLaneWidth = 736.dp

/** Adds picked files to the draft, skipping repeats and past [MAX_PICKS], and puts their chips at the caret. */
fun attachPicks(context: android.content.Context, uris: List<Uri>, files: MutableList<PickedFile>, caret: ComposerCaret) {
    val added = uris.mapNotNull { uri ->
        if (files.size >= MAX_PICKS || files.any { it.uri == uri }) null else describePick(context, uri)?.also { files += it }
    }
    caret.insertChips(added)
}

/** Picked images, uploaded on send (protocol.md 5.3); each carries its chip's id for the message's context. */
suspend fun uploadAll(context: android.content.Context, session: EnvironmentSession, files: List<PickedFile>, progress: (String) -> Unit): List<UploadedAttachment> =
    files.mapIndexed { i, f ->
        progress(if (files.size == 1) "Uploading ${f.name}" else "Uploading ${i + 1} of ${files.size}")
        val bytes = readPick(context, f)
        if (f.isImage && bytes.size > MAX_IMAGE_BYTES) throw java.io.IOException("${f.name} is over 10 MB, the limit for images.")
        if (bytes.size > MAX_FILE_BYTES) throw java.io.IOException("${f.name} is over 50 MB, the limit for files.")
        session.upload(f.name, f.mimeType, bytes).copy(contextId = f.reference.contextId)
    }

@Composable
fun ThreadScreen(graph: AppGraph, nav: Navigator, envId: String, threadId: String) {
    val session = graph.environments.session(envId)
    if (session == null) {
        LaunchedEffect(Unit) { nav.reset(Screen.Main(null, null)) }
        return
    }
    val thread = remember(envId, threadId) { session.thread(threadId) }
    DisposableEffect(thread) {
        thread.acquire()
        onDispose { thread.release() }
    }
    val state by thread.state.collectAsStateWithLifecycle()
    val connection by session.state.collectAsStateWithLifecycle()
    val shell by session.threads.collectAsStateWithLifecycle()
    val server by session.server.collectAsStateWithLifecycle()
    val (summary, project) = remember(shell, threadId) {
        // A subagent thread is not in the groups; its project still is.
        val s = shell.find(envId, threadId)
        s to (shell.groups.firstOrNull { g -> g.project?.id == s?.projectId }?.project ?: shell.projects.firstOrNull { it.id == s?.projectId })
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val live = connection is ConnectionState.Live

    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var agentsOpen by remember { mutableStateOf(false) }
    var stoppingAgents by remember { mutableStateOf(emptySet<String>()) }
    var draft by rememberSaveable(threadId) { mutableStateOf("") }
    val files = remember(threadId) { mutableStateListOf<PickedFile>() }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val expanded = remember(threadId) { mutableStateMapOf<String, Boolean>() }
    val details = remember(threadId) { mutableStateMapOf<String, ItemDetail>() }
    // A subagent opens over its parent, so Back and "Open parent" return there and the sidebar keeps the parent marked.
    val openChild: (String) -> Unit = { id -> Timeline.mark("thread.subagent.open", id.take(8)); nav.push(Screen.Main(envId, id)) }
    val host = remember(thread) {
        TimelineHost.forThread(thread, expanded, details, { checkpointId, title -> nav.push(Screen.Diff(envId, threadId, checkpointId, title)) }, openChild)
    }
    LaunchedEffect(state.subagents) { host.subagents = state.subagents.associateBy { it.id } }
    val strip = remember(state.subagents, state.latestTurn, shell, summary) {
        SubagentStrip.make(state.subagents, shell.subagentsOn(envId), state.latestTurn, summary)
    }
    val parentId = state.lineage?.takeIf { it.subagent }?.parentThreadId ?: summary?.subagentOf?.ifEmpty { null }
    fun openParent() {
        val id = parentId ?: return
        val below = nav.stack.getOrNull(nav.stack.lastIndex - 1)
        if (below is Screen.Main && below.envId == envId && below.threadId == id) nav.pop() else nav.reset(Screen.Main(envId, id))
    }

    fun act(label: String?, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label ?: ""
        error = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = EnvironmentSession.describe(e)
            } finally {
                busy = null
            }
        }
    }

    // Plan mode is a legacy setting, off by default; off, the thread's next turn runs in default mode.
    val planMode by graph.planMode.value.collectAsStateWithLifecycle()
    val provider = state.meta.model?.instanceId?.let(server::provider)
    val modeChoice = InteractionModeChoice.resolve(planMode, provider, state.meta.interactionMode)

    // Send during a run queues, or steers with Settings > Steer follow-ups (T3's `followUpBehavior`).
    val steerFollowUps by graph.steerFollowUps.value.collectAsStateWithLifecycle()
    val sendDelivery = QueueRules.delivery(state.running, alternate = false, steerByDefault = steerFollowUps)

    // A queued message open in the composer (CandyWrapper QueuedRunEdits): the draft waits aside and comes back after.
    var editingRun by remember(threadId) { mutableStateOf<String?>(null) }
    var asideDraft by remember(threadId) { mutableStateOf("") }
    fun endEdit(keep: String = "") {
        draft = listOf(asideDraft, keep).filter { it.isNotBlank() }.joinToString("\n\n")
        asideDraft = ""
        editingRun = null
    }
    fun beginEdit(q: QueuedMessage) {
        if (editingRun == null) asideDraft = draft
        editingRun = q.runId
        draft = q.text
    }
    fun saveEdit() {
        val run = editingRun ?: return
        val text = draft.trim()
        act("Updating queued message") {
            thread.editQueued(run, text)
            endEdit()
        }
    }
    // The run left the queue (sent, started or removed) before a save: the edit's text stays in the composer.
    LaunchedEffect(state.queued, editingRun, busy) {
        val run = editingRun ?: return@LaunchedEffect
        if (busy == null && state.phase == ThreadSession.Phase.LIVE && state.queued.none { it.runId == run }) {
            endEdit(keep = draft)
            error = "The queued message left the queue before the edit was saved. Your text is still in the composer."
        }
    }

    fun send(delivery: Delivery) {
        val text = draft.trim()
        val picked = files.toList()
        val mode = modeChoice.mode
        act("Sending") {
            val uploaded = uploadAll(context, session, picked) { busy = it }
            busy = "Sending"
            thread.send(text, uploaded, delivery, mode)
            draft = ""
            files.clear()
        }
    }

    // The prompt stash (T3's composer stash): the draft goes in with one tap; a restore puts it back.
    val stashed by graph.stash.entries.collectAsStateWithLifecycle()
    var stashOpen by remember { mutableStateOf(false) }

    fun takeIn(restored: Restored, replace: Boolean) {
        draft = restored.into(draft, replace)
        if (replace) files.clear()
        for (img in restored.images) if (files.size < MAX_PICKS) files += PickedFile(Uri.fromFile(img.file), img.name, img.mimeType, img.sizeBytes, img.draftId ?: java.util.UUID.randomUUID().toString())
    }

    suspend fun draftImages(picked: List<PickedFile>) = picked.map { NewStashImage(it.name, it.mimeType, readPick(context, it), it.id) }

    fun stashDraft() {
        val text = draft.trim()
        val picked = files.toList()
        if (text.isEmpty() && picked.isEmpty()) return
        act(null) {
            withContext(Dispatchers.IO) { graph.stash.stash(text, draftImages(picked)) }
            // Cleared only once the entry is on disk, so a failed write keeps the prompt where it was.
            draft = ""
            files.clear()
        }
    }

    fun restoreStashed(id: String, swap: Boolean) {
        val text = draft.trim()
        val picked = files.toList()
        stashOpen = false
        act(null) {
            val restored = withContext(Dispatchers.IO) {
                if (swap) graph.stash.swap(id, text, draftImages(picked)) else graph.stash.restore(id)
            } ?: return@act
            takeIn(restored, replace = swap)
        }
    }

    val caret = remember { ComposerCaret() }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICKS)) { uris -> attachPicks(context, uris, files, caret) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> attachPicks(context, uris, files, caret) }

    // Implement and Refine on the plan card, while nothing waits on the user and nothing is sending.
    val planRow = state.actionablePlanId
    val planEnabled = live && busy == null && state.pending.isEmpty()
    val followUp = remember(planRow, planEnabled) {
        planRow?.let { id ->
            PlanFollowUp(id, planEnabled,
                implement = { act("Sending") { thread.implementPlan() } },
                refine = { notes -> act("Sending") { thread.refinePlan(notes) } })
        }
    }
    SideEffect { host.planFollowUp = followUp }

    // "Catching up" only when it takes long enough to notice, so a quick resume does not flash it.
    var slowSync by remember { mutableStateOf(false) }
    LaunchedEffect(state.phase) {
        slowSync = false
        if (state.phase == ThreadSession.Phase.SYNCING || state.phase == ThreadSession.Phase.LOADING) {
            delay(700)
            slowSync = true
        }
    }

    // Read receipts (protocol.md 7.9): at once for a wake or an unseen completion, else after 10 s of quiet.
    // A snooze that ends while the thread is open wakes it then, so the effect waits for that one moment.
    var visitSent by remember { mutableStateOf(0L) }
    LaunchedEffect(summary, live) {
        val s = summary ?: return@LaunchedEffect
        if (!live) return@LaunchedEffect
        val now = System.currentTimeMillis()
        val visit = s.visitOnView(now, visitSent) ?: if (s.snoozedUntil > now) {
            delay(s.snoozedUntil - now)
            s.visitOnView(System.currentTimeMillis(), visitSent)
        } else null
        visit ?: return@LaunchedEffect
        delay(visit.delayMs)
        runCatching { session.visit(threadId, visit.atMs) }.onSuccess { visitSent = visit.atMs }
    }

    // First paint after open: the frame that shows the first rows.
    var painted by remember(thread) { mutableStateOf(false) }
    if (!painted && state.items.isNotEmpty()) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            painted = true
            Timeline.mark("thread.${threadId.take(8)}.paint", "${state.items.size} items, ${state.phase}")
        }
    }

    val subtitle = when {
        state.phase == ThreadSession.Phase.DELETED -> "Deleted on the computer"
        !live && state.items.isNotEmpty() -> "Saved copy · ${connection.label()}"
        !live -> connection.label()
        slowSync -> "Catching up"
        else -> null
    }
    val settings = ComposerSettings(state.meta.model, state.meta.runtimeMode, modeChoice.mode)
    val compactable = remember(state.items) { SlashMenu.hasCompactableConversation(state.items.asSequence().filterIsInstance<TimelineRow>().map { it.row }) }

    var viewing by remember(threadId) { mutableStateOf<ViewerState?>(null) }
    var playing by remember(threadId) { mutableStateOf<MediaViewerState?>(null) }
    val images = remember(session, threadId) {
        SessionImages(graph.images, session, threadId, { items, index -> viewing = ViewerState(items, index) }) { item, at -> playing = MediaViewerState(item, at) }
    }
    val headerExtras = rememberHeaderExtras(session, threadId, state, summary, shell, openChild)

    CompositionLocalProvider(LocalImages provides images, LocalHeaderExtras provides headerExtras) { Box(Modifier.fillMaxSize()) {
        ThreadView(
            title = state.title ?: summary?.title ?: "Thread",
            project = project,
            subtitle = subtitle,
            subtitleError = !live && state.items.isEmpty(),
            state = state,
            host = host,
            workingSince = summary?.workingSince ?: 0,
            working = summary?.pill == StatusPill.WORKING,
            onLoadOlder = { scope.launch { thread.loadOlder() } },
            empty = {
                when {
                    state.phase == ThreadSession.Phase.LOADING && !slowSync -> Unit
                    live -> Txt("Loading the thread", CandyType.sm, Candy.colors.mutedForeground)
                    else -> Alert("This thread is not saved on the phone yet. It loads when the computer answers.", NoticeTone.NEUTRAL, action = "Retry") { session.wake() }
                }
            },
            onDiff = { d -> nav.push(Screen.Diff(envId, threadId, d.checkpointId, d.title)) },
            banner = parentId?.let { id -> { ParentLink(shell.find(envId, id)?.title ?: "Parent thread", ::openParent) } },
            pullRequest = summary?.pullRequest,
            floatingTop = if ((parentId != null || strip.rows.isNotEmpty()) && !stashOpen && state.lineage?.providerNative != true) Pill.height + PillRowGap else 0.dp,
            menu = { close ->
                MenuItem("Rename thread", Icons.Pencil, enabled = live) { close(); renaming = true }
                MenuItem("Regenerate title", Icons.Sparkles, enabled = live) { close(); act(null) { session.dispatch(Commands.regenerateTitle(threadId)) } }
                if (state.lineage?.providerNative != true) {
                    MenuItem("Fork thread", Icons.GitFork, enabled = live, detail = "A new thread with this conversation so far") {
                        close()
                        act("Forking") {
                            val target = Commands.newId()
                            val start = Timeline.nowMs()
                            session.dispatch(Commands.fork(threadId, target, (state.title ?: summary?.title)?.let { "$it fork" }))
                            // `waitForThreadShell`: the fork opens once its row reaches this phone, or after 5 s regardless.
                            withTimeoutOrNull(5_000) { session.threads.first { it.find(envId, target) != null } }
                            Timeline.span("thread.fork", start, target.take(8))
                            nav.reset(Screen.Main(envId, target))
                        }
                    }
                }
                MenuItem("Refresh", Icons.RefreshCw, detail = "Subscribe again from the last event seen") { close(); thread.resubscribe() }
                if (summary?.unread == false && summary.pill == StatusPill.READY) {
                    MenuItem("Mark unread", Icons.EyeOff, enabled = live) {
                        close()
                        act(null) { session.dispatch(Commands.markUnread(threadId)); nav.reset(Screen.Main(envId, null)) }
                    }
                }
                MenuSeparator()
                MenuItem("Archive", Icons.Archive, enabled = live && summary?.pill != StatusPill.WORKING) {
                    close()
                    act(null) { session.dispatch(Commands.archive(threadId)); nav.reset(Screen.Main(envId, null)) }
                }
                MenuItem("Delete", Icons.Trash2, destructive = true, enabled = live) { close(); deleting = true }
            },
        ) {
            val pending = state.pending.firstOrNull()
            if (state.phase == ThreadSession.Phase.DELETED) return@ThreadView
            if (state.lineage?.providerNative == true) {
                // The provider runs this conversation, so nothing can be sent here.
                ProviderSubagentBar(
                    driver = state.meta.model?.instanceId?.let(server::provider)?.driver,
                    model = state.meta.model?.let { m -> server.provider(m.instanceId)?.model(m.model)?.name ?: Subagents.modelSlugName(m.model) } ?: "Subagent",
                    effort = null,
                    status = state.rootTurn,
                    onOpenParent = parentId?.let { { openParent() } },
                )
                return@ThreadView
            }
            // A subagent's way back up, and the agents pill, float over the thread above the composer.
            if ((parentId != null || strip.rows.isNotEmpty()) && !stashOpen) {
                // Back to parent at the left; Scroll to end, then the agents pill, at the right like the Mac's Redesign.
                val toEnd = LocalScrollToEnd.current
                DisposableEffect(toEnd) { toEnd?.inRow = true; onDispose { toEnd?.inRow = false } }
                Row(Modifier.fillMaxWidth().padding(start = 12.dp + Pill.inset, end = 12.dp + Pill.inset, bottom = PillRowGap), horizontalArrangement = Arrangement.spacedBy(Pill.gap)) {
                    if (parentId != null) BackToParentPill { openParent() }
                    Spacer(Modifier.weight(1f))
                    toEnd?.action?.let { ScrollToEndPill(it) }
                    if (strip.rows.isNotEmpty()) SubagentsPill(strip) { agentsOpen = true }
                }
            }
            // Stash rides at the top of the stack; a request or the queue sits right on the composer (CandyWrapper f8ddfbf5).
            if (stashOpen && pending == null) {
                StashList(
                    stashed, System.currentTimeMillis(), canSwap = draft.isNotBlank() || files.isNotEmpty(),
                    onRestore = { restoreStashed(it.id, swap = false) },
                    onSwap = { restoreStashed(it.id, swap = true) },
                    onDelete = { e -> act(null) { withContext(Dispatchers.IO) { graph.stash.delete(e.id) } } },
                    onClose = { stashOpen = false },
                )
            }
            summary?.limit?.let { limit ->
                UsageLimitBanner(limit, enabled = live && busy == null) { on ->
                    act(null) { session.dispatch(Commands.limitRecovery(threadId, limit.runId, limit.resetAt ?: return@act, on)) }
                }
            }
            when {
                pending != null && pending.isQuestion -> QuestionPanel(pending, busy != null || !live,
                    onAnswer = { answers -> act(null) { thread.answer(pending.requestId, answers) } },
                    onDismiss = { act(null) { thread.dismissQuestion(pending.requestId) } })
                pending != null -> ApprovalPanel(pending, busy != null || !live) { decision -> act(null) { thread.approve(pending.requestId, decision) } }
                state.queued.isNotEmpty() -> QueuedList(state.queued, canSteer = live,
                    onSteer = { runId -> act(null) { thread.steerQueued(runId) } },
                    onCancel = { runId -> act(null) { thread.cancelQueued(runId) } },
                    onResume = if (state.queueHeld && live) ({ act(null) { thread.resumeQueue() } }) else null,
                    onEdit = { q -> if (busy == null) beginEdit(q) },
                    onCancelEdit = { endEdit() },
                    onReorder = { runId, before -> act(null) { thread.reorderQueued(runId, before) } },
                    editingRunId = editingRun,
                    busy = busy != null || !live)
            }
            Composer(
                text = draft, onText = { dropUnchipped(draft, it, files); draft = it },
                caret = caret,
                settings = settings,
                server = server,
                running = state.running,
                canStop = state.stoppableRunId != null,
                files = files,
                busy = busy?.takeIf { it.isNotEmpty() },
                error = error,
                connected = live,
                onModel = { m -> act(null) { thread.setModel(m) } },
                onRuntimeMode = { m -> act(null) { thread.setRuntimeMode(m) } },
                onTogglePlan = if (modeChoice.enabled) {
                    { act(null) { thread.setInteractionMode(if (state.meta.interactionMode == "plan") "default" else "plan") } }
                } else null,
                onAttach = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onAttachFiles = { pickFiles.launch(arrayOf("*/*")) },
                onVoice = { note, now -> files += note; draft = ContextReferences.withVoiceNote(draft, note.reference); if (now) send(sendDelivery) },
                onRemoveFile = { files.remove(it); caret.removeChips(it) },
                onSend = { if (editingRun != null) saveEdit() else send(sendDelivery) },
                onQueue = if (state.running) ({ send(Delivery.QUEUE) }) else null,
                onSteer = if (state.running) ({ send(Delivery.STEER) }) else null,
                onStop = { act("Stopping") { thread.stop() } },
                onDismissError = { error = null },
                locked = when {
                    pending?.isQuestion == true -> "Answer the question above to continue"
                    pending != null -> APPROVAL_LOCK
                    else -> null
                },
                trayAbove = pending != null || state.queued.isNotEmpty() || stashOpen,
                editingQueued = editingRun != null,
                steerByDefault = steerFollowUps,
                onStash = ::stashDraft,
                stashCount = stashed.size,
                onOpenStash = { stashOpen = !stashOpen },
                onPaste = { uris -> scope.receivePasted(context, uris, MAX_PICKS - files.size) { if (files.size < MAX_PICKS) { files += it; caret.insertChips(listOf(it)) } } },
                // ponytail: the project's checkout, where T3 scans the thread's worktree; read the thread's worktreePath if worktree-only commands go missing
                workspace = project?.workspaceRoot?.ifBlank { null },
                canCompact = live && compactable && !state.running && pending == null && summary?.pill != StatusPill.WORKING,
                onScanWorkspace = session::refreshWorkspace,
                footer = {
                    val env by session.env.collectAsStateWithLifecycle()
                    // With subagents the pill over the composer leads to them; this one is for other background work.
                    if (!strip.visible && summary?.pill == StatusPill.WAITING) {
                        WaitingPill("Waiting") { open, close ->
                            Menu(open, close, side = MenuSide.ABOVE, alignEnd = true, minWidth = 220.dp) {
                                MenuLabel("Waiting on background work")
                                MenuItem("Stop", Icons.Square, enabled = live && state.stoppableRunId != null) { close(); act("Stopping") { thread.stop() } }
                            }
                        }
                    }
                    DeviceRow(env.label, live)
                },
            )
        }
        if (agentsOpen && strip.rows.isNotEmpty()) {
            AgentsSheet(
                strip,
                modelName = { id, slug -> server.provider(id)?.model(slug)?.name },
                onOpen = { id -> agentsOpen = false; openChild(id) },
                onStop = if (live) ({ r ->
                    stoppingAgents += r.id
                    scope.launch {
                        try {
                            thread.stopSubagent(r.id, r.childThreadId?.let { shell.subagentsOn(envId)[it]?.activeRunId })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = "Could not stop agent: " + EnvironmentSession.describe(e)
                        } finally {
                            stoppingAgents -= r.id
                        }
                    }
                }) else null,
                stopping = stoppingAgents,
                onDismiss = { agentsOpen = false },
            )
        }
        if (renaming) {
            RenameSheet(state.title ?: summary?.title.orEmpty(), onDismiss = { renaming = false }) { title ->
                renaming = false
                act(null) { thread.rename(title) }
            }
        }
        if (deleting) {
            DeleteThreadSheet(state.title ?: summary?.title ?: "Thread", onDismiss = { deleting = false }) {
                deleting = false
                act(null) { session.dispatch(Commands.delete(threadId)); nav.reset(Screen.Main(envId, null)) }
            }
        }
        viewing?.let { v -> ImageViewerDialog(v) { viewing = null } }
        playing?.let { m -> MediaViewerDialog(m) { playing = null } }
    } }
}

/**
 * T3's `UsageLimitRecoveryBanner`: when the limit resets, and the auto-resume switch while it can
 * still be scheduled. The copy changes once, at the reset, so it waits for that moment instead of ticking.
 */
@Composable
fun UsageLimitBanner(limit: UsageLimit, enabled: Boolean, onAutoResume: (Boolean) -> Unit) {
    var now by remember(limit) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(limit, now) {
        val wait = limit.resetAtMs - now
        if (wait > 0) { delay(wait + 50); now = System.currentTimeMillis() }
    }
    val action = when {
        !limit.canSchedule || limit.resetAtMs <= now -> null
        limit.autoResume -> "Cancel auto-resume"
        else -> "Resume at reset"
    }
    Alert(
        limit.description(now, ::clockTime), NoticeTone.WARNING, Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        title = "Usage limit reached",
        action = action?.takeIf { enabled }, onAction = { onAutoResume(!limit.autoResume) },
    )
}

/**
 * The thread as T3's chat view draws it, from plain state so the screenshot tests can show it:
 * the header with the sidebar button, project monogram, title and the ⋯ menu; the timeline in
 * T3's 46rem lane; and [bottom], the trays and the composer.
 */
@Composable
fun ThreadView(
    title: String,
    project: ProjectSummary?,
    subtitle: String?,
    subtitleError: Boolean,
    state: ThreadSession.State,
    host: TimelineHost,
    workingSince: Long,
    working: Boolean,
    onLoadOlder: () -> Unit,
    empty: @Composable () -> Unit = {},
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit = {},
    menuOpen: Boolean = false,
    onDiff: (DiffTotals) -> Unit = {},
    /** A line under the header, such as a subagent's way back to its parent. */
    banner: (@Composable () -> Unit)? = null,
    pullRequest: PullRequestBadge? = null,
    /** How much of [bottom]'s top is a floating pill over the thread rather than the composer. */
    floatingTop: Dp = 0.dp,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    val c = Candy.colors
    val shell = LocalShell.current
    var actions by remember { mutableStateOf(menuOpen) }
    ArtEmphasisEffect(ArtEmphasis.THREAD)
    Column(Modifier.fillMaxSize().page().windowInsetsPadding(BottomInsets)) {
        // The thread runs on under the composer and its pills; the list pads its end by their height
        // so the newest row can still scroll clear of them.
        var bottomPx by remember { mutableIntStateOf(0) }
        val bottomInset = with(LocalDensity.current) { bottomPx.toDp() }
        val toEnd = remember { ScrollToEnd() }
        // The thread also runs up under the header and the banner, which float over it, so no strip sits empty there.
        var topPx by remember { mutableIntStateOf(0) }
        val topInset = with(LocalDensity.current) { topPx.toDp() }
        Box(Modifier.fillMaxSize()) { CompositionLocalProvider(LocalScrollToEnd provides toEnd) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val side = maxOf(16.dp, (maxWidth - ChatLaneWidth) / 2)
                if (state.items.isEmpty()) {
                    Column(Modifier.fillMaxSize().padding(start = side, end = side, top = 16.dp + topInset, bottom = 16.dp + bottomInset)) { empty() }
                } else {
                    Timeline(state, host, workingSince, working, side, topInset, bottomInset, bottomInset - floatingTop, onLoadOlder)
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomPx = it.height }, contentAlignment = Alignment.BottomCenter) {
                Column(Modifier.widthIn(max = ChatLaneWidth + 24.dp).fillMaxWidth(), content = bottom)
            }
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().onSizeChanged { topPx = it.height }) {
            TopBar(
                title, subtitle = subtitle,
                subtitleColor = if (subtitleError) c.errorForeground else c.mutedForeground,
                leading = if (!shell.wide) ({ SidebarButton() }) else null,
                titleLead = project?.let { p -> { ProjectIcon(p, p.title) } },
                onTitleClick = { actions = true },
            ) {
                val actionsButton: @Composable () -> Unit = {
                    Box {
                        if (c.redesign) PillIcon(Icons.Ellipsis, "Thread actions") { actions = true }
                        else IconButton(Icons.Ellipsis, "Thread actions", tint = c.foreground) { actions = true }
                        Menu(actions, { actions = false }, alignEnd = true, minWidth = 220.dp) { menu { actions = false } }
                    }
                }
                pullRequest?.let { PullRequestChip(it, Modifier.padding(end = 4.dp), size = 16.dp) }
                if (c.redesign) {
                    val diff = remember(state.items) { latestDiff(state.items) }
                    HeaderPill(diff, onDiff, actionsButton)
                } else actionsButton()
            }
            if (banner != null) Box(Modifier.widthIn(max = ChatLaneWidth).fillMaxWidth().align(Alignment.CenterHorizontally)) { banner() }
            }
        } }
    }
}

/**
 * The timeline's "Scroll to end" for the pill row above the composer. The row shows it just left of the agents
 * pill, as the Mac's Redesign does (lazyScrollToEndPill), and sets [inRow] while it does; otherwise the timeline
 * floats it at the right end of where that row would be.
 */
/** The pills above the composer sit this far over its row; with the composer's own 6 dp, 8 dp in all. */
val PillRowGap = 2.dp

class ScrollToEnd {
    var action by mutableStateOf<(() -> Unit)?>(null)
    var inRow by mutableStateOf(false)
}

val LocalScrollToEnd = staticCompositionLocalOf<ScrollToEnd?> { null }

/** The Mac's "Scroll to end" pill: a down chevron and the words, on the same surface as the agents pill. */
@Composable
fun ScrollToEndPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Candy.colors
    val shape = RoundedCornerShape(Radius.md)
    Row(
        modifier.height(Pill.height).let { if (c.redesign) it.floating(shape) else it.clip(shape).background(c.popover).border(1.dp, c.border, shape) }
            .clickable(role = Role.Button, onClickLabel = "Jump to the newest message", onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.ChevronDown, c.mutedForeground, 12.dp)
        Txt("Scroll to end", CandyType.xs, c.secondaryLabel, maxLines = 1)
    }
}

@Composable
private fun Timeline(state: ThreadSession.State, host: TimelineHost, workingSince: Long, working: Boolean, side: Dp, topInset: Dp, bottomInset: Dp, composerTop: Dp, loadOlder: () -> Unit) {
    val c = Candy.colors
    val listState = rememberLazyListState()
    // Newest at the bottom with no scroll work: the list is reversed and laid out from the end.
    val reversed = remember(state.items) { state.items.asReversed() }
    val showWorking = state.running || working

    // A new newest row while reading the newest ones: keep it in view.
    val newest = reversed.firstOrNull()?.key
    LaunchedEffect(newest) {
        if (listState.firstVisibleItemIndex <= 2) listState.scrollToItem(0)
    }
    // Reaching the oldest loaded row pages in older history. After a failure it waits for Retry.
    val pageable by rememberUpdatedState(state.hasMoreHistory && state.olderError == null)
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= listState.layoutInfo.totalItemsCount - 3 }
            .collect { if (pageable) loadOlder() }
    }
    val scrolledUp by remember { derivedStateOf { listState.firstVisibleItemIndex > 4 } }
    val scope = rememberCoroutineScope()

    // Redesign's frosted composer and pills blur the thread as it scrolls under them.
    Box(Modifier.fillMaxSize().backdropSource()) {
        LazyColumn(
            // Rows fade out just above the composer instead of being cut at its edge; the last 8 dp
            // of the fade sits under the composer's rounded top.
            // Rows fade from below the agents pill, which floats over sharp rows, into the composer, and fade under
            // the header. ponytail: a fade, the RenderEffect blur chain drew nothing on a phone; retry a blur only with a device to check it on
            Modifier.fillMaxSize().bottomFade(30.dp, lift = (composerTop - 24.dp).coerceAtLeast(0.dp), top = topInset + 12.dp, topFrom = (topInset - 16.dp).coerceAtLeast(0.dp)),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(start = side, end = side, top = 8.dp + topInset, bottom = 16.dp + bottomInset),
        ) {
            if (showWorking) item(key = "working", contentType = "working") { WorkingRow(workingSince, state.queued.size) }
            items(reversed, key = { it.key }, contentType = { contentType(it) }) { item ->
                Box(Modifier.padding(top = rowGap(item).dp)) {
                    when (item) {
                        is ToolGroup -> ToolGroupView(item, host)
                        is SubagentGroup -> SubagentGroupView(item, host)
                        is TimelineRow -> RowView(item, host)
                    }
                }
            }
            if (state.hasMoreHistory || state.olderError != null) {
                item(key = "older", contentType = "older") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        when {
                            state.loadingOlder -> Txt("Loading earlier messages", CandyType.xs, c.mutedForeground)
                            state.olderError != null -> Alert("Could not load earlier messages: ${state.olderError}", NoticeTone.NEUTRAL, action = "Retry", onAction = loadOlder)
                            else -> CButton("Load earlier messages", kind = ButtonKind.GHOST, size = ButtonSize.SM, onClick = loadOlder)
                        }
                    }
                }
            }
        }
        val toEnd = LocalScrollToEnd.current
        val jump: () -> Unit = remember(listState) { { scope.launch { listState.scrollToItem(0) } } }
        LaunchedEffect(scrolledUp, toEnd) { toEnd?.action = if (scrolledUp) jump else null }
        if (scrolledUp && toEnd?.inRow != true) {
            ScrollToEndPill(jump, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp + Pill.inset, bottom = PillRowGap + composerTop))
        }
    }
}

private fun contentType(item: TimelineItem): Any = when (item) {
    is ToolGroup -> "group"
    is SubagentGroup -> "agents"
    is TimelineRow -> if (item.row.type == "checkpoint") "checkpoint" else item.kind
}

/**
 * A draft for a new thread in one project (T3's new-thread draft, 04-new-thread-draft). The first
 * send creates the thread with the picked model and modes (`thread.create`, then
 * `message.dispatch` with a title seed), then opens it.
 */
@Composable
fun NewThreadScreen(graph: AppGraph, nav: Navigator, envId: String, projectId: String) {
    val session = graph.environments.session(envId)
    if (session == null) {
        LaunchedEffect(Unit) { nav.pop() }
        return
    }
    val server by session.server.collectAsStateWithLifecycle()
    val connection by session.state.collectAsStateWithLifecycle()
    val shell by session.threads.collectAsStateWithLifecycle()
    val project = remember(shell, projectId) { shell.groups.firstOrNull { it.project?.id == projectId }?.project }
    val live = connection is ConnectionState.Live
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Candy.colors
    var draft by rememberSaveable { mutableStateOf("") }
    var model by remember { mutableStateOf(server.modelForNewThread(null)) }
    var runtimeMode by rememberSaveable { mutableStateOf<String?>(null) }
    var interactionMode by rememberSaveable { mutableStateOf("default") }
    // Where the thread runs: the checkout as it is unless the user picks a branch or a new worktree.
    var workspace by remember { mutableStateOf<WorkspaceChoice>(WorkspaceChoice.Local) }
    var picking by remember { mutableStateOf(false) }
    var refs by remember { mutableStateOf<List<VcsRef>?>(null) }
    var refsError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(picking) {
        val root = project?.workspaceRoot?.ifBlank { null }
        if (!picking || root == null || refs != null) return@LaunchedEffect
        refsError = null
        try {
            refs = VcsRef.parse(session.request("vcs.listRefs", Commands.listRefs(root)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            refsError = EnvironmentSession.describe(e)
        }
    }
    val files = remember { mutableStateListOf<PickedFile>() }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(server) { if (model == null) model = server.modelForNewThread(null) }
    val planMode by graph.planMode.value.collectAsStateWithLifecycle()
    val modeChoice = InteractionModeChoice.resolve(planMode, model?.instanceId?.let(server::provider), interactionMode)
    val settings = ComposerSettings(model, runtimeMode ?: server.defaultRuntimeMode, modeChoice.mode)
    val caret = remember { ComposerCaret() }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICKS)) { uris -> attachPicks(context, uris, files, caret) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> attachPicks(context, uris, files, caret) }

    var viewing by remember { mutableStateOf<ViewerState?>(null) }
    var playing by remember { mutableStateOf<MediaViewerState?>(null) }
    val images = remember(session) {
        SessionImages(graph.images, session, null, { items, index -> viewing = ViewerState(items, index) }) { item, at -> playing = MediaViewerState(item, at) }
    }

    fun startThread() {
        val m = model ?: return
        val text = draft.trim()
        busy = "Starting"
        error = null
        scope.launch {
            try {
                val uploaded = uploadAll(context, session, files.toList()) { busy = it }
                busy = "Starting"
                val threadId = Commands.newId()
                val strategy = workspace.strategy()
                if (strategy == null) {
                    session.dispatch(Commands.createThread(threadId, projectId, "New thread", m, settings.runtimeMode, settings.interactionMode))
                    session.dispatch(Commands.sendMessage(threadId, text, uploaded,
                        titleSeed = text.lineSequence().firstOrNull { it.isNotBlank() }?.take(80)))
                    Timeline.mark("thread.created", threadId.take(8))
                } else {
                    // A worktree is made before the call returns, so it gets longer than a command.
                    busy = if (workspace is WorkspaceChoice.Worktree) "Creating the worktree" else "Starting"
                    val start = Timeline.nowMs()
                    session.request("orchestration.launchThread",
                        Commands.launchThread(threadId, projectId, m, settings.runtimeMode, settings.interactionMode, strategy, text, uploaded),
                        timeoutMs = 120_000)
                    Timeline.span("thread.launched", start, threadId.take(8))
                }
                nav.reset(Screen.Main(envId, threadId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = EnvironmentSession.describe(e)
            } finally {
                busy = null
            }
        }
    }

    ArtEmphasisEffect(ArtEmphasis.HERO)
    CompositionLocalProvider(LocalImages provides images) { Box(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().page().windowInsetsPadding(BottomInsets)) {
        TopBar("New thread", onBack = { nav.pop() }, subtitle = if (live) null else connection.label(), titleLead = project?.let { p -> { ProjectIcon(p, p.title) } })
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProjectIcon(project, project?.title ?: "?", size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Txt(project?.title ?: "Project", CandyType.smMedium, c.mutedForeground)
            }
            Spacer(Modifier.height(12.dp))
            Txt("What should we work on?", CandyType.xxl, c.foreground)
            if (project?.workspaceRoot?.isNotBlank() == true) {
                Spacer(Modifier.height(6.dp))
                Txt(project.workspaceRoot, CandyType.monoSmall, c.mutedForeground, maxLines = 2)
            }
        }
        if (project?.workspaceRoot?.isNotBlank() == true) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center) {
                SelectChip(workspace.label, icon = if (workspace is WorkspaceChoice.Worktree) Icons.FolderPlus else Icons.GitBranch,
                    description = "Where the thread runs", enabled = live, open = picking, labelMax = 260.dp) { picking = true }
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.widthIn(max = ChatLaneWidth + 24.dp).fillMaxWidth()) {
                Composer(
                    text = draft, onText = { dropUnchipped(draft, it, files); draft = it }, caret = caret, settings = settings, server = server,
                    running = false, canStop = false, files = files, busy = busy, error = error, connected = live && model != null,
                    onModel = { model = it },
                    onRuntimeMode = { runtimeMode = it },
                    onTogglePlan = if (modeChoice.enabled) ({ interactionMode = if (interactionMode == "plan") "default" else "plan" }) else null,
                    onAttach = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onRemoveFile = { files.remove(it); caret.removeChips(it) },
                    onSend = ::startThread,
                    onAttachFiles = { pickFiles.launch(arrayOf("*/*")) },
                    onVoice = { note, now -> files += note; draft = ContextReferences.withVoiceNote(draft, note.reference); if (now) startThread() },
                    onQueue = null,
                    onSteer = null,
                    onStop = {},
                    onDismissError = { error = null },
                    onPaste = { uris -> scope.receivePasted(context, uris, MAX_PICKS - files.size) { if (files.size < MAX_PICKS) { files += it; caret.insertChips(listOf(it)) } } },
                    workspace = project?.workspaceRoot?.ifBlank { null },
                    onScanWorkspace = session::refreshWorkspace,
                )
            }
        }
    }
    if (picking) {
        WorkspaceSheet(refs, refsError, workspace, project?.workspaceRoot.orEmpty(), onDismiss = { picking = false }) { workspace = it; picking = false }
    }
    }
    viewing?.let { v -> ImageViewerDialog(v) { viewing = null } }
    playing?.let { m -> MediaViewerDialog(m) { playing = null } }
    }
}

/**
 * Where a new thread runs (T3's branch toolbar on a draft): the checkout as it is, the checkout on
 * another branch, or a new worktree from a branch.
 */
@Composable
fun BoxScope.WorkspaceSheet(refs: List<VcsRef>?, error: String?, choice: WorkspaceChoice, projectRoot: String, onDismiss: () -> Unit, onPick: (WorkspaceChoice) -> Unit) {
    val c = Candy.colors
    var worktree by remember { mutableStateOf(choice is WorkspaceChoice.Worktree) }
    Sheet(onDismiss, "Where the thread runs") {
        ListRow("Current checkout", icon = Icons.Laptop, detail = "The project folder as it is", selected = choice == WorkspaceChoice.Local) { onPick(WorkspaceChoice.Local) }
        SwitchRow("New worktree", worktree, detail = "Work on a copy, starting from the branch you pick", icon = Icons.FolderPlus) { worktree = it }
        GroupLabel(if (worktree) "Start the worktree from" else "Switch the checkout to", Modifier.padding(horizontal = 24.dp))
        when {
            error != null -> Txt("Could not list branches: $error", CandyType.sm, c.errorForeground, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            refs == null -> Txt("Loading branches", CandyType.sm, c.mutedForeground, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            refs.isEmpty() -> Txt("No branches. The project may not be a Git repository.", CandyType.sm, c.mutedForeground, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            else -> for (ref in refs) {
                val pick = if (worktree) WorkspaceChoice.Worktree(ref.name) else WorkspaceChoice.Branch(ref, projectRoot)
                val detail = listOfNotNull(
                    "current".takeIf { ref.current }, "default".takeIf { ref.isDefault && !ref.current },
                    ref.worktreePath?.takeIf { !ref.current && it.trimEnd('/') != projectRoot.trimEnd('/') }?.let { "in $it" },
                ).joinToString(" · ").ifEmpty { null }
                ListRow(ref.name, icon = Icons.GitBranch, detail = detail, selected = pick == choice) { onPick(pick) }
            }
        }
    }
}
