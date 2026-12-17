package org.anikodev.candywrapper.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import java.nio.file.Files
import org.anikodev.candywrapper.core.media.ChatAttachment
import org.anikodev.candywrapper.core.sync.QueuedMessage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The queued strip over the composer during a run: four queued, collapsed to two with "Show all",
 * and expanded with the second open in the composer, its check on the send button. Redesign first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class QueueShotTest {
    private val dir = Files.createTempDirectory("queue").toFile()
    private val photo = redesignPhoto(dir)
    private val store = DitherArtStore(dir, dir, renderOnPeek = true)

    private val queued = listOf(
        QueuedMessage("q1", 1, "Then make the tablet layout match the phone", images = listOf(ChatAttachment("image", "img1", "layout.png", "image/png"))),
        QueuedMessage("q2", 2, "and push when the tests pass"),
        QueuedMessage("q3", 3, "Open a pull request against main with a short summary of the change"),
        QueuedMessage("q4", 4, "/review"),
    )

    @Composable
    private fun screen(editing: Boolean) {
        AppShell(DrawerState(open = false), sidebar = {}) {
            ThreadShotTest.ThreadScreenFixture(ThreadFixtures.state.copy(running = true, queued = queued)) {
                QueuedList(
                    queued, canSteer = true, onSteer = {}, onCancel = {}, onEdit = {}, onReorder = { _, _ -> },
                    editingRunId = if (editing) "q2" else null, initialShowAll = editing,
                )
                Composer(
                    text = if (editing) "and push when the tests pass on CI" else "", onText = {},
                    settings = ComposerSettings(ThreadFixtures.model, "full-access", "default"), server = ThreadFixtures.server,
                    running = true, canStop = true, files = emptyList(), busy = null, error = null, connected = true,
                    onModel = {}, onRuntimeMode = {}, onTogglePlan = null, onAttach = {}, onRemoveFile = {}, onSend = {}, onQueue = {}, onSteer = {},
                    onStop = {}, onDismissError = {}, trayAbove = true, editingQueued = editing,
                    footer = { DeviceRow("anika-mbp", true) },
                )
            }
        }
    }

    private fun redesign(name: String, dark: Boolean, content: @Composable () -> Unit) {
        wallClock = { Fixtures.NOW }
        captureRoboImage(
            "src/test/snapshots/redesign/$name.${if (dark) "dark" else "light"}.png",
            RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f)),
        ) {
            CandyTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT, RedesignStyle(on = true, picture = photo)) {
                CompositionLocalProvider(LocalProjectIcons provides Fixtures.icons, LocalArtStore provides store, content = content)
            }
        }
    }

    @Test fun redesignQueuedDark() = redesign("queue-phone", true) { screen(editing = false) }
    @Test fun redesignQueuedLight() = redesign("queue-phone", false) { screen(editing = false) }
    @Test fun redesignEditingDark() = redesign("queue-editing-phone", true) { screen(editing = true) }
    @Test fun queuedDark() = shot("queue-phone", true) { screen(editing = false) }
    @Test fun queuedLight() = shot("queue-phone", false) { screen(editing = false) }
    @Test fun editingLight() = shot("queue-editing-phone", false) { screen(editing = true) }
}
