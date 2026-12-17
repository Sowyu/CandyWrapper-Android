package org.anikodev.candywrapper.core.model

/**
 * Claude's Ultrathink effort, which the prompt carries instead of the model selection (shared
 * `model.ts` `isClaudeUltrathinkPrompt`, `applyClaudePromptEffortPrefix`; client-runtime
 * `getPromptControlledTraits`, `getTraitSelectChange`). The picker shows it as a switch that adds or
 * removes the `Ultrathink:\n` prefix; the word typed anywhere else in the prompt locks the effort.
 */
object Ultrathink {
    const val PREFIX = "Ultrathink:\n"
    private val word = Regex("""\bultrathink\b""", RegexOption.IGNORE_CASE)
    private val leading = Regex("""^Ultrathink:\s*""", RegexOption.IGNORE_CASE)
    private val leadingBlankLines = Regex("""^\s*\n""")
    private val slashCommand = Regex("""^/[^\s/]+(\s|$)""")

    /** `isClaudeUltrathinkPrompt`: the word anywhere, in any case. */
    fun inPrompt(prompt: String): Boolean = word.containsMatchIn(prompt)

    fun stripPrefix(prompt: String): String = prompt.replaceFirst(leading, "")

    /** The word outside the prefix (`ultrathinkInBodyText`): the switch can't remove it, so it and the effort lock. */
    fun inBody(prompt: String): Boolean = inPrompt(stripPrefix(prompt))

    /** The model's first select, its effort, lists a prompt-injected value: the picker shows the switch. */
    fun offered(options: List<OptionDescriptor>): Boolean =
        options.firstOrNull { it.type == "select" }?.promptInjectedValues?.isNotEmpty() == true

    /** `ultrathinkPromptControlled`: the prompt, not the selection, sets this model's effort. */
    fun active(options: List<OptionDescriptor>, prompt: String): Boolean = offered(options) && inPrompt(prompt)

    /** Claude only runs a slash command at the very start, so T3 never prefixes one. */
    fun canTurnOn(prompt: String): Boolean = !slashCommand.containsMatchIn(prompt.trimStart())

    /** The switch: on adds the prefix after any leading blank lines, off removes it. */
    fun toggle(prompt: String, on: Boolean): String = when {
        !on -> stripPrefix(prompt)
        inPrompt(prompt) || !canTurnOn(prompt) -> prompt
        else -> PREFIX + prompt.replaceFirst(leadingBlankLines, "")
    }
}
