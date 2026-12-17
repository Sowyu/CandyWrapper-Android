package org.anikodev.candywrapper.ui

import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

/**
 * A voice note recorded as AAC in an MP4 container and sent as a plain file attachment
 * (protocol.md 5.3, `{type:"file"}`). Nothing is transcribed; the agent gets the audio.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    var recording by mutableStateOf(false)
        private set
    var elapsedMs by mutableLongStateOf(0L)
        private set
    /** The last [BARS] input levels, 0 to 1, oldest first. */
    val levels = mutableStateListOf<Float>().apply { repeat(BARS) { add(0f) } }

    fun start(): Boolean {
        cancel()
        val dir = File(context.cacheDir, "voice").apply { mkdirs() }
        // ponytail: notes live until the next start clears day-old ones; index them if they pile up
        dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000L }?.forEach { it.delete() }
        val out = File(dir, "Voice note ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44_100)
            r.setAudioEncodingBitRate(96_000)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
        }.fold(
            onSuccess = {
                recorder = r; file = out; startedAt = System.currentTimeMillis()
                elapsedMs = 0; for (i in levels.indices) levels[i] = 0f
                recording = true
                true
            },
            onFailure = { r.release(); out.delete(); false },
        )
    }

    /** Called about every 80 ms while recording, to move the clock and the bars. */
    fun tick() {
        val r = recorder ?: return
        elapsedMs = System.currentTimeMillis() - startedAt
        // maxAmplitude is 0..32767 since the last call; the square root lifts quiet speech into view.
        val level = sqrt((runCatching { r.maxAmplitude }.getOrDefault(0) / 32767f).coerceIn(0f, 1f))
        levels.removeAt(0)
        levels.add(level)
    }

    /** Stops and returns the note, or null when it was too short to hold any audio. */
    fun finish(): PickedFile? {
        val r = recorder ?: return null
        val out = file
        recorder = null; file = null; recording = false
        // stop() throws when no audio frame was written yet, as with a tap straight after start.
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        if (!ok || out == null || out.length() == 0L) { out?.delete(); return null }
        return PickedFile(Uri.fromFile(out), out.name, "audio/mp4", out.length())
    }

    fun cancel() {
        val r = recorder ?: return
        runCatching { r.stop() }
        r.release()
        file?.delete()
        recorder = null; file = null; recording = false
    }

    companion object { const val BARS = 14 }
}

fun formatClock(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * The recorder's controls under the composer card, after Grok's voice mode: a round chevron that
 * throws the note away, then three 56dp pills: Stop (keeps the note in the composer), the clock
 * with the live level bars, and a white Send that sends the note with whatever is typed.
 */
@Composable
fun VoiceBar(recorder: VoiceRecorder, canSend: Boolean, onDiscard: () -> Unit, onStop: () -> Unit, onSend: () -> Unit) {
    val c = Candy.colors
    LaunchedEffect(recorder.recording) {
        while (recorder.recording) { recorder.tick(); delay(80) }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val chevron = remember { MutableInteractionSource() }
        Box(
            Modifier.size(44.dp).pressScale(chevron).clip(CircleShape).background(c.secondary).border(1.dp, c.border, CircleShape)
                .clickable(chevron, null, role = Role.Button, onClickLabel = "Discard recording", onClick = onDiscard)
                .semantics { contentDescription = "Discard recording" },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.ChevronDown, c.foreground, 20.dp) }
        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoicePill(Modifier.weight(1f), "Stop recording", filled = false, onClick = onStop) {
                Box(Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(c.foreground))
            }
            Row(
                Modifier.weight(1.25f).height(56.dp).clip(CircleShape).background(c.secondary).border(1.dp, c.border, CircleShape)
                    .padding(horizontal = 16.dp)
                    .semantics { contentDescription = "Recording, ${formatClock(recorder.elapsedMs)}" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                Txt(formatClock(recorder.elapsedMs), TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), c.foreground, maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (level in recorder.levels) {
                        Box(Modifier.width(3.dp).height((8 + 22 * level).dp).clip(CircleShape).background(c.foreground.copy(alpha = 0.55f)))
                    }
                }
            }
            VoicePill(Modifier.weight(1f), "Send voice note", filled = true, enabled = canSend, onClick = onSend) {
                Icon(Icons.ArrowUp, c.background, 22.dp)
            }
        }
    }
}

@Composable
private fun RowScope.VoicePill(modifier: Modifier, label: String, filled: Boolean, enabled: Boolean = true, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = Candy.colors
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.height(56.dp).pressScale(source).clip(CircleShape)
            .background(if (filled) c.foreground.copy(alpha = if (enabled) 1f else 0.4f) else c.secondary)
            .let { if (filled) it else it.border(1.dp, c.border, CircleShape) }
            .clickable(source, null, enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}
