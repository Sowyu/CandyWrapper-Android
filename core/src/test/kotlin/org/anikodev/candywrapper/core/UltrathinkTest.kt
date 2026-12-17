package org.anikodev.candywrapper.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str
import org.anikodev.candywrapper.core.model.OptionChoice
import org.anikodev.candywrapper.core.model.OptionDescriptor
import org.anikodev.candywrapper.core.model.ServerInfo
import org.anikodev.candywrapper.core.model.Ultrathink

class UltrathinkTest {
    private val effort = OptionDescriptor(
        "effort", "Reasoning", "select",
        listOf(OptionChoice("high", "High", true), OptionChoice("ultrathink", "Ultrathink", false)),
        promptInjectedValues = listOf("ultrathink"),
    )
    private val codexEffort = OptionDescriptor("reasoningEffort", "Reasoning", "select", listOf(OptionChoice("high", "High", true)))

    @Test
    fun recordedConfigDecodesTheInjectedValueAndPickersSkipIt() {
        val frames = Transcripts.load("01-basic")
        val id = Transcripts.requestId(frames, "server.getConfig")!!
        val exit = frames.first { it.dir == "recv" && it.body.str("_tag") == "Exit" && it.body.str("requestId") == id }
        val claude = ServerInfo.parse(exit.body.obj("exit")!!.obj("value")!!).provider("claudeAgent")!!
        val d = claude.models.first().options.first { it.id == "effort" }
        assertEquals(listOf("ultrathink"), d.promptInjectedValues)
        assertTrue(d.choices.any { it.id == "ultrathink" })
        assertEquals(listOf("low", "medium", "high", "xhigh", "max", "ultracode"), d.selectableChoices.map { it.id })
        assertTrue(Ultrathink.offered(claude.models.first().options))
    }

    @Test
    fun onlyAModelWithAnInjectedEffortOffersTheSwitch() {
        assertTrue(Ultrathink.offered(listOf(effort)))
        assertFalse(Ultrathink.offered(listOf(codexEffort)))
        assertFalse(Ultrathink.active(listOf(codexEffort), "ultrathink: fix it"))
        assertTrue(Ultrathink.active(listOf(effort), "please ULTRATHINK about it"))
        assertFalse(Ultrathink.active(listOf(effort), "ultrathinking is not the word"))
    }

    @Test
    fun theSwitchAddsAndRemovesThePrefix() {
        val on = Ultrathink.toggle("\n\n  Fix the bug", on = true)
        assertEquals("Ultrathink:\n  Fix the bug", on)
        // T3 strips `^Ultrathink:\s*`, so the first line's indent goes with it.
        assertEquals("Fix the bug", Ultrathink.toggle(on, on = false))
        assertEquals(Ultrathink.PREFIX, Ultrathink.toggle("", on = true))
        // Already on through the prefix or the body: nothing doubles.
        assertEquals(on, Ultrathink.toggle(on, on = true))
        assertEquals("ultrathink this", Ultrathink.toggle("ultrathink this", on = true))
    }

    @Test
    fun aSlashCommandNeverTakesThePrefix() {
        assertFalse(Ultrathink.canTurnOn("/compact now"))
        assertEquals("/compact", Ultrathink.toggle("/compact", on = true))
        assertTrue(Ultrathink.canTurnOn("a/b path"))
    }

    @Test
    fun theWordInTheBodyLocksTheEffort() {
        assertFalse(Ultrathink.inBody("Ultrathink:\nFix the bug"))
        assertTrue(Ultrathink.inBody("Ultrathink:\nultrathink about the bug"))
        assertTrue(Ultrathink.inBody("fix it, ultrathink"))
        // Turning off leaves the body's word, so the prompt still asks for it.
        assertEquals("fix it, ultrathink", Ultrathink.toggle("fix it, ultrathink", on = false))
    }

    @Test
    fun pickingAnEffortStripsOnlyThePrefix() {
        assertEquals("Fix the bug", Ultrathink.stripPrefix("ultrathink:   Fix the bug"))
        assertEquals("Fix the ultrathink bug", Ultrathink.stripPrefix("Fix the ultrathink bug"))
    }
}
