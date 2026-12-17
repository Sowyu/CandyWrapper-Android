package org.anikodev.candywrapper.core.model

import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.long
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str

/**
 * What a thread would have cost at API prices, ported from CandyWrapper's `ThreadCostEstimate`
 * (Features/Thread/ThreadCostEstimate.swift); Redesign shows it in the header pill. Each provider turn
 * reports its totals as `turnTokenUsage` when it ends (providerRuntime.ts:321-347): input counts cache
 * reads and writes, output counts reasoning. A turn that ended without totals counts its latest request's
 * `tokenUsage`. A running turn counts nothing until it ends, so the figure never rises and falls.
 */
object ThreadCost {
    /** USD per million tokens. */
    data class Price(val input: Double, val cachedInput: Double, val output: Double, val cacheWrite: Double = input * 1.25)

    // ponytail: the Mac's fixed table of 2026-11-20 (LiteLLM's list, the Claude and OpenAI pricing pages); unknown models count nothing and mark the figure a lower bound. Read the server's price table once the wire exposes it.
    private val prices = mapOf(
        "claude-fable-5-2" to Price(8.0, 0.2, 40.0),
        "claude-fable-5-1" to Price(10.0, 0.25, 50.0),
        "claude-opus-5-5" to Price(4.0, 0.2, 20.0),
        "claude-sonnet-5-5" to Price(2.0, 0.1, 10.0),
        "claude-fable-5" to Price(10.0, 1.0, 50.0),
        "claude-opus-5" to Price(5.0, 0.5, 25.0),
        "claude-sonnet-5" to Price(2.0, 0.2, 10.0),
        "claude-opus-4-8" to Price(5.0, 0.5, 25.0),
        "claude-opus-4-7" to Price(5.0, 0.5, 25.0),
        "claude-haiku-5-5" to Price(0.1, 0.01, 0.5),
        "claude-opus-4-6" to Price(5.0, 0.5, 25.0),
        "claude-sonnet-4-6" to Price(3.0, 0.3, 15.0),
        "claude-haiku-4-5" to Price(1.0, 0.1, 5.0),
        "claude-opus-4-5" to Price(5.0, 0.5, 25.0),
        "gpt-6-astra" to Price(10.0, 1.0, 50.0),
        "gpt-6.1-sol" to Price(2.0, 0.1, 10.0),
        "gpt-6-sol" to Price(2.0, 0.2, 10.0),
        "gpt-6-luna" to Price(0.1, 0.01, 0.5),
        "gpt-5.6-sol" to Price(4.0, 0.4, 20.0),
        "gpt-5.6-terra" to Price(2.0, 0.2, 12.0),
        "gpt-5.6-luna" to Price(0.2, 0.02, 1.2),
        "gpt-5.5" to Price(5.0, 0.5, 30.0),
        "gpt-5.4-mini" to Price(0.75, 0.075, 4.5),
    )

    /** The price of [model], ignoring a `[1m]` context tag and a date suffix such as `-20251001`. */
    fun price(model: String): Price? {
        val key = model.lowercase().substringBefore('[').replace(Regex("-\\d{8}$"), "")
        return prices[key]
    }

    /** Token totals; [input] counts cache reads and writes. */
    data class Tokens(val input: Double = 0.0, val cached: Double = 0.0, val cacheWrite: Double = 0.0, val output: Double = 0.0) {
        operator fun plus(o: Tokens) = Tokens(input + o.input, cached + o.cached, cacheWrite + o.cacheWrite, output + o.output)
    }

    /** One subagent thread's own turns, priced by its own models. */
    data class Subagent(val title: String, val models: List<String>, val tokens: Tokens, val usd: Double)

