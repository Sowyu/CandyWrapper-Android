package org.anikodev.candywrapper.core.sidebar

import org.anikodev.candywrapper.core.model.StatusPill
import org.anikodev.candywrapper.core.model.ThreadSummary

/**
 * What the phone tells the user about while the app is in the background: a thread finished,
 * failed, or waits on an approval or an answer. Read from the sidebar pill's changes between two
 * shell states, so a thread seen for the first time (a snapshot, a new thread) says nothing.
 */
object ThreadAlerts {
    enum class Kind { FINISHED, FAILED, APPROVAL, INPUT }

    data class Alert(val thread: ThreadSummary, val kind: Kind) {
        val title: String get() = when (kind) {
            Kind.FINISHED -> "Finished"
            Kind.FAILED -> if (thread.pill == StatusPill.LIMITED) "Usage limit reached" else "Failed"
            Kind.APPROVAL -> "Needs your approval"
            Kind.INPUT -> "Has a question for you"
        }
    }

    fun between(before: Map<String, StatusPill>, after: Collection<ThreadSummary>): List<Alert> = after.mapNotNull { t ->
        val was = before[t.key] ?: return@mapNotNull null
        if (was == t.pill) return@mapNotNull null
        val kind = when (t.pill) {
            StatusPill.READY -> if (was == StatusPill.WORKING || was == StatusPill.WAITING) Kind.FINISHED else null
            StatusPill.FAILED, StatusPill.LIMITED -> if (was != StatusPill.FAILED && was != StatusPill.LIMITED) Kind.FAILED else null
            StatusPill.APPROVAL -> Kind.APPROVAL
            StatusPill.INPUT -> Kind.INPUT
            else -> null
        } ?: return@mapNotNull null
        Alert(t, kind)
    }
}
