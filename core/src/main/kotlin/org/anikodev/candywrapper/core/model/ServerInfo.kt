package org.anikodev.candywrapper.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.bool
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str

/** One provider option picked for a model, `{id, value}` with a string or boolean value (contracts `model.ts:46-53`). */
@Serializable
data class OptionValue(val id: String, val text: String? = null, val flag: Boolean? = null)

/** `ModelSelection` (protocol.md 7.1). Always sent with `instanceId`, never the legacy `provider` key. */
@Serializable
data class ModelSelection(val instanceId: String, val model: String, val options: List<OptionValue> = emptyList()) {
    fun option(id: String): OptionValue? = options.firstOrNull { it.id == id }

    fun withOption(value: OptionValue) = copy(options = options.filterNot { it.id == value.id } + value)

    /**
     * This selection moved to [to] on [instanceId]: each picked option survives only where the new
     * model offers the same option with that value, so a "max" effort never rides onto a model whose
     * levels stop at high, and a flag never lands on a select.
     */
    fun switchedTo(instanceId: String, to: ModelInfo): ModelSelection = ModelSelection(
        instanceId, to.slug,
        options.filter { o ->
            val d = to.options.firstOrNull { it.id == o.id } ?: return@filter false
            if (d.type == "boolean") o.flag != null else o.text != null && d.choices.any { it.id == o.text }
        },
    )

    fun toJson(): JsonObject = buildJsonObject {
        put("instanceId", instanceId)
        put("model", model)
        if (options.isNotEmpty()) put("options", buildJsonArray {
            for (o in options) add(buildJsonObject {
                put("id", o.id)
                if (o.flag != null) put("value", o.flag) else put("value", o.text)
            })
        })
    }

    companion object {
        /** Decodes the array form and the legacy `{effort: "max"}` object form. */
        fun from(o: JsonObject?): ModelSelection? {
            o ?: return null
            val instance = o.str("instanceId") ?: o.str("provider") ?: return null
            val model = o.str("model") ?: return null
            val options = when (val raw = o["options"]) {
                is JsonArray -> raw.mapNotNull { (it as? JsonObject)?.let(::optionFrom) }
                is JsonObject -> raw.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { primitive(k, it) } }
                else -> emptyList()
            }
            return ModelSelection(instance, model, options)
        }

        private fun optionFrom(o: JsonObject): OptionValue? {
            val id = o.str("id") ?: return null
            return primitive(id, o["value"] as? JsonPrimitive ?: return null)
        }

        private fun primitive(id: String, p: JsonPrimitive): OptionValue =
            if (p.isString) OptionValue(id, text = p.content) else OptionValue(id, flag = p.booleanOrNull)
    }
}

data class OptionChoice(val id: String, val label: String, val isDefault: Boolean)

/**
 * A model's option: `select` has [choices], `boolean` has none. [promptInjectedValues] are select
 * values the prompt carries instead of the option, Claude's "ultrathink" (contracts `model.ts:29`).
 */
data class OptionDescriptor(
    val id: String,
    val label: String,
    val type: String,
    val choices: List<OptionChoice>,
    val promptInjectedValues: List<String> = emptyList(),
) {
    /** client-runtime `selectableProviderOptionChoices`: pickers never offer a prompt-injected value. */
    val selectableChoices: List<OptionChoice> get() = choices.filterNot { it.id in promptInjectedValues }

    val defaultChoice: OptionChoice? get() = choices.firstOrNull { it.isDefault } ?: choices.firstOrNull()

    /** The choice [selection] holds, else the default: a value the model no longer lists reads as the default. */
    fun current(selection: ModelSelection): OptionChoice? =
        selection.option(id)?.text?.let { t -> choices.firstOrNull { it.id == t } } ?: defaultChoice
}

/** One `ServerProviderUsageWindow`: its label and how much is used, 0 to 100. */
data class UsageWindow(val label: String, val usedPercent: Int)

data class ModelInfo(val slug: String, val name: String, val options: List<OptionDescriptor>)

/** `ServerProviderSlashCommand` (contracts `server.ts:101-106`): a command the provider expands from `/name`. */
data class SlashCommand(val name: String, val description: String? = null, val inputHint: String? = null)

/** `ServerProviderSkill` (contracts `server.ts:108-129`). */
data class ProviderSkill(
    val name: String,
    val path: String,
    val enabled: Boolean = true,
    val description: String? = null,
    val scope: String? = null,
    val displayName: String? = null,
    val shortDescription: String? = null,
    /** False for Claude Code's `user-invocable: false`: only the agent may start it. */
    val userInvocable: Boolean? = null,
)

