/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.desktop.account.AccountState
import moe.rukamori.archivetune.desktop.account.DesktopSettings
import moe.rukamori.archivetune.desktop.lyrics.DesktopLyricsProvider

/**
 * The appearance/account sheet, mirroring the phone's settings vocabulary.
 *
 * Every control here writes straight through to `settings.json`; there is no "Apply" button, so a
 * setting the user changes is the setting that survives a crash. That is also why each row is a
 * single value rather than a form.
 */
@Composable
fun SettingsDialog(
    settings: DesktopSettings,
    accountName: String?,
    onSettingsChange: (DesktopSettings) -> Unit,
    onOpenAccount: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        title = { Text("Settings") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                SettingsSection("Account") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = accountName ?: "Not signed in",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text =
                                    if (accountName != null) {
                                        "Playlists and settings follow this account"
                                    } else {
                                        "Sign in to sync playlists with the phone"
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onOpenAccount) {
                            Text(if (accountName != null) "Manage" else "Sign in")
                        }
                    }
                }

                SettingsSection("Theme") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = ThemeMode.fromStorage(settings.darkTheme) == mode,
                                onClick = { onSettingsChange(settings.copy(darkTheme = mode.name)) },
                                label = { Text(mode.name) },
                            )
                        }
                    }
                }

                SettingsSection("Color palette") {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        themePresets.forEach { preset ->
                            val argb = preset.seed.toArgb().toLong()
                            val selected = settings.seedColor == argb
                            Box(
                                modifier =
                                    Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(preset.seed)
                                        .then(
                                            if (selected) {
                                                Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .clickable {
                                            onSettingsChange(settings.copy(seedColor = argb))
                                        },
                                contentAlignment = Alignment.Center,
                            ) {}
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text =
                            themePresets
                                .firstOrNull { it.seed.toArgb().toLong() == settings.seedColor }
                                ?.label ?: "Custom",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Only the Cinnamoroll palette has stickers, so the control appears with it
                    // rather than sitting there doing nothing for the other six.
                    if (settingsSeed(settings.seedColor) == CinnamorollSeed) {
                        Spacer(Modifier.height(12.dp))
                        Text("Cinnamoroll stickers", style = MaterialTheme.typography.bodyLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StickerDensity.entries.forEach { density ->
                                FilterChip(
                                    selected = StickerDensity.fromStorage(settings.stickerDensity) == density,
                                    onClick = { onSettingsChange(settings.copy(stickerDensity = density.storageKey)) },
                                    label = { Text(density.label) },
                                )
                            }
                        }
                        Text(
                            text = "Clouds, hearts and the mascot drawn in this palette. Off keeps the colours only.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                SettingsSection("Lyrics") {
                    // Six providers no longer fit one row at a narrow window width.
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopLyricsProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = DesktopLyricsProvider.fromStorage(settings.lyricsProvider) == provider,
                                onClick = { onSettingsChange(settings.copy(lyricsProvider = provider.storageKey)) },
                                label = { Text(provider.label) },
                            )
                        }
                    }
                    Text(
                        text =
                            "LrcLib and Musixmatch answer for most tracks. BetterLyrics, BetterLyrics " +
                                "Portato, YouLyPlus and Unison carry word-level timings, which the pane " +
                                "still draws one line at a time.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                SettingsSection("Lyrics AI") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Romanize lyrics", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "Show the Latin-alphabet reading under each line, romanized by the endpoint below",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.romanizeLyrics,
                            onCheckedChange = { onSettingsChange(settings.copy(romanizeLyrics = it)) },
                        )
                    }
                    if (settings.romanizeLyrics) {
                        OutlinedTextField(
                            value = settings.aiBaseUrl,
                            onValueChange = { onSettingsChange(settings.copy(aiBaseUrl = it)) },
                            label = { Text("Endpoint") },
                            placeholder = { Text("https://openrouter.ai/api/v1") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = settings.aiModel,
                            onValueChange = { onSettingsChange(settings.copy(aiModel = it)) },
                            label = { Text("Model") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = settings.aiApiKey,
                            onValueChange = { onSettingsChange(settings.copy(aiApiKey = it)) },
                            label = { Text("API key") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text =
                                "Stored in settings.json on this computer. Only lyrics that are not already " +
                                    "Latin are sent, once per song.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                SettingsSection("Lists") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Compact rows", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "Show more songs at once",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.compactRows,
                            onCheckedChange = { onSettingsChange(settings.copy(compactRows = it)) },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Swap swipe actions", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text =
                                    if (settings.swipeActionsReversed) {
                                        "Swipe right plays next, swipe left adds to queue"
                                    } else {
                                        "Swipe right adds to queue, swipe left plays next"
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.swipeActionsReversed,
                            onCheckedChange = { onSettingsChange(settings.copy(swipeActionsReversed = it)) },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

/** The signed-in display name, or null when the account screen should say "Sign in". */
internal fun accountDisplayName(state: AccountState): String? =
    (state as? AccountState.SignedIn)?.name?.takeIf { it.isNotBlank() }

/** Convenience for the settings screen: turns the stored ARGB value back into a colour. */
internal fun settingsSeed(seedColor: Long): Color = Color(seedColor.toInt())
