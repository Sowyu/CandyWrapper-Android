package org.anikodev.candywrapper.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.anikodev.candywrapper.core.composer.ContextReferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Picks put T3's inline chips at the caret; the field shows them as names, and removing a file takes its chip. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class ComposerChipTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var text by mutableStateOf("Match this layout")
    private val files = mutableStateListOf<PickedFile>()
    private val caret = ComposerCaret()
    private val png = PickedFile(Uri.parse("file:///pastes/chart.png"), "chart.png", "image/png", 1, "d1")
    private val pdf = PickedFile(Uri.parse("file:///pastes/notes.pdf"), "notes.pdf", "application/pdf", 1, "d2")

    private fun show() = compose.setContent {
        CandyTheme(ThemeChoice.LIGHT) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Composer(
                    text = text, onText = { dropUnchipped(text, it, files); text = it }, caret = caret,
                    settings = ComposerSettings(ThreadFixtures.model, "full-access", "default"), server = ThreadFixtures.server,
                    running = false, canStop = false, files = files, busy = null, error = null, connected = true,
                    onModel = {}, onRuntimeMode = {}, onTogglePlan = null,
                    onAttach = {}, onRemoveFile = { files.remove(it); caret.removeChips(it) }, onSend = {}, onQueue = null, onSteer = null, onStop = {}, onDismissError = {},
                )
            }
        }
    }

    @Test
    fun picksLandAtTheCaretAsChips() {
        show()
        compose.runOnIdle { files += listOf(png, pdf); caret.insertChips(listOf(png, pdf)) }
        compose.waitForIdle()
        assertEquals("Match this layout ![chart.png](t3-context://v1/image/image_d1) [notes.pdf](t3-context://v1/file/file_d2) ", text)
        captureScreenRoboImage("src/test/snapshots/composer-chips-phone.light.png",
            RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f)))

        // Removing the image's pill takes its chip; the file stays.
        compose.runOnIdle { files.remove(png); caret.removeChips(png) }
        compose.waitForIdle()
        assertEquals(listOf("file_d2"), ContextReferences.ids(text))
        assertEquals(listOf(pdf), files.toList())
    }

    @Test
    fun anImageOnAnEmptyPromptStillGetsItsChip() {
        text = ""
        show()
        compose.runOnIdle { files += png; caret.insertChips(listOf(png)) }
        compose.waitForIdle()
        assertTrue(text.startsWith("![") && "t3-context://v1/image/" in text)
    }
}
