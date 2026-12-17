package org.anikodev.candywrapper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The voice note bar: discard chevron, Stop, the clock with level bars, and Send. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class VoiceShotTest {
    private fun bar(dark: Boolean) = shot("voice-bar", dark) {
        val context = LocalContext.current
        val recorder = remember {
            VoiceRecorder(context).apply {
                listOf(.2f, .5f, .8f, .4f, .9f, .6f, .3f, .7f, 1f, .5f, .35f, .8f, .6f, .45f).forEachIndexed { i, v -> levels[i] = v }
            }
        }
        Box(Modifier.background(Candy.colors.background).padding(12.dp)) { VoiceBar(recorder, canSend = true, onDiscard = {}, onStop = {}, onSend = {}) }
    }

    @Test fun dark() = bar(dark = true)
    @Test fun light() = bar(dark = false)
}
