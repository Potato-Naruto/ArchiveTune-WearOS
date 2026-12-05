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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.desktop.account.AccountState
import moe.rukamori.archivetune.desktop.account.DesktopSettings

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
