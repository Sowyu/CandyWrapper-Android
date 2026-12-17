package org.anikodev.candywrapper.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.anikodev.candywrapper.core.json.WireJson
import org.anikodev.candywrapper.core.json.str
import org.anikodev.candywrapper.core.model.TurnRow
import org.anikodev.candywrapper.core.sync.ThreadExtras
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Redesign's header pill with the cost and the image gallery's toggle, the cost card, the gallery sheet and the full gallery. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class RedesignGalleryShotTest {
    @get:Rule val compose = createComposeRule()
    private val dir = Files.createTempDirectory("redesign").toFile()
    private val photo = redesignPhoto(dir)
    private val store = DitherArtStore(dir, dir, renderOnPeek = true)

    private fun json(s: String) = WireJson.parseToJsonElement(s) as JsonObject

    private fun viewed(id: String, path: String, minutesAgo: Int) =
        TurnRow(id, "dynamic_tool", 0, "completed", "run1", "view_image", atMs = Fixtures.NOW - minutesAgo * 60_000L, viewedImagePath = path)

    /** Answers at once, so the extras settle before the first frame: the thread on Opus, one Haiku subagent with two images. */
    private val request: suspend (String, JsonObject) -> JsonElement? = { method, params ->
        when {
            method == "orchestration.getTurnItem" -> json("""{"item":{"id":"x","type":"dynamic_tool","output":[]}}""")
            params.str("threadId") == "t1" -> json(
                """{"runs":[],"attempts":[],"nodes":[],"providerTurns":[
                   {"status":"completed","turnTokenUsage":{"inputTokens":2400000,"cachedInputTokens":1900000,"cacheCreationTokens":120000,"outputTokens":61000}}]}""",
            )
            else -> json(
                """{"runs":[],"attempts":[],"nodes":[],"providerTurns":[{"status":"completed","turnTokenUsage":{"inputTokens":800000,"cachedInputTokens":600000,"outputTokens":30000}}],
                   "visibleTurnItems":[
                     {"visibility":"local","item":{"id":"k1","type":"dynamic_tool","toolName":"view_image","viewedImagePath":"/tmp/tall-login.png","ordinal":1,"status":"completed","completedAt":"2026-10-23T09:58:00Z","updatedAt":"2026-10-23T09:58:00Z"}},
                     {"visibility":"local","item":{"id":"k2","type":"dynamic_tool","toolName":"view_image","viewedImagePath":"/tmp/sidebar.png","ordinal":2,"status":"completed","completedAt":"2026-10-23T09:50:00Z","updatedAt":"2026-10-23T09:50:00Z"}}]}""",
            )
        }
    }

    private fun extras(): HeaderExtras {
        val extras = ThreadExtras("t1", request, CoroutineScope(Dispatchers.Unconfined), now = { 0 })
        val rows = listOf(
            viewed("v1", "/tmp/chart-before.png", 30), viewed("v2", "/tmp/sidebar.png", 20), viewed("v3", "/tmp/settings.png", 12),
            viewed("v4", "/tmp/chart-after.png", 6), viewed("v5", "/tmp/sidebar.png", 3),
        )
        val kids = listOf(ThreadExtras.ChildThread("kid", "t1", "Check the login screen", 1, providerNative = true, order = 0, model = "claude-haiku-5-5"))
        extras.update(rows, running = false, updatedAt = 1, model = "claude-opus-5-5", children = kids)
        extras.setGalleryOpen(true)
        extras.setGalleryOpen(false)
        return HeaderExtras(extras, "t1") {}
    }

    private fun shot(name: String, dark: Boolean, tap: List<String> = emptyList()) {
        wallClock = { Fixtures.NOW }
        val header = extras()
        compose.setContent {
            CandyTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT, RedesignStyle(on = true, picture = photo)) {
                CompositionLocalProvider(
                    LocalProjectIcons provides Fixtures.icons, LocalArtStore provides store,
                    LocalImages provides ImageShotTest.FakeImages, LocalHeaderExtras provides header,
                ) {
                    AppShell(DrawerState(open = false), sidebar = {}) { ThreadShotTest.ThreadScreenFixture() }
                }
            }
        }
        for (label in tap) {
            compose.waitForIdle()
            compose.onNodeWithContentDescription(label, substring = true).performClick()
            compose.mainClock.advanceTimeBy(400)
        }
        compose.waitForIdle()
        captureScreenRoboImage(
            "src/test/snapshots/redesign/$name.${if (dark) "dark" else "light"}.png",
            RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f)),
        )
    }

    @Test fun pillLight() = shot("header-pill-phone", false)
    @Test fun pillDark() = shot("header-pill-phone", true)
    @Test fun costLight() = shot("cost-card-phone", false, listOf("Estimated cost"))
    @Test fun costDark() = shot("cost-card-phone", true, listOf("Estimated cost"))
    @Test fun sheetLight() = shot("gallery-sheet-phone", false, listOf("Agent images,"))
    @Test fun sheetDark() = shot("gallery-sheet-phone", true, listOf("Agent images,"))
    @Test fun wallLight() = shot("gallery-wall-phone", false, listOf("Agent images,", "Open gallery"))
    @Test fun wallDark() = shot("gallery-wall-phone", true, listOf("Agent images,", "Open gallery"))
}
