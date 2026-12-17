package org.anikodev.candywrapper.core

import kotlin.test.Test
import kotlin.test.assertEquals
import org.anikodev.candywrapper.core.model.ModelInfo
import org.anikodev.candywrapper.core.model.ModelSelection
import org.anikodev.candywrapper.core.model.OptionChoice
import org.anikodev.candywrapper.core.model.OptionDescriptor
import org.anikodev.candywrapper.core.model.OptionValue

class ModelSwitchTest {
    private fun effort(vararg ids: String) = OptionDescriptor("effort", "Effort", "select", ids.map { OptionChoice(it, it, it == "medium") })
    private val thinking = OptionDescriptor("thinking", "Thinking", "boolean", emptyList())
    private val opus = ModelInfo("opus", "Opus", listOf(effort("low", "medium", "high", "max"), thinking))
    private val sonnet = ModelInfo("sonnet", "Sonnet", listOf(effort("low", "medium", "high")))
    private val plain = ModelInfo("astra", "Astra", emptyList())

    @Test
    fun keepsAnEffortTheNewModelOffers() {
        val sel = ModelSelection("claude", "opus", listOf(OptionValue("effort", text = "high"), OptionValue("thinking", flag = true)))
        assertEquals(ModelSelection("claude", "sonnet", listOf(OptionValue("effort", text = "high"))), sel.switchedTo("claude", sonnet))
    }

    @Test
    fun dropsAnEffortTheNewModelLacks() {
        val sel = ModelSelection("claude", "opus", listOf(OptionValue("effort", text = "max")))
        val moved = sel.switchedTo("claude", sonnet)
        assertEquals(emptyList(), moved.options)
        assertEquals("medium", sonnet.options[0].current(moved)?.id)
    }

    @Test
    fun dropsEverythingOnAModelWithoutOptions() {
        val sel = ModelSelection("claude", "opus", listOf(OptionValue("effort", text = "low")))
        assertEquals(ModelSelection("codex", "astra"), sel.switchedTo("codex", plain))
    }

    @Test
    fun aStaleValueReadsAsTheDefault() {
        val sel = ModelSelection("claude", "sonnet", listOf(OptionValue("effort", text = "max")))
        assertEquals("medium", sonnet.options[0].current(sel)?.id)
    }
}
