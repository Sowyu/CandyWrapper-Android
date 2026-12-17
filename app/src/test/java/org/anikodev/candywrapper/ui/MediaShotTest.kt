package org.anikodev.candywrapper.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import org.anikodev.candywrapper.core.media.ChatAttachment
import org.anikodev.candywrapper.core.media.ImageRef
import org.anikodev.candywrapper.core.media.Media
import org.anikodev.candywrapper.core.model.HtmlPage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The chat's players before a tap: a voice note row, a video's poster and a published page while it loads. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class MediaShotTest {
    /** A poster frame drawn at once; addresses never arrive, so the page holds its loading state and no web view starts. */
    object FakeMedia : ThreadImages by ImageShotTest.FakeImages {
        override fun cachedPoster(ref: ImageRef): ImageBitmap {
            val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawRect(0f, 0f, 320f, 180f, Paint().apply {
                shader = LinearGradient(0f, 0f, 320f, 180f, 0xFF2E3A59.toInt(), 0xFF8A5A9E.toInt(), Shader.TileMode.CLAMP)
            })
            return bitmap.asImageBitmap()
        }
        override suspend fun mediaUrl(ref: ImageRef): String? = awaitCancellation()
    }

    private val voice = Media.attachmentMedia(ChatAttachment("file", "voice-1", "Voice note.m4a", "audio/mp4", 48_000))!!
    private val video = Media.markdownEmbed("out/onboarding-demo.mp4", "", "t1")!!
    private val page = Media.htmlPage(HtmlPage("att-page", "Weekly sales"))

    @Composable
    private fun Players() = CompositionLocalProvider(LocalImages provides FakeMedia) {
        Column(Modifier.fillMaxSize().background(Candy.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AudioRow(voice)
            VideoPlayer(video)
            HtmlFrame(page, 220)
        }
    }

    private fun players(dark: Boolean) = shot("media-players-phone", dark) { Players() }
    @Test fun playersLight() = players(false)
    @Test fun playersDark() = players(true)

    private fun redesign(dark: Boolean) = captureRoboImage(
        "src/test/snapshots/redesign/media-players-phone.${if (dark) "dark" else "light"}.png",
        RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f)),
    ) {
        CandyTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT, RedesignStyle(on = true)) { Players() }
    }
    @Test fun redesignLight() = redesign(false)
    @Test fun redesignDark() = redesign(true)
}
