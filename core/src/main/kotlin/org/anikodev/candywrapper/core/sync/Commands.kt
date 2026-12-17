package org.anikodev.candywrapper.core.sync

import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.anikodev.candywrapper.core.composer.ContextReferences
import org.anikodev.candywrapper.core.model.ModelSelection
import org.anikodev.candywrapper.core.model.SubagentRecord

/**
 * An uploaded attachment for `message.dispatch` (`ChatAttachment`, protocol.md 7.3). [contextId] is
 * its chip's id in the prompt; with one, the message also carries the record that binds the chip to
 * the upload (`buildMessageContext`).
 */
data class UploadedAttachment(val id: String, val name: String, val mimeType: String, val sizeBytes: Long, val contextId: String? = null) {
    val type: String get() = ContextReferences.attachmentKind(mimeType)
}

/** How a message sent during a run should land. [AUTO] lets the server or the provider's capabilities decide. */
enum class Delivery { AUTO, QUEUE, STEER }

/**
 * `orchestration.dispatchCommand` payloads (protocol.md 7.2, 7.3; contracts `orchestrationV2.ts:2703-3080`).
 * Each call mints a fresh `commandId`; retry an action only with the payload it returned.
 *
 * Content commands carry `createdBy: "user"` and `creationSource: "mobile"`, as T3's own phone app does.
 */
object Commands {
    const val SOURCE = "mobile"

    /** What Implement sends ahead of the plan (T3 `proposedPlan.ts` `PLAN_IMPLEMENTATION_PROMPT_PREFIX`). */
    const val IMPLEMENT_PLAN_PREFIX = "PLEASE IMPLEMENT THIS PLAN:\n"

    fun implementPlanText(markdown: String) = IMPLEMENT_PLAN_PREFIX + markdown.trim()

    fun newId(): String = UUID.randomUUID().toString()

    fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()

    private fun command(type: String, threadId: String, body: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("type", type)
        put("commandId", newId())
        put("threadId", threadId)
        body()
    }

    fun createThread(threadId: String, projectId: String, title: String, model: ModelSelection, runtimeMode: String, interactionMode: String) =
        command("thread.create", threadId) {
            put("createdBy", "user")
            put("creationSource", SOURCE)
            put("projectId", projectId)
            put("title", title)
            put("modelSelection", model.toJson())
            put("runtimeMode", runtimeMode)
            put("interactionMode", interactionMode)
            put("branch", JsonPrimitive(null as String?))
            put("worktreePath", JsonPrimitive(null as String?))
        }

    /**
     * `message.dispatch`. With no active run it starts at once. During a run: a server with
     * `serverResolvedCommandContext` gets `deliveryIntent` and decides; an older one gets an explicit
     * mode, queueing unless the user asked to steer (client-runtime `commands.ts:694-780`).
     */
    fun sendMessage(
        threadId: String,
        text: String,
        attachments: List<UploadedAttachment> = emptyList(),
        activeRunId: String? = null,
        delivery: Delivery = Delivery.AUTO,
        serverResolvesDelivery: Boolean = false,
        titleSeed: String? = null,
        model: ModelSelection? = null,
        messageId: String = newId(),
        /** The proposed plan this message implements, in this thread (`sourcePlanRef`). */
        sourcePlanId: String? = null,
    ) = command("message.dispatch", threadId) {
        put("createdBy", "user")
        put("creationSource", SOURCE)
        put("messageId", messageId)
        put("text", text)
        put("attachments", attachmentsJson(attachments))
        contextJson(attachments)?.let { put("context", it) }
        titleSeed?.trim()?.takeIf { it.isNotEmpty() }?.let { put("titleSeed", it) }
        model?.let { put("modelSelection", it.toJson()) }
        sourcePlanId?.let { planId -> put("sourcePlanRef", buildJsonObject { put("threadId", threadId); put("planId", planId) }) }
        val mode: JsonObject = when {
            serverResolvesDelivery -> {
                if (delivery != Delivery.QUEUE) put("deliveryIntent", if (delivery == Delivery.STEER) "steer" else "auto")
                mode(if (delivery == Delivery.QUEUE) "queue_after_active" else "start_immediately")
            }
            activeRunId == null -> mode("start_immediately")
            delivery == Delivery.STEER -> mode("steer_active", activeRunId)
            // ponytail: older servers queue by default; read providerSessions[].capabilities.turns if steering by default matters there.
            else -> mode("queue_after_active")
        }
        put("dispatchMode", mode)
    }

