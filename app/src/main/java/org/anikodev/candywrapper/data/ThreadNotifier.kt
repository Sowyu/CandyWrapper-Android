package org.anikodev.candywrapper.data

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.anikodev.candywrapper.MainActivity
import org.anikodev.candywrapper.R
import org.anikodev.candywrapper.core.model.StatusPill
import org.anikodev.candywrapper.core.sidebar.ThreadAlerts
import org.anikodev.candywrapper.core.sync.EnvironmentSession
import org.anikodev.candywrapper.core.timing.Timeline

/**
 * Local notifications while the app is in the background and a computer is still connected: a
 * thread finished, failed, or waits on the user. Nothing is pushed through a relay, so a closed
 * socket stays quiet. A tap opens the thread.
 */
class ThreadNotifier(private val app: Application, private val scope: CoroutineScope) {
    @Volatile var foreground = true

    private val manager = app.getSystemService(NotificationManager::class.java)

    fun start(sessions: StateFlow<List<EnvironmentSession>>) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Threads", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "A thread finished, failed, or needs your approval or an answer"
        })
        scope.launch {
            sessions.collectLatest { list ->
                for (s in list) launch { watch(s) }
            }
        }
    }

    private suspend fun watch(session: EnvironmentSession) {
        var before: Map<String, StatusPill>? = null
        session.threads.collect { model ->
            val threads = model.groups.flatMap { it.threads }
            val last = before
            before = threads.associate { it.key to it.pill }
            if (last == null || foreground || !allowed()) return@collect
            for (alert in ThreadAlerts.between(last, threads)) post(session, alert)
        }
    }

    private fun allowed() = Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun post(session: EnvironmentSession, alert: ThreadAlerts.Alert) {
        val t = alert.thread
        val open = Intent(app, MainActivity::class.java)
            .setAction(ACTION_OPEN_THREAD)
            .putExtra(EXTRA_ENV, t.envId)
            .putExtra(EXTRA_THREAD, t.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val id = t.key.hashCode()
        val notification = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle(t.title)
            .setContentText(alert.title + " · " + session.env.value.label)
            .setContentIntent(PendingIntent.getActivity(app, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setCategory(if (alert.kind == ThreadAlerts.Kind.FINISHED) Notification.CATEGORY_STATUS else Notification.CATEGORY_REMINDER)
            .build()
        runCatching { manager.notify(id, notification) }
        Timeline.mark("notify.${alert.kind.name.lowercase()}", t.id.take(8))
    }

    /** Clears a thread's notification once the user opens it. */
    fun cancel(envId: String, threadId: String) = manager.cancel("$envId:$threadId".hashCode())

    companion object {
        const val CHANNEL = "threads"
        const val ACTION_OPEN_THREAD = "org.anikodev.candywrapper.OPEN_THREAD"
        const val EXTRA_ENV = "envId"
        const val EXTRA_THREAD = "threadId"
    }
}