    /** The estimate split by kind of token, with the models it was priced as. */
    data class Breakdown(
        val tokens: Tokens = Tokens(),
        val inputUsd: Double = 0.0,
        val cachedUsd: Double = 0.0,
        val cacheWriteUsd: Double = 0.0,
        val outputUsd: Double = 0.0,
        /** In order of first use. */
        val models: List<String> = emptyList(),
        /** Every subagent thread under this one with usage, nested ones included, depth first. */
        val subagents: List<Subagent> = emptyList(),
        /** Subagent threads left out because their records couldn't be read. */
        val subagentsUnread: Int = 0,
        /** Models without a price, this thread's and its subagents'. Their turns count nothing. */
        val unpricedModels: List<String> = emptyList(),
        /** Ended turns without totals, counted from their latest request alone. */
        val partialTurns: Int = 0,
    ) {
        val isLowerBound: Boolean get() = unpricedModels.isNotEmpty() || partialTurns > 0 || subagentsUnread > 0
        val ownUsd: Double get() = inputUsd + cachedUsd + cacheWriteUsd + outputUsd
        val subagentsUsd: Double get() = subagents.sumOf { it.usd }
        val usd: Double get() = ownUsd + subagentsUsd
        /** "$1.23", or "≥ $1.23" when it is a lower bound. */
        val label: String get() = (if (isLowerBound) "≥ " else "") + label(usd)
        /** The pill shows from the first cent: "$0.00" says nothing (DitherHeaderPillView.arranged). */
        val shows: Boolean get() = usd >= 0.005

        internal fun add(t: Tokens, p: Price, model: String) = copy(
            tokens = tokens + t,
            inputUsd = inputUsd + maxOf(0.0, t.input - t.cached - t.cacheWrite) * p.input / 1e6,
            cachedUsd = cachedUsd + t.cached * p.cachedInput / 1e6,
            cacheWriteUsd = cacheWriteUsd + t.cacheWrite * p.cacheWrite / 1e6,
            outputUsd = outputUsd + t.output * p.output / 1e6,
            models = if (model in models) models else models + model,
        )
    }

    /** A subagent thread as the estimate reads it: [own] is its [own] breakdown, null when unread; [reading] while its first read runs. */
    data class Child(val id: String, val title: String, val own: Breakdown?, val reading: Boolean = false)

    /**
     * The `orchestration.getThreadProjection` input for a thread's cost: only the records [own] reads. A
     * 6316 server answers these slices without the transcript (`fields`, `omitCheckpointFiles`,
     * orchestrationV2.ts:4547-4556, CandyWrapper f290584e); older servers ignore the keys and answer the
     * whole projection, which [own] reads the same.
     */
    fun sliceRequest(threadId: String): JsonObject = buildJsonObject {
        put("threadId", threadId)
        putJsonArray("fields") { for (f in listOf("runs", "attempts", "nodes", "providerTurns")) add(JsonPrimitive(f)) }
        put("omitCheckpointFiles", true)
    }

    /** One thread's own turns from its projection, no models when it has none. [threadModel] stands in when the slice has no `thread`. */
    fun own(projection: JsonObject, threadModel: String? = null): Breakdown {
        val runByAttempt = HashMap<String, String>()
        for (a in projection.arr("attempts").objects()) { val id = a.str("id") ?: continue; a.str("runId")?.let { runByAttempt.putIfAbsent(id, it) } }
        val modelByRun = HashMap<String, String>()
        var latest: Pair<Long, String?>? = null
        for (r in projection.arr("runs").objects()) {
            val id = r.str("id") ?: continue
            val model = r.obj("modelSelection")?.str("model")
            model?.let { modelByRun.putIfAbsent(id, it) }
            val ordinal = r.long("ordinal") ?: 0
            if (latest == null || ordinal > latest.first) latest = ordinal to model
        }
        val runByNode = HashMap<String, String>()
        for (n in projection.arr("nodes").objects()) { val id = n.str("id") ?: continue; n.str("runId")?.let { runByNode.putIfAbsent(id, it) } }
        // A turn with no run of its own, like a Codex subagent's turn in its child thread, takes the latest run's model, else the thread's.
        val fallback = latest?.second ?: projection.obj("thread")?.obj("modelSelection")?.str("model") ?: threadModel
        var result = Breakdown()
        for (turn in projection.arr("providerTurns").objects()) {
            val tokens = tokens(turn) ?: continue
            val run = turn.str("runAttemptId")?.let(runByAttempt::get) ?: turn.str("nodeId")?.let(runByNode::get)
            val model = run?.let(modelByRun::get) ?: fallback ?: "an unknown model"
            val price = price(model)
            if (price == null) {
                if (model !in result.unpricedModels) result = result.copy(unpricedModels = result.unpricedModels + model)
                continue
            }
            if (turn.obj("turnTokenUsage")?.num("inputTokens") == null) result = result.copy(partialTurns = result.partialTurns + 1)
            result = result.add(tokens, price, model)
        }
        return result
    }