/** `ServerProviderWorkspaceSnapshot`: the commands and skills the provider found in one checkout. */
data class WorkspaceCatalog(
    val cwd: String,
    val checkedAtMs: Long,
    val slashCommands: List<SlashCommand>,
    val skills: List<ProviderSkill>,
    val slashCommandsPending: Boolean = false,
)

/** One `ServerProvider` (protocol.md 9.6), trimmed to what the composer offers. */
data class ProviderInfo(
    val instanceId: String,
    val name: String,
    val driver: String,
    val ready: Boolean,
    val models: List<ModelInfo>,
    val showInteractionModeToggle: Boolean,
    /** Empty means every mode. */
    val runtimeModes: List<String>,
    /** `status`: ready, warning, error or disabled. */
    val status: String = "ready",
    val message: String? = null,
    /** The signed-in account, `auth.email`, and its plan, `auth.label`. */
    val authEmail: String? = null,
    val authLabel: String? = null,
    /** The most-used `usageLimits` window, when the provider reports any. */
    val usage: UsageWindow? = null,
    val slashCommands: List<SlashCommand> = emptyList(),
    val skills: List<ProviderSkill> = emptyList(),
    val workspaces: List<WorkspaceCatalog> = emptyList(),
) {
    fun model(slug: String) = models.firstOrNull { it.slug == slug }

    private fun workspace(cwd: String?) = cwd?.let { c -> workspaces.firstOrNull { it.cwd == c } }

    /** client-runtime `resolveProviderSlashCommandsForCwd`: the checkout's list, else the provider's. */
    fun slashCommandsFor(cwd: String?): List<SlashCommand> = workspace(cwd)?.slashCommands ?: slashCommands

    /** client-runtime `resolveProviderSkillsForCwd`. */
    fun skillsFor(cwd: String?): List<ProviderSkill> = workspace(cwd)?.skills ?: skills

    /** `hasCurrentProviderWorkspaceSnapshot`: a finished scan of [cwd] younger than the 5 minute TTL. */
    fun hasCurrentWorkspace(cwd: String?, nowMs: Long): Boolean =
        workspace(cwd)?.let { !it.slashCommandsPending && nowMs - it.checkedAtMs < WORKSPACE_TTL_MS } == true

    companion object {
        /** contracts `PROVIDER_WORKSPACE_SNAPSHOT_TTL_MS`. */
        const val WORKSPACE_TTL_MS = 5 * 60_000L
    }
}

/**
 * web `resolveComposerInteractionMode`: the Plan toggle is offered only with the Plan mode setting
 * on and a known provider that shows it; otherwise every turn runs in `default` mode.
 */
data class InteractionModeChoice(val enabled: Boolean, val mode: String) {
    companion object {
        fun resolve(planModeEnabled: Boolean, provider: ProviderInfo?, mode: String): InteractionModeChoice {
            val enabled = planModeEnabled && provider != null && provider.showInteractionModeToggle
            return InteractionModeChoice(enabled, if (enabled) mode else "default")
        }
    }
}

/**
 * What the composer needs from `server.getConfig`: providers with their models, the defaults for
 * new threads, and whether the server picks queue or steer for a message sent during a run.
 */
