package org.anikodev.candywrapper.core.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.anikodev.candywrapper.core.json.arr
import org.anikodev.candywrapper.core.json.bool
import org.anikodev.candywrapper.core.json.str

/** A local branch from `vcs.listRefs` (contracts `git.ts` `VcsRef`). [worktreePath] is where it is checked out, if anywhere. */
data class VcsRef(val name: String, val current: Boolean, val isDefault: Boolean, val worktreePath: String?) {
    companion object {
        /** `VcsListRefsResult.refs`, local ones only, the current then the default branch first. */
        fun parse(result: JsonElement?): List<VcsRef> = ((result as? JsonObject)?.arr("refs")).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            if (o.bool("isRemote") == true) return@mapNotNull null
            VcsRef(o.str("name") ?: return@mapNotNull null, o.bool("current") == true, o.bool("isDefault") == true, o.str("worktreePath"))
        }.sortedWith(compareByDescending<VcsRef> { it.current }.thenByDescending { it.isDefault })
    }
}

/**
 * Where a new thread runs (`OrchestrationV2ThreadLaunchWorkspaceStrategy`, protocol.md 7.3
 * `defer_start`). [Local] is the project's checkout as it is, sent the old way with `thread.create`.
 */
sealed interface WorkspaceChoice {
    val label: String

    data object Local : WorkspaceChoice {
        override val label = "Local"
    }

    /** The project's checkout on [ref]: `root` with the branch, or `existing_worktree` where it is already checked out elsewhere. */
    data class Branch(val ref: VcsRef, val projectRoot: String) : WorkspaceChoice {
        override val label get() = "Local · ${ref.name}"
    }

    /** A new worktree from [baseRef]; the server names its branch. */
    data class Worktree(val baseRef: String) : WorkspaceChoice {
        override val label get() = "New worktree · $baseRef"
    }

    fun strategy(): JsonObject? = when (this) {
        Local -> null
        is Branch -> buildJsonObject {
            val elsewhere = ref.worktreePath?.takeIf { it.trimEnd('/') != projectRoot.trimEnd('/') }
            if (elsewhere != null) {
                put("type", "existing_worktree")
                put("worktreePath", elsewhere)
            } else put("type", "root")
            put("branch", ref.name)
        }
        is Worktree -> buildJsonObject {
            put("type", "worktree")
            put("baseRef", baseRef)
        }
    }
}
