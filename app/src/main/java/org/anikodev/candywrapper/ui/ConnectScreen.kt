package org.anikodev.candywrapper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.anikodev.candywrapper.AppGraph
import org.anikodev.candywrapper.core.connect.ClerkCodeChallenge
import org.anikodev.candywrapper.core.connect.ClerkSignInStep
import org.anikodev.candywrapper.core.model.EnvironmentKind
import org.anikodev.candywrapper.core.sync.ConnectionState

/** The sign-in form's fields and step. [sentTo] is set once a code went out. */
@Immutable
data class SignInForm(
    val email: String = "",
    val password: String = "",
    val usePassword: Boolean = false,
    val code: String = "",
    val sentTo: String? = null,
    val busy: String? = null,
    val error: String? = null,
)

/** A computer linked to the T3 Connect account, with its connection state. */
@Immutable
data class LinkedComputer(val id: String, val label: String, val state: ConnectionState)

/** What the Connect page's controls do. The page itself holds no state. */
class ConnectActions(
    val onBack: () -> Unit = {},
    val onForm: (SignInForm) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onResend: () -> Unit = {},
    val onEditEmail: () -> Unit = {},
    val onOpen: (LinkedComputer) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onSignOut: () -> Unit = {},
)

/**
 * T3 Connect: native Clerk sign-in (email code, or password), then the account's linked computers.
 * No webview and no URL scheme, as in CandyWrapper for macOS.
 */
@Composable
fun ConnectScreen(graph: AppGraph, nav: Navigator) {
    val account by graph.account.collectAsStateWithLifecycle()
    val sessions by graph.environments.sessions.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf(SignInForm()) }
    var challenge by remember { mutableStateOf<ClerkCodeChallenge?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) { onDispose { graph.clerk.cancelSignIn() } }

    fun run(label: String, block: suspend () -> Unit) {
        form = form.copy(busy = label, error = null)
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                form = form.copy(error = e.message ?: "Sign-in failed. Try again.")
            } finally {
                form = form.copy(busy = null)
            }
        }
    }

    suspend fun finish() {
        graph.accountChanged()
        graph.refreshConnect()?.let { form = form.copy(error = it) }
    }

    fun challenged(next: ClerkCodeChallenge) {
        challenge = next
        form = form.copy(sentTo = next.sentTo ?: form.email, code = "")
    }

    val linked = sessions.filter { it.env.value.kind == EnvironmentKind.CONNECT }
        .map { LinkedComputer(it.id, it.env.value.label, it.state.value) }
    ConnectPanel(
        account = if (account == null) null else account?.identifier ?: "your account",
        form = form,
        linked = linked,
        busy = busy,
        message = message,
        actions = ConnectActions(
            onBack = { nav.pop() },
            onForm = { form = it },
            onSubmit = {
                val pending = challenge
                when {
                    pending != null -> run("Checking") { graph.clerk.verifyCode(form.code, pending); finish() }
                    form.usePassword -> run("Signing in") {
                        when (val step = graph.clerk.signIn(form.email, form.password)) {
                            is ClerkSignInStep.Complete -> finish()
                            is ClerkSignInStep.NeedsCode -> challenged(step.challenge)
                        }
                    }
                    else -> run("Sending code") { challenged(graph.clerk.startEmailCode(form.email)) }
                }
            },
            onResend = { challenge?.let { pending -> run("Sending") { graph.clerk.resendCode(pending) } } },
            onEditEmail = { challenge = null; form = form.copy(sentTo = null, code = "", error = null) },
            onOpen = { nav.reset(Screen.Main(it.id, null)) },
            onRefresh = {
                busy = true
                scope.launch {
                    message = graph.refreshConnect() ?: "Up to date."
                    busy = false
                }
            },
            onSignOut = {
                busy = true
                scope.launch {
                    graph.clerk.signOut()
                    graph.environments.signedOut()
                    graph.accountChanged()
                    form = SignInForm()
                    busy = false
                }
            },
        ),
    )
}

