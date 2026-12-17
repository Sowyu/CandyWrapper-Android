package org.anikodev.candywrapper

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.anikodev.candywrapper.core.timing.Timeline
import org.anikodev.candywrapper.data.ThreadNotifier
import org.anikodev.candywrapper.ui.App
import org.anikodev.candywrapper.ui.CandyTheme
import org.anikodev.candywrapper.ui.LocalArtStore
import org.anikodev.candywrapper.ui.LocalProjectIcons
import org.anikodev.candywrapper.ui.ThemeChoice
import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect

class MainActivity : ComponentActivity() {
    private val graph get() = (application as CandyApp).graph

    /** Text shared to the app (a pairing link from another app), handed to the pairing screen. */
    private var sharedText by mutableStateOf<String?>(null)

    /** The update check waits for the first frame, then runs on every return to the app. */
    private var drawn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        Timeline.mark("activity.onCreate")
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        sharedText = intent.sharedText()
        intent.openThread()
        // The cache usually loaded while the activity was being created. Waiting here means the
        // first frame shows the cached list; past the limit the UI starts empty and fills in.
        val readyInTime = graph.awaitReady(READY_WAIT_MS)
        Timeline.mark("activity.cache.wait", if (readyInTime) "ready" else "timed out")
        setContent {
            val ready by graph.readyFlow.collectAsStateWithLifecycle()
            val theme by graph.theme.collectAsStateWithLifecycle()
            val style by graph.redesignStyle.collectAsStateWithLifecycle()
            val dark = when (theme) { ThemeChoice.SYSTEM -> isSystemInDarkTheme(); ThemeChoice.LIGHT -> false; ThemeChoice.DARK -> true }
            // Status and navigation bar icons follow the app's theme, which can differ from the system's.
            LaunchedEffect(dark) {
                val bar = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(bar, bar)
            }
            CandyTheme(theme, style) {
                if (ready) CompositionLocalProvider(LocalProjectIcons provides graph.projectIcons, LocalArtStore provides graph.ditherArt) {
                    App(graph, sharedText) { sharedText = null }
                }
            }
        }
        reportFirstFrame(window.decorView)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.sharedText()?.let { sharedText = it }
        intent.openThread()
    }

    override fun onStart() {
        super.onStart()
        graph.started.start()
        if (drawn) graph.updater.onForeground()
    }

    override fun onStop() {
        super.onStop()
        graph.started.stop()
    }

    /** A tapped thread notification (data.ThreadNotifier) opens its thread. */
    private fun Intent.openThread() {
        if (action != ThreadNotifier.ACTION_OPEN_THREAD) return
        val env = getStringExtra(ThreadNotifier.EXTRA_ENV) ?: return
        val thread = getStringExtra(ThreadNotifier.EXTRA_THREAD) ?: return
        Timeline.mark("notify.open", thread.take(8))
        graph.openRequest.value = env to thread
    }

    /** A pairing link shared to the app as text, or opened from a tapped link. */
    private fun Intent.sharedText(): String? = when (action) {
        Intent.ACTION_SEND -> getStringExtra(Intent.EXTRA_TEXT)
        Intent.ACTION_VIEW -> dataString
        else -> null
    }

    private fun reportFirstFrame(view: View) {
        view.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            var done = false
            override fun onDraw() {
                if (done) return
                done = true
                // Removing a draw listener inside onDraw is not allowed; post it.
                view.post {
                    view.viewTreeObserver.removeOnDrawListener(this)
                    Timeline.mark("first.frame")
                    reportFullyDrawn()
                    drawn = true
                    graph.updater.onForeground()
                }
            }
        })
    }

    private companion object {
        const val READY_WAIT_MS = 400L
    }
}