    /** A turn's totals, else its latest request once it has ended. Null while it runs. */
    internal fun tokens(turn: JsonObject): Tokens? {
        turn.obj("turnTokenUsage")?.let { u ->
            val input = u.num("inputTokens")
            val output = u.num("outputTokens")
            if (input != null && output != null) return Tokens(input, u.num("cachedInputTokens") ?: 0.0, u.num("cacheCreationTokens") ?: 0.0, output)
        }
        val status = turn.str("status")
        if (status == "running" || status == "pending") return null
        val u = turn.obj("tokenUsage") ?: return null
        val input = u.num("inputTokens") ?: return null
        val output = u.num("outputTokens") ?: return null
        return Tokens(input, u.num("cachedInputTokens") ?: 0.0, 0.0, output)
    }

    /**
     * The open thread's estimate with every subagent thread under it, each priced by its own models.
     * Subagent turns count in their own threads only: T3 scopes a turn's totals to the main agent.
     * Null when nothing priced has usage yet or a subagent's first read is in flight, so the figure
     * appears once with its subagents instead of jumping when they arrive.
     */
    fun breakdown(own: Breakdown, id: String, children: (String) -> List<Child>): Breakdown? {
        var result = own
        val seen = hashSetOf(id)
        var reading = false
        fun walk(parent: String) {
            for (child in children(parent)) {
                if (!seen.add(child.id)) continue
                val b = child.own
                when {
                    b != null -> {
                        result = result.copy(
                            unpricedModels = result.unpricedModels + b.unpricedModels.filter { it !in result.unpricedModels },
                            partialTurns = result.partialTurns + b.partialTurns,
                            subagents = if (b.models.isEmpty()) result.subagents else result.subagents + Subagent(child.title, b.models, b.tokens, b.ownUsd),
                        )
                    }
                    child.reading -> reading = true
                    else -> result = result.copy(subagentsUnread = result.subagentsUnread + 1)
                }
                walk(child.id)
            }
        }
        walk(id)
        if (reading) return null
        return if (result.models.isEmpty() && result.subagents.isEmpty()) null else result
    }

    /** "$0.00", as Capy's tab bar shows it. */
    fun label(usd: Double): String = String.format(Locale.US, "$%.2f", usd)

    /** Sub-cent amounts keep four places, as `formatContextWindowCost` does (ContextWindowMeter.logic.ts:139-145). */
    fun money(usd: Double): String = if (usd > 0 && usd < 0.01) String.format(Locale.US, "$%.4f", usd) else label(usd)

    /** `formatTokens` (usageFormat.ts): three significant figures with a unit, `19.9B`, `76.7M`, `804K`. */
    fun tokensLabel(value: Double): String {
        val a = kotlin.math.abs(value)
        fun trim(v: Double): String {
            val digits = if (kotlin.math.abs(v) >= 100) 0 else if (kotlin.math.abs(v) >= 10) 1 else 2
            val s = String.format(Locale.US, "%.${digits}f", v)
            return if ('.' in s && s.substringAfter('.').all { it == '0' }) s.substringBefore('.') else s
        }
        return when {
            a >= 1e12 -> trim(value / 1e12) + "T"
            a >= 1e9 -> trim(value / 1e9) + "B"
            a >= 1e6 -> trim(value / 1e6) + "M"
            a >= 1e3 -> trim(value / 1e3) + "K"
            else -> String.format(Locale.US, "%,d", kotlin.math.floor(value + 0.5).toLong())
        }
    }

    /** "haiku-5-5" for "claude-haiku-5-5"; other providers keep their names. */
    fun shortModel(model: String): String = model.removePrefix("claude-")

    /** The card's closing note: what the figure counts and what it leaves out (ThreadCostDetailsView.note). */
    fun note(b: Breakdown): String {
        val text = StringBuilder()
        if (b.models.isNotEmpty()) text.append("Priced as ${b.models.joinToString(", ")}. ")
        if (b.subagents.isNotEmpty()) text.append("Includes subagents' own tokens, each at its own model's price. ")
        if (b.unpricedModels.isNotEmpty()) text.append("Turns on ${b.unpricedModels.joinToString(", ")} left out: no price. ")
        if (b.partialTurns > 0) text.append(if (b.partialTurns == 1) "1 turn counted from a partial report. " else "${b.partialTurns} turns counted from a partial report. ")
        if (b.subagentsUnread > 0) text.append(if (b.subagentsUnread == 1) "1 subagent left out: usage couldn't be read." else "${b.subagentsUnread} subagents left out: usage couldn't be read.")
        return text.toString().trim()
    }

    private fun JsonArray?.objects(): List<JsonObject> = this?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
}