    private fun mode(type: String, targetRunId: String? = null) = buildJsonObject {
        put("type", type)
        targetRunId?.let { put("targetRunId", it) }
    }

    /** The Stop button: interrupts the run and holds the queue (protocol.md 8.5). */
    fun interrupt(threadId: String, runId: String) = command("run.interrupt", threadId) {
        put("runId", runId)
        put("holdQueue", true)
    }

    /** `subagent.stop` (contracts `orchestrationV2.ts:3917-3923`): the parent [threadId] ends one subagent of its run [runId]. */
    fun stopSubagent(threadId: String, runId: String, subagentId: String) = command("subagent.stop", threadId) {
        put("runId", runId)
        put("subagentId", subagentId)
    }

    /**
     * A subagent row's Stop, in order (`interruptThreadTurn`'s subagent branch, client-runtime operations/commands.ts:1027-1060):
     * `subagent.stop` on the parent, then for an app-owned task an interrupt of the child's [childRunId], since older
     * servers reject the first for those. The flag says whether a failure counts: the app-owned `subagent.stop` is best effort.
     */
    fun stopSubagentSteps(parentThreadId: String, record: SubagentRecord, childRunId: String?): List<Pair<JsonObject, Boolean>> {
        val stop = record.runId?.let { stopSubagent(parentThreadId, it, record.id) }
        val child = record.childThreadId
        if (record.origin == "app_owned" && child != null) {
            return listOfNotNull(stop?.let { it to false }, childRunId?.let { interrupt(child, it) to true })
        }
        return listOfNotNull(stop?.let { it to true })
    }

    fun cancelQueued(threadId: String, runId: String) = command("queued-run.cancel", threadId) { put("runId", runId) }

    fun resumeQueue(threadId: String) = command("queue.resume", threadId)

    /**
     * `queued-run.edit` (contracts `orchestrationV2.ts:3965-3975`): new text for a queued message. No
     * `attachments`, so the server keeps the message's own.
     */
    fun editQueued(threadId: String, runId: String, text: String) = command("queued-run.edit", threadId) {
        put("runId", runId)
        put("text", text)
    }

    /** `queued-run.reorder`: [runId] moves before [beforeRunId], or to the end when that is null. */
    fun reorderQueued(threadId: String, runId: String, beforeRunId: String?) = command("queued-run.reorder", threadId) {
        put("runId", runId)
        put("beforeRunId", JsonPrimitive(beforeRunId))
    }

    /** `queued-run.start`: Send now with nothing running starts the queued run as its own turn. */
    fun startQueued(threadId: String, runId: String) = command("queued-run.start", threadId) { put("runId", runId) }

    fun promoteToSteer(threadId: String, queuedRunId: String, targetRunId: String) = command("queued-message.promote-to-steer", threadId) {
        put("queuedRunId", queuedRunId)
        put("targetRunId", targetRunId)
    }

    /** An approval: `accept`, `acceptForSession`, `acceptAlways`, `decline` or `cancel`. */
    fun approve(threadId: String, requestId: String, decision: String) = command("runtime-request.respond", threadId) {
        put("requestId", requestId)
        put("decision", decision)
    }

    /** Answers to a question: per question id a string, or a list of strings for multi-select. */
    fun answer(threadId: String, requestId: String, answers: Map<String, Any>) = command("runtime-request.respond", threadId) {
        put("requestId", requestId)
        put("answers", buildJsonObject {
            for ((id, value) in answers) put(id, toJson(value))
        })
    }