/** The Connect page from plain state: the sign-in form while [account] is null, else the linked computers. */
@Composable
fun ConnectPanel(account: String?, form: SignInForm, linked: List<LinkedComputer>, busy: Boolean, message: String?, actions: ConnectActions) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(BottomInsets)) {
        TopBar("T3 Connect", onBack = actions.onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                account != null && Candy.redesign -> RedesignAccount(account, linked, busy, message, actions)
                account != null -> Account(account, linked, busy, message, actions)
                Candy.redesign -> RedesignSignIn(form, actions)
                else -> SignIn(form, actions)
            }
        }
    }
}

@Composable
private fun SignIn(form: SignInForm, actions: ConnectActions) {
    val c = Candy.colors
    val busy = form.busy
    Txt("Sign in with your T3 Connect account to reach the computers linked to it.", CandyType.sm, c.mutedForeground)
    if (form.sentTo == null) {
        TextInput(form.email, { actions.onForm(form.copy(email = it)) }, "you@example.com", label = "Email", keyboard = KeyboardOptions(keyboardType = KeyboardType.Email))
        if (form.usePassword) {
            TextInput(form.password, { actions.onForm(form.copy(password = it)) }, "Password", label = "Password",
                visual = PasswordVisualTransformation(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Password))
        }
        Row(horizontalArrangement = ButtonRow) {
            CButton(busy ?: if (form.usePassword) "Sign in" else "Email me a code", kind = ButtonKind.PRIMARY,
                enabled = busy == null && form.email.isNotBlank() && (!form.usePassword || form.password.isNotEmpty()), onClick = actions.onSubmit)
            CButton(if (form.usePassword) "Use an email code" else "Use a password", kind = ButtonKind.GHOST) { actions.onForm(form.copy(usePassword = !form.usePassword)) }
        }
    } else {
        Txt("We sent a code to ${form.sentTo}.", CandyType.sm, c.foreground)
        TextInput(form.code, { actions.onForm(form.copy(code = it.filter(Char::isDigit))) }, "123456", label = "Code",
            keyboard = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), style = CandyType.mono)
        Row(horizontalArrangement = ButtonRow) {
            CButton(busy ?: "Continue", kind = ButtonKind.PRIMARY, enabled = busy == null && form.code.length >= 6, onClick = actions.onSubmit)
            CButton("Send again", enabled = busy == null, onClick = actions.onResend)
            CButton("Back", kind = ButtonKind.GHOST, onClick = actions.onEditEmail)
        }
    }
    form.error?.let { Notice(it, c.errorForeground, c.errorSurface) }
}

/**
 * Redesign's sign-in, the Mac's T3ConnectSignInDialog on the page: Clerk's card copy and order (a title
 * and a muted line, the sent-to address with Edit, the labelled field, the message, "Didn't receive a
 * code? Resend", a full-width Continue, then "Use another method").
 */
