package org.anikodev.candywrapper.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.anikodev.candywrapper.AppGraph
import org.anikodev.candywrapper.core.sync.EnvironmentSession

@Composable
fun PairScreen(graph: AppGraph, nav: Navigator, prefill: String?) {
    var link by remember { mutableStateOf(prefill.orEmpty()) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    PairPanel(
        link, code, busy, error,
        onLink = { link = it; error = null },
        onCode = { code = it.uppercase(); error = null },
        onPaste = { clipboard.getText()?.text?.let { link = it.trim() } },
        onBack = { nav.pop() },
        onPair = {
            busy = true
            error = null
            scope.launch {
                try {
                    val session = graph.environments.pair(link, code.ifBlank { null })
                    graph.rememberEnvironment(session.id)
                    nav.reset(Screen.Main(session.id, null))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = EnvironmentSession.describe(e)
                } finally {
                    busy = false
                }
            }
        },
    )
}

/** The pairing page from plain state. */
@Composable
fun PairPanel(
    link: String,
    code: String,
    busy: Boolean,
    error: String?,
    onLink: (String) -> Unit = {},
    onCode: (String) -> Unit = {},
    onPaste: () -> Unit = {},
    onBack: () -> Unit = {},
    onPair: () -> Unit = {},
) {
    val c = Candy.colors
    Column(Modifier.fillMaxSize().windowInsetsPadding(BottomInsets)) {
        TopBar("Pair a computer", onBack = onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (c.redesign) {
                RedesignPair(link, code, busy, error, onLink, onCode, onPaste, onPair)
                return@Column
            }
            Txt("On the computer running T3 Code, run `npx t3 pair` and paste the link it prints. The phone must reach that address, on the same network or over Tailscale.",
                CandyType.sm, c.mutedForeground)
            TextInput(link, onLink, "http://192.168.1.20:3773/pair#…", label = "Pairing link or address",
                singleLine = false, minLines = 2, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri), style = CandyType.mono)
            TextInput(code, onCode, "Only if the link has none", label = "Pairing code")
            Row(horizontalArrangement = ButtonRow) {
                CButton(if (busy) "Pairing" else "Pair", kind = ButtonKind.PRIMARY, enabled = !busy && link.isNotBlank(), onClick = onPair)
                CButton("Paste", icon = Icons.Copy, onClick = onPaste)
            }
            error?.let { Notice(it, c.errorForeground, c.errorSurface) }
        }
    }
}

/**
 * Redesign's pairing, the Mac's AddEnvironmentDialog on the page: its title and line, the Remote link
 * mode card (selected; SSH needs the computer's own ssh, so the phone has no second card), the Host
 * and Pairing code fields with their 12 medium labels, the hint, then the outline "Add environment"
 * with its plus. The error is red text under the fields, as the Mac's is.
 */
@Composable
private fun RedesignPair(
    link: String, code: String, busy: Boolean, error: String?,
    onLink: (String) -> Unit, onCode: (String) -> Unit, onPaste: () -> Unit, onPair: () -> Unit,
) {
    val c = Candy.colors
    Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt("Add environment", CandyType.baseMedium.copy(fontSize = 22.sp, lineHeight = 28.sp), c.foreground, modifier = Modifier.semantics { heading() })
            Txt("Pair another environment to this client.", CandyType.sm, c.mutedForeground)
        }
        val shape = RoundedCornerShape(Radius.lg)
        Row(
            Modifier.fillMaxWidth().clip(shape).background(c.settingsCard()).border(1.dp, c.primary, shape).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Link, c.foreground, 16.dp, Modifier.padding(top = 2.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Txt("Remote link", CandyType.smMedium, c.foreground)
                Txt("Enter a backend host and pairing code.", CandyType.sm, c.mutedForeground)
            }
            Icon(Icons.Check, c.primary, 16.dp, Modifier.padding(top = 2.dp))
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(link, onLink, "backend.example.com or the pairing link", Modifier.weight(1f), label = "Host",
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri), style = CandyType.mono)
            IconButton(Icons.Copy, "Paste", tint = c.foreground, box = 36.dp, onClick = onPaste)
        }
        TextInput(code, onCode, "PAIRCODE", label = "Pairing code", style = CandyType.mono)
        Txt("Run `npx t3 pair` on the computer running T3 Code and paste the link it prints; the code is only needed when the link has none. The phone must reach that address, on the same network or over Tailscale.",
            CandyType.xs, c.mutedForeground)
        error?.let { Txt(it, CandyType.sm, c.errorForeground) }
        CButton(if (busy) "Adding…" else "Add environment", Modifier.align(Alignment.End), icon = Icons.Plus,
            enabled = !busy && link.isNotBlank(), onClick = onPair)
    }
}
