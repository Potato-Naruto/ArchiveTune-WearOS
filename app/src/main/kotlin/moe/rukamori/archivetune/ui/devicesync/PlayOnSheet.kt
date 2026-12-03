/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.devicesync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.devicesync.DeviceSyncManager
import moe.rukamori.archivetune.devicesync.session.TransferOutcome

/**
 * "Play on" picker, rendered inline in the player menu body.
 *
 * Not a second `ModalBottomSheet`: the menu is already a sheet, and this app's in-menu pickers
 * (see `AppleMusicSleepTimerSheet`) are drawn inline so two scrims never fight over which one a
 * back gesture dismisses.
 *
 * Discovery starts the first time this is shown and then stays up. It deliberately does not stop
 * when the body is replaced: this phone must keep advertising and accept a connection afterwards,
 * or another device could only hand playback over while our own picker happened to be open. That
 * is also why [DeviceSyncManager] is a process-lifetime singleton.
 */
@Composable
fun PlayOnSheetHost(
    sync: DeviceSyncManager,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val peers by sync.peers.collectAsStateWithLifecycle()
    val discoveryError by sync.discoveryError.collectAsStateWithLifecycle()

    LaunchedEffect(sync) {
        sync.start().onFailure { error ->
            onMessage(error.message ?: "Devices are unavailable")
        }
    }

    val entries =
        playOnEntries(
            localName = sync.localDeviceName,
            discovered = peers,
            pairedButAbsent = sync.pairedButAbsent(),
            activeDeviceId = sync.activeDeviceId,
        )
    // Resolved here, where a composable context exists. Deliberately concatenated rather than
    // String.format'ed inside the click: `outcome.message` can originate from the peer's error
    // frame, and formatting untrusted text would let a stray `%s` throw or inject.
    val failurePrefix = stringResource(R.string.devices_transfer_failed, "")

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.play_on),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.devices_done))
            }
        }

        discoveryError?.let { error ->
            Text(
                text = stringResource(R.string.devices_discovery_error, error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
        }

        entries.forEach { entry ->
            ListItem(
                headlineContent = { Text(text = entry.name) },
                supportingContent = { Text(text = statusLabel(entry.status)) },
                leadingContent = {
                    Icon(
                        painter = painterResource(entry.iconRes()),
                        contentDescription = null,
                    )
                },
                trailingContent = {
                    if (!entry.selectable) {
                        Text(
                            text = stringResource(R.string.devices_offline),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                modifier =
                    Modifier.clickable(enabled = entry.selectable) {
                        if (entry.deviceId == LOCAL_DEVICE_ID) {
                            scope.launch {
                                sync.reclaimPlayback()
                                onDismiss()
                            }
                        } else {
                            scope.launch {
                                when (val outcome = sync.offerTo(entry.deviceId)) {
                                    is TransferOutcome.Accepted -> onDismiss()
                                    is TransferOutcome.Rejected -> onMessage(failurePrefix + outcome.message)
                                }
                            }
                        }
                    },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 56.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }

        if (entries.size <= 1 && discoveryError == null) {
            Text(
                text = stringResource(R.string.devices_none_found),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
            )
        }
    }
}

@Composable
private fun statusLabel(status: PlayOnStatus): String =
    stringResource(
        when (status) {
            PlayOnStatus.PLAYING_HERE -> R.string.devices_playing_here
            PlayOnStatus.PLAYING_THERE -> R.string.devices_playing_there
            PlayOnStatus.PAIRED -> R.string.devices_paired
            PlayOnStatus.NOT_PAIRED -> R.string.devices_not_paired
            PlayOnStatus.OFFLINE -> R.string.devices_offline
        },
    )

private fun PlayOnEntry.iconRes(): Int =
    when (deviceId) {
        LOCAL_DEVICE_ID -> R.drawable.phone
        else -> R.drawable.desktop_windows
    }
