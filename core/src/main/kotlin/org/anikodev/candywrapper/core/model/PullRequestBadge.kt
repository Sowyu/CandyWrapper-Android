package org.anikodev.candywrapper.core.model

import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.bool
import org.anikodev.candywrapper.core.json.long
import org.anikodev.candywrapper.core.json.obj
import org.anikodev.candywrapper.core.json.str

/**
 * The thread's pull request for its badge (protocol.md 7.1 thread shell `pullRequests`,
 * `linkedPullRequest`, `branchPullRequest`; CandyWrapper `SidebarPullRequestBadge`). [state] is
 * `open`, `draft`, `closed` or `merged`, null while the host has not reported it. [count] is how many
 * pull requests the thread links.
 */
data class PullRequestBadge(val number: Int, val url: String, val state: String?, val count: Int = 1) {
    val label: String get() = "PR #$number" + (state?.let { " · " + it.replaceFirstChar(Char::uppercase) } ?: "")

    companion object {
        fun from(o: JsonObject): PullRequestBadge? {
            val shown = o.arr("pullRequests").orEmpty().mapNotNull { it as? JsonObject }
                .filter { it.str("source") != "stack-dismissed" && it.long("number") != null && it.str("url") != null }
            if (shown.isNotEmpty()) {
                fun isOpen(l: JsonObject) = l.obj("snapshot")?.str("state").let { it == null || it == "open" }
                fun linked(l: JsonObject) = ThreadSummary.time(l.str("linkedAt"))
                fun active(l: JsonObject) = ThreadSummary.time(l.obj("snapshot")?.str("updatedAt") ?: l.str("linkedAt"))
                // ponytail: no stack chains (ThreadPullRequests.current); the newest open link stands for a stack. Add chains if stacked threads show the wrong layer.
                val open = shown.filter(::isOpen)
                val current = open.maxByOrNull(::linked) ?: shown.maxBy(::active)
                val snap = current.obj("snapshot")
                val state = snap?.str("state")?.let { if (it == "open" && snap.bool("isDraft") == true) "draft" else it }
                return PullRequestBadge(current.long("number")!!.toInt(), current.str("url")!!, state, shown.size)
            }
            // `useLinkedThreadPullRequest`'s fallback: the linked pull request, then the branch's.
            val legacy = o.obj("linkedPullRequest") ?: o.obj("branchPullRequest") ?: return null
            val number = legacy.long("number") ?: return null
            return PullRequestBadge(number.toInt(), legacy.str("url") ?: return null, null)
        }
    }
}