    fun dismissQuestion(threadId: String, requestId: String) = command("thread.user-input.dismiss", threadId) { put("requestId", requestId) }

    fun rename(threadId: String, title: String) = command("thread.metadata.update", threadId) { put("title", title.trim()) }

    /**
     * `thread.fork` (protocol.md 7.2, contracts `orchestrationV2.ts:4011-4022`): a new thread [targetThreadId]
     * with [sourceThreadId]'s history up to its latest stable point. It names no `threadId` of its own.
     */
    fun fork(sourceThreadId: String, targetThreadId: String, title: String?) = buildJsonObject {
        put("type", "thread.fork")
        put("commandId", newId())
        put("createdBy", "user")
        put("creationSource", SOURCE)
        put("sourceThreadId", sourceThreadId)
        put("targetThreadId", targetThreadId)
        put("sourcePoint", buildJsonObject { put("type", "latest_stable") })
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { put("title", it) }
    }

    /**
     * Turns the usage-limit auto-resume on or off (`thread.metadata.update` `limitRecovery`,
     * contracts `OrchestrationV2LimitRecoveryUpdate`). [resetAt] goes back exactly as the shell sent it.
     */
    fun limitRecovery(threadId: String, runId: String, resetAt: String, autoResume: Boolean) = command("thread.metadata.update", threadId) {
        put("limitRecovery", buildJsonObject {
            put("runId", runId)
            put("resetAt", resetAt)
            put("autoResume", autoResume)
        })
    }

    /** Asks the server for a fresh title from the conversation (`thread.metadata.update` `regenerateTitle`). */
    fun regenerateTitle(threadId: String) = command("thread.metadata.update", threadId) { put("regenerateTitle", true) }

    /** Deletes the thread and its history for good (`thread.delete`). */
    fun delete(threadId: String) = command("thread.delete", threadId)

    fun archive(threadId: String) = command("thread.archive", threadId)

    fun unarchive(threadId: String) = command("thread.unarchive", threadId)

    /** The server keeps the newest watermark it has seen, so a late or repeated visit cannot move it back. */
    fun visit(threadId: String, visitedAtMs: Long) = command("thread.visit", threadId) { put("visitedAt", iso(visitedAtMs)) }

    fun markUnread(threadId: String) = command("thread.mark-unread", threadId)

    /** Parks the thread on the Settled shelf (`thread.settle`; capability `threadSettlement`). */
    fun settle(threadId: String) = command("thread.settle", threadId)

    fun unsettle(threadId: String) = command("thread.unsettle", threadId) { put("reason", "user") }

    /** Hides the thread until [untilMs] (`thread.snooze`; capability `threadSnooze`). */
    fun snooze(threadId: String, untilMs: Long) = command("thread.snooze", threadId) { put("snoozedUntil", iso(untilMs)) }

    /** Wakes a snoozed thread now. */
    fun unsnooze(threadId: String) = command("thread.unsnooze", threadId) { put("reason", "user") }

    /** Pins without an order key: the server keeps keyless pins newest first (capability `threadPinning`). */
    fun pin(threadId: String) = command("thread.pin", threadId)

    fun unpin(threadId: String) = command("thread.unpin", threadId)

    fun setRuntimeMode(threadId: String, mode: String) = command("thread.runtime-mode.set", threadId) { put("runtimeMode", mode) }

    fun setInteractionMode(threadId: String, mode: String) = command("thread.interaction-mode.set", threadId) { put("interactionMode", mode) }

    /**
     * Changing the model within a provider is `thread.model-selection.set`; changing the provider is
     * `provider.switch`, unless the server resolves it (`packages/shared/src/model.ts:18-25`).
     */
    fun setModel(threadId: String, currentInstanceId: String?, model: ModelSelection, serverResolves: Boolean) =
        command(if (serverResolves || currentInstanceId == null || currentInstanceId == model.instanceId) "thread.model-selection.set" else "provider.switch", threadId) {
            put("modelSelection", model.toJson())
        }