@Composable
private fun RedesignSignIn(form: SignInForm, actions: ConnectActions) {
    val c = Candy.colors
    val code = form.sentTo != null
    val (title, line) = when {
        code -> "Check your email" to "to continue to T3 Code"
        form.usePassword -> "Enter your password" to "Enter the password associated with your account"
        else -> "Sign in to T3 Code" to "Welcome back! Please sign in to continue"
    }
    Column(Modifier.widthIn(max = 400.dp).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt(title, CandyType.baseMedium.copy(fontSize = 22.sp, lineHeight = 28.sp), c.foreground, modifier = Modifier.semantics { heading() })
            Txt(line, CandyType.sm, c.mutedForeground)
        }
        if (code || form.usePassword) Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(form.sentTo ?: form.email, CandyType.sm, c.foreground, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            IconButton(Icons.Pencil, "Edit email address", size = 14.dp, box = 24.dp, onClick = actions.onEditEmail)
        }
        when {
            code -> TextInput(form.code, { actions.onForm(form.copy(code = it.filter(Char::isDigit))) }, "Enter the 6-digit code", label = "Verification code",
                keyboard = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), style = CandyType.mono)
            form.usePassword -> TextInput(form.password, { actions.onForm(form.copy(password = it)) }, "Enter your password", label = "Password",
                visual = PasswordVisualTransformation(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Password))
            else -> TextInput(form.email, { actions.onForm(form.copy(email = it)) }, "Enter your email address", label = "Email address",
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Email))
        }
        form.error?.let { Txt(it, CandyType.sm, c.errorForeground) }
        if (code) Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("Didn't receive a code?", CandyType.sm, c.mutedForeground)
            CButton(if (form.busy == "Sending") "Sending…" else "Resend", kind = ButtonKind.GHOST, size = ButtonSize.XS, enabled = form.busy == null, onClick = actions.onResend)
        }
        val ready = when {
            code -> form.code.length >= 6
            form.usePassword -> form.email.isNotBlank() && form.password.isNotEmpty()
            else -> form.email.isNotBlank()
        }
        CButton(if (form.busy != null && form.busy != "Sending") "Continuing…" else "Continue", Modifier.fillMaxWidth(), kind = ButtonKind.PRIMARY,
            enabled = form.busy == null && ready, wide = true, onClick = actions.onSubmit)
        if (!code) CButton("Use another method", Modifier.align(Alignment.CenterHorizontally), kind = ButtonKind.GHOST, size = ButtonSize.XS) {
            actions.onForm(form.copy(usePassword = !form.usePassword, error = null))
        }
        Txt("Signing in reaches the computers linked to your T3 Connect account.", CandyType.xs, c.mutedForeground, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Account(account: String, linked: List<LinkedComputer>, busy: Boolean, message: String?, actions: ConnectActions) {
    val c = Candy.colors
    Txt("Signed in as $account", CandyType.smMedium, c.foreground)
    Txt(if (linked.isEmpty()) "No linked computers yet. Turn on T3 Connect in T3 Code's settings on your computer." else "${linked.size} linked computers",
        CandyType.sm, c.mutedForeground)
    if (linked.isNotEmpty()) Card {
        for ((i, s) in linked.withIndex()) {
            if (i > 0) Divider()
            ListRow(s.label, icon = Icons.Laptop) { actions.onOpen(s) }
        }
    }
    Row(horizontalArrangement = ButtonRow) {
        CButton(if (busy) "Refreshing" else "Refresh computers", kind = ButtonKind.PRIMARY, enabled = !busy, onClick = actions.onRefresh)
        CButton("Sign out", enabled = !busy, onClick = actions.onSignOut)
    }
    message?.let { Txt(it, CandyType.sm, c.mutedForeground) }
}

/**
 * Redesign's signed-in page, after the Mac's Settings > Environments: the account, then a section
 * title with Refresh at its right over one card of computers, each with the laptop glyph, its name and
 * its connection state under it, red when it failed.
 */
@Composable
private fun RedesignAccount(account: String, linked: List<LinkedComputer>, busy: Boolean, message: String?, actions: ConnectActions) {
    val c = Candy.colors
    Card {
        ListRow(account, icon = Icons.Cloud, detail = "Signed in to T3 Connect",
            trailing = { CButton("Sign out", enabled = !busy, size = ButtonSize.SM, onClick = actions.onSignOut) })
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt("Linked computers", CandyType.base.copy(fontSize = 15.sp, lineHeight = 20.sp), c.foreground, modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() })
        CButton(if (busy) "Refreshing" else "Refresh", kind = ButtonKind.GHOST, size = ButtonSize.SM, icon = Icons.RefreshCw, enabled = !busy, onClick = actions.onRefresh)
    }
    if (linked.isEmpty()) {
        EmptyState("No linked computers yet", "Turn on T3 Connect in T3 Code's settings on your computer.", icon = Icons.Laptop)
    } else Card {
        for ((i, s) in linked.withIndex()) {
            if (i > 0) Divider()
            val failed = s.state is ConnectionState.Offline || s.state is ConnectionState.Blocked
            ListRow(s.label, icon = Icons.Laptop, detail = s.state.label(),
                trailing = { Icon(Icons.ChevronRight, c.mutedForeground, 16.dp) },
                detailColor = if (failed) c.errorForeground else c.mutedForeground) { actions.onOpen(s) }
        }
    }
    message?.let { Txt(it, CandyType.sm, c.mutedForeground, modifier = Modifier.padding(start = 4.dp)) }
    Spacer(Modifier.height(8.dp))
}