data class ServerInfo(
    val providers: List<ProviderInfo> = emptyList(),
    val defaultModel: ModelSelection? = null,
    val defaultRuntimeMode: String = "full-access",
    val serverResolvesDelivery: Boolean = false,
    /** `capabilities.threadSettlement`: Settle and Un-settle. */
    val threadSettlement: Boolean = false,
    /** `capabilities.threadSnooze`: Snooze and Wake. */
    val threadSnooze: Boolean = false,
    /** `capabilities.threadPinning`: Pin and Unpin. */
    val threadPinning: Boolean = false,
) {
    fun provider(instanceId: String) = providers.firstOrNull { it.instanceId == instanceId }

    /** `server.refreshProviders` answers with fresh providers; they replace the ones with the same instance. */
    fun withProviders(fresh: List<ProviderInfo>): ServerInfo {
        val byId = fresh.associateBy { it.instanceId }
        return copy(providers = providers.map { byId[it.instanceId] ?: it } + fresh.filter { f -> providers.none { it.instanceId == f.instanceId } })
    }

    /** The model a new thread starts on: the project's, then the server's, then the first ready model. */
    fun modelForNewThread(projectDefault: ModelSelection?): ModelSelection? =
        projectDefault ?: defaultModel ?: providers.firstOrNull { it.ready && it.models.isNotEmpty() }?.let { p ->
            ModelSelection(p.instanceId, p.models.first().slug)
        }

    companion object {
        val RUNTIME_MODES = listOf("approval-required", "auto-accept-edits", "auto", "full-access")

        fun parse(config: JsonObject): ServerInfo {
            val providers = providers(config)
            val settings = config.obj("settings")
            val caps = config.obj("environment")?.obj("capabilities")
            return ServerInfo(
                providers = providers,
                defaultModel = ModelSelection.from(settings?.obj("defaultModelSelection")),
                defaultRuntimeMode = settings?.str("defaultRuntimeMode")?.takeIf { it in RUNTIME_MODES } ?: "full-access",
                serverResolvesDelivery = caps?.bool("serverResolvedCommandContext") == true,
                threadSettlement = caps?.bool("threadSettlement") == true,
                threadSnooze = caps?.bool("threadSnooze") == true,
                threadPinning = caps?.bool("threadPinning") == true,
            )
        }

        /** The `providers` array of `server.getConfig` or `server.refreshProviders`. */
        fun providers(o: JsonObject): List<ProviderInfo> = o.arr("providers").orEmpty().mapNotNull { (it as? JsonObject)?.let(::provider) }

        private fun slashCommands(a: JsonArray?) = a.orEmpty().mapNotNull { c ->
            val co = c as? JsonObject ?: return@mapNotNull null
            SlashCommand(co.str("name")?.trim()?.ifEmpty { null } ?: return@mapNotNull null, co.str("description"), co.obj("input")?.str("hint"))
        }

        private fun skills(a: JsonArray?) = a.orEmpty().mapNotNull { k ->
            val ko = k as? JsonObject ?: return@mapNotNull null
            ProviderSkill(
                name = ko.str("name")?.trim()?.ifEmpty { null } ?: return@mapNotNull null,
                path = ko.str("path").orEmpty(),
                enabled = ko.bool("enabled") != false,
                description = ko.str("description"),
                scope = ko.str("scope"),
                displayName = ko.str("displayName"),
                shortDescription = ko.str("shortDescription"),
                userInvocable = ko.bool("userInvocable"),
            )
        }

        private fun provider(o: JsonObject): ProviderInfo? {
            val id = o.str("instanceId") ?: return null
            if (o.bool("enabled") == false) return null
            val models = o.arr("models").orEmpty().mapNotNull { m ->
                val mo = m as? JsonObject ?: return@mapNotNull null
                val slug = mo.str("slug") ?: return@mapNotNull null
                val options = mo.obj("capabilities")?.arr("optionDescriptors").orEmpty().mapNotNull { d ->
                    val dobj = d as? JsonObject ?: return@mapNotNull null
                    OptionDescriptor(
                        id = dobj.str("id") ?: return@mapNotNull null,
                        label = dobj.str("label") ?: dobj.str("id")!!,
                        type = dobj.str("type") ?: "select",
                        choices = dobj.arr("options").orEmpty().mapNotNull { c ->
                            val co = c as? JsonObject ?: return@mapNotNull null
                            OptionChoice(co.str("id") ?: return@mapNotNull null, co.str("label") ?: co.str("id")!!, co.bool("isDefault") == true)
                        },
                        promptInjectedValues = dobj.arr("promptInjectedValues").orEmpty().mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.ifEmpty { null } },
                    )
                }
                ModelInfo(slug, mo.str("name") ?: slug, options)
            }
            return ProviderInfo(
                instanceId = id,
                name = o.str("displayName") ?: o.str("driver") ?: id,
                driver = o.str("driver") ?: id,
                ready = o.bool("installed") != false && (o.str("status") ?: "ready") == "ready",
                models = models,
                showInteractionModeToggle = o.bool("showInteractionModeToggle") != false,
                runtimeModes = o.arr("supportedRuntimeModes").orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
                status = o.str("status") ?: "ready",
                message = o.str("message"),
                authEmail = o.obj("auth")?.str("email")?.trim()?.ifEmpty { null },
                authLabel = o.obj("auth")?.str("label")?.trim()?.ifEmpty { null },
                usage = o.obj("usageLimits")?.takeIf { it.obj("unavailable") == null }?.arr("windows").orEmpty()
                    .mapNotNull { w -> (w as? JsonObject)?.let { wo -> wo.str("label")?.let { l -> (wo["usedPercent"] as? JsonPrimitive)?.doubleOrNull?.let { UsageWindow(l, it.coerceIn(0.0, 100.0).roundToInt()) } } } }
                    .maxByOrNull { it.usedPercent },
                slashCommands = slashCommands(o.arr("slashCommands")),
                skills = skills(o.arr("skills")),
                workspaces = o.arr("workspaceSnapshots").orEmpty().mapNotNull { w ->
                    val wo = w as? JsonObject ?: return@mapNotNull null
                    WorkspaceCatalog(
                        cwd = wo.str("cwd") ?: return@mapNotNull null,
                        checkedAtMs = wo.str("checkedAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
                        slashCommands = slashCommands(wo.arr("slashCommands")),
                        skills = skills(wo.arr("skills")),
                        slashCommandsPending = wo.bool("slashCommandsPending") == true,
                    )
                },
            )
        }
    }
}