    /** `vcs.listRefs` input (contracts `git.ts` `VcsListRefsInput`): the local branches of [cwd]. */
    fun listRefs(cwd: String) = buildJsonObject {
        put("cwd", cwd)
        put("refKind", "local")
        put("limit", 100)
    }

    /**
     * `orchestration.launchThread` input (contracts `OrchestrationV2ThreadLaunchInput`): creates the
     * thread in [workspaceStrategy] and sends the first message in one call, as T3's client does for a
     * new thread with a worktree or branch. The title is the seed, and the server generates a better one.
     */
    fun launchThread(
        threadId: String, projectId: String, model: ModelSelection, runtimeMode: String, interactionMode: String,
        workspaceStrategy: JsonObject, text: String, attachments: List<UploadedAttachment> = emptyList(), messageId: String = newId(),
    ) = buildJsonObject {
        val seed = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80)
        put("commandId", newId())
        put("creationSource", SOURCE)
        put("threadId", threadId)
        put("projectId", projectId)
        put("title", seed ?: "New thread")
        put("generateTitle", seed != null)
        put("modelSelection", model.toJson())
        put("runtimeMode", runtimeMode)
        put("interactionMode", interactionMode)
        put("workspaceStrategy", workspaceStrategy)
        put("initialMessage", buildJsonObject {
            put("messageId", messageId)
            put("text", text)
            put("attachments", attachmentsJson(attachments))
            contextJson(attachments)?.let { put("context", it) }
        })
    }

    /** `context` for the attachments' chips, or null so the optional key stays out (protocol.md 3). */
    private fun contextJson(attachments: List<UploadedAttachment>) = ContextReferences.messageContext(
        attachments.mapNotNull { a -> a.contextId?.let { ContextReferences.attachmentRecord(it, a.id, a.name, a.mimeType, a.sizeBytes) } },
    )

    private fun attachmentsJson(attachments: List<UploadedAttachment>) = buildJsonArray {
        for (a in attachments) add(buildJsonObject {
            put("type", a.type)
            put("id", a.id)
            put("name", a.name)
            put("mimeType", a.mimeType)
            put("sizeBytes", a.sizeBytes)
        })
    }

    /** `server.refreshProviders` input (contracts `rpc.ts:608-617`): scan one provider's commands and skills in [cwd]. */
    fun refreshProviders(instanceId: String, cwd: String) = buildJsonObject {
        put("instanceId", instanceId)
        put("cwd", cwd)
    }

    /**
     * `scheduledTasks.upsert` for an interval task with no thread (contracts `scheduledTask.ts`
     * `ScheduledTaskUpsertInput`). A null [id] creates one; `threadId` is left out, so it belongs to no thread.
     */
    fun upsertScheduledTask(
        id: String?, title: String, prompt: String, enabled: Boolean, everyMs: Long, projectId: String,
        workspaceStrategy: JsonElement, modelSelection: JsonElement, runtimeMode: String, interactionMode: String, creationSource: String,
    ) = buildJsonObject {
        if (id != null) put("id", id)
        put("title", title)
        put("prompt", prompt)
        put("enabled", enabled)
        put("schedule", buildJsonObject { put("type", "interval"); put("everyMs", everyMs) })
        put("projectId", projectId)
        put("workspaceStrategy", workspaceStrategy)
        put("modelSelection", modelSelection)
        put("runtimeMode", runtimeMode)
        put("interactionMode", interactionMode)
        put("creationSource", creationSource)
    }

    /** `scheduledTasks.delete` (`ScheduledTaskDeleteInput`). */
    fun deleteScheduledTask(id: String) = buildJsonObject { put("id", id) }

    private fun toJson(value: Any): JsonElement = when (value) {
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map { toJson(it ?: "") })
        else -> JsonPrimitive(value.toString())
    }
}
