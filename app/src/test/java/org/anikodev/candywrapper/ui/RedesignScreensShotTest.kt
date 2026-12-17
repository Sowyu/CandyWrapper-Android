package org.anikodev.candywrapper.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import java.nio.file.Files
import org.anikodev.candywrapper.core.diff.UnifiedDiff
import org.anikodev.candywrapper.core.sync.BlockReason
import org.anikodev.candywrapper.core.sync.ConnectionState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Redesign's T3 Connect, pairing, timing and diff pages, drawn from plain state in dark and light. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class RedesignScreensShotTest {
    private val dir = Files.createTempDirectory("redesign-screens").toFile()
    private val store = DitherArtStore(dir, dir, renderOnPeek = true)

    private fun redesignShot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        wallClock = { Fixtures.NOW }
        captureRoboImage(
            "src/test/snapshots/redesign/$name.${if (dark) "dark" else "light"}.png",
            RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f)),
        ) {
            CandyTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT, RedesignStyle()) {
                CompositionLocalProvider(LocalProjectIcons provides Fixtures.icons, LocalArtStore provides store) {
                    AppShell(DrawerState(open = false), sidebar = {}) { content() }
                }
            }
        }
    }

    private fun signIn(dark: Boolean) = redesignShot("connect-sign-in-phone", dark) {
        ConnectPanel(null, SignInForm(email = "anika@example.com"), emptyList(), busy = false, message = null, actions = ConnectActions())
    }
    @Test fun signInLight() = signIn(false)
    @Test fun signInDark() = signIn(true)

    private fun code(dark: Boolean) = redesignShot("connect-code-phone", dark) {
        ConnectPanel(
            null, SignInForm(email = "anika@example.com", sentTo = "anika@example.com", code = "1234", error = "Incorrect code. Try again."),
            emptyList(), busy = false, message = null, actions = ConnectActions(),
        )
    }
    @Test fun codeLight() = code(false)
    @Test fun codeDark() = code(true)

    private fun account(dark: Boolean) = redesignShot("connect-account-phone", dark) {
        ConnectPanel(
            "anika@example.com", SignInForm(),
            listOf(
                LinkedComputer("e1", "anika's MacBook Pro", ConnectionState.Live(route = "tunnel", connectMs = 312)),
                LinkedComputer("e2", "studio", ConnectionState.Blocked("The environment credential is invalid.", BlockReason.entries.first())),
            ),
            busy = false, message = "Up to date.", actions = ConnectActions(),
        )
    }
    @Test fun accountLight() = account(false)
    @Test fun accountDark() = account(true)

    private fun pair(dark: Boolean) = redesignShot("pair-phone", dark) {
        PairPanel("http://192.168.1.20:3773/pair#token", "", busy = false, error = "Couldn't reach 192.168.1.20:3773. Check that the phone is on the same network.")
    }
    @Test fun pairLight() = pair(false)
    @Test fun pairDark() = pair(true)

    private fun diagnostics(dark: Boolean) = redesignShot("diagnostics-phone", dark) {
        DiagnosticsPanel(
            listOf(
                DiagnosticsComputer("e1", "anika's MacBook Pro", ConnectionState.Live(route = "tunnel", connectMs = 312)),
                DiagnosticsComputer("e2", "mac-mini", ConnectionState.Offline("Offline · retrying in 8 s", null)),
            ),
            listOf(
                "     0 process.start",
                "    41 app.created",
                "   118 cache.opened  3 environments",
                "   164 sidebar.drawn  42 threads",
                "   402 connect.ticket  e1",
                "   476 connect.live  e1 tunnel 312 ms",
                "   590 thread.open  e1:t1",
                "   633 thread.drawn  e1:t1 58 rows",
            ),
            update = { Txt("CandyWrapper 0.42.0", CandyType.base, Candy.colors.foreground, modifier = Modifier.padding(16.dp)) },
        )
    }
    @Test fun diagnosticsLight() = diagnostics(false)
    @Test fun diagnosticsDark() = diagnostics(true)

    private fun diff(dark: Boolean) = redesignShot("diff-phone", dark) {
        DiffPanel("Copy T3's sidebar", UnifiedDiff.parse(PATCH), null, wrap = true, collapsed = mapOf(1 to true))
    }
    @Test fun diffLight() = diff(false)
    @Test fun diffDark() = diff(true)

    private companion object {
        val PATCH = """
            diff --git a/src/greet.ts b/src/greet.ts
            --- a/src/greet.ts
            +++ b/src/greet.ts
            @@ -3,7 +3,8 @@
             // Greets people by name.
            -export function greet(name: string) {
            -  return "Hello " + name;
            +export function greet(name: string): string {
            +  const trimmed = name.trim();
            +  return `Hello, ${'$'}{trimmed}!`;
             }
             ~
             const LIMIT = 42;
            @@ -21,3 +22,3 @@ export function wave() {
             export function wave() {
            -  return "bye";
            +  return "wave";
             }
            \ No newline at end of file
            diff --git a/docs/design.md b/docs/design.md
            --- a/docs/design.md
            +++ b/docs/design.md
            @@ -1,1 +1,2 @@
             # Design
            +Redesign is the default look.
        """.trimIndent().replace("\n ~\n", "\n \n")
    }
}

