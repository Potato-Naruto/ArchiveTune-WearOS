/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import moe.rukamori.archivetune.desktop.account.AccountController
import moe.rukamori.archivetune.desktop.account.AccountState
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.net.URI

/**
 * The account screen.
 *
 * The lead action is a normal Google login in an installed Edge or Chrome. The browser runs on a
 * disposable profile and the app reads the resulting music.youtube.com session over its DevTools
 * endpoint, so the user never touches a cookie by hand. That session is not a shortcut: playlists
 * are served by `WEB_REMIX`, which authenticates with the cookie + SAPISIDHASH pair and nothing
 * else, so it is the same credential the phone's WebView login produces. Once both devices hold
 * it, they see one account and one set of playlists — there is no upload step.
 *
 * The manual paste is kept only as a fallback for machines where no browser can be driven, and the
 * device-code flow stays explicitly secondary: it is a genuine Google login and is the phone's
 * alternative path, but it only authenticates playback, so the screen says so rather than letting
 * a signed-in name imply the library arrived.
 */
@Composable
fun AccountPane(
    controller: AccountController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var cookieText by remember { mutableStateOf("") }
    var showCookieField by remember { mutableStateOf(false) }
    var showDeviceCode by remember { mutableStateOf(false) }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Icon(
            imageVector = Icons.Rounded.AccountCircle,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))

        when (val state = controller.account) {
            is AccountState.SignedIn -> {
                Text(
                    text = state.name.ifBlank { "Signed in" },
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (state.email.isNotBlank()) {
                    Text(
                        text = state.email,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text =
                            if (state.libraryEnabled) {
                                "Playlists and settings sync through this account"
                            } else {
                                "Playback is signed in — the library still needs the web session"
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Signed in for playback but not yet for the library: the unlock has to stay
                // reachable here, or the user would have to sign out first to get playlists.
                if (!state.libraryEnabled) {
                    Spacer(Modifier.height(20.dp))
                    Button(onClick = controller::startBrowserLogin) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sign in with Google")
                    }
                    Spacer(Modifier.height(12.dp))
                    CookieCard(
                        cookieText = cookieText,
                        onCookieTextChange = { cookieText = it },
                        expanded = true,
                        onExpand = {},
                        onSignIn = { controller.signInWithCookie(cookieText) },
                    )
                }

                Spacer(Modifier.height(24.dp))
                OutlinedButton(onClick = controller::signOut) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Sign out")
                }
            }

            is AccountState.AwaitingCode -> {
                Text("Sign in with a code", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Open the Google verification page and type this code. This window finishes signing in by itself.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 480.dp),
                )
                Spacer(Modifier.height(20.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = state.code.userCode,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 32.sp,
                            letterSpacing = 4.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { openBrowser(state.code.verificationUrl) }) {
                                Text("google.com/device")
                            }
                            TextButton(onClick = { copyToClipboard(state.code.userCode) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Waiting for approval…", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = controller::cancelLogin) { Text("Cancel") }
            }

            is AccountState.AwaitingBrowser -> {
                Text("Finish signing in", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "A browser window just opened. Sign in with Google there — this window finishes by itself and your playlists load as soon as the browser has the session.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 480.dp),
                )
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Waiting for the browser…", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = controller::cancelLogin) { Text("Cancel") }
            }

            else -> {
                Text("Sign in with Google", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Sign in to the same Google account the phone uses. A browser window opens so you can log in normally — no cookie to copy. Both devices then see the same playlists.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 500.dp),
                )
                Spacer(Modifier.height(20.dp))

                Button(onClick = controller::startBrowserLogin) {
                    Text("Sign in with Google")
                }

                if (state is AccountState.Error) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 500.dp),
                    )
                }

                Spacer(Modifier.height(24.dp))
                CookieCard(
                    cookieText = cookieText,
                    onCookieTextChange = { cookieText = it },
                    expanded = showCookieField,
                    onExpand = { showCookieField = true },
                    onSignIn = { controller.signInWithCookie(cookieText) },
                )

                Spacer(Modifier.height(24.dp))
                if (!showDeviceCode) {
                    TextButton(onClick = { showDeviceCode = true }) {
                        Text("Use a device code instead (playback only)")
                    }
                } else {
                    Card(
                        modifier = Modifier.widthIn(max = 520.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Text("Sign in with a code", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Google can sign this computer in without a browser cookie by showing a code you type on your phone. It authenticates playback; your playlists still need the web session above.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(onClick = controller::startDeviceLogin) {
                                Text("Get a code")
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onBack) { Text("Back") }
    }
}

/**
 * The cookie step, shared by the signed-out screen and the "playback only" state.
 *
 * The cookie is a long string of the form `SID=…; HSID=…; SSID=…; APISID=…; SAPISID=…`, so the
 * field is multi-line and labelled with that shape instead of a generic "token" box.
 */
@Composable
private fun CookieCard(
    cookieText: String,
    onCookieTextChange: (String) -> Unit,
    expanded: Boolean,
    onExpand: () -> Unit,
    onSignIn: () -> Unit,
) {
    Card(
        modifier = Modifier.widthIn(max = 520.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text("Paste a cookie instead", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Only if the browser window cannot open. Sign in at music.youtube.com, then copy the whole `cookie` request header for that site from your browser's developer tools and paste it here. It is stored only on this computer.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            if (!expanded) {
                OutlinedButton(onClick = onExpand) { Text("I'm signed in — paste the cookie") }
            } else {
                OutlinedTextField(
                    value = cookieText,
                    onValueChange = onCookieTextChange,
                    label = { Text("Cookie") },
                    placeholder = { Text("SID=…; HSID=…; SSID=…; APISID=…; SAPISID=…") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSignIn,
                        enabled = cookieText.isNotBlank(),
                    ) { Text("Sign in") }
                    TextButton(onClick = { readClipboard()?.let(onCookieTextChange) }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Paste")
                    }
                }
            }
        }
    }
}

/** Opens a URL in the system browser. Failing to is not worth an error dialog. */
internal fun openBrowser(url: String) {
    runCatching {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().browse(URI(url))
        }
    }
}

/**
 * Clipboard access through AWT rather than Compose's clipboard local.
 *
 * Compose's text clipboard API is deprecated in favour of a `ClipEntry`-based one that has no
 * portable "plain text" helper; this is a desktop-only window, so the AWT clipboard is both
 * simpler and exactly the clipboard the user's Ctrl+V targets.
 */
internal fun copyToClipboard(text: String) {
    runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}

internal fun readClipboard(): String? =
    runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            clipboard.getData(DataFlavor.stringFlavor) as? String
        } else {
            null
        }
    }.getOrNull()
