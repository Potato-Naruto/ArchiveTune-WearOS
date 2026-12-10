/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.devicesync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.devicesync.DeviceSyncManager
import moe.rukamori.archivetune.devicesync.SyncLogEntry
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.session.TransferOutcome
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    val activeDeviceId by sync.activeDeviceId.collectAsStateWithLifecycle()
    val remoteState by sync.remoteState.collectAsStateWithLifecycle()
    val remoteQueue by sync.remoteQueue.collectAsStateWithLifecycle()
    val syncLog by sync.syncLog.collectAsStateWithLifecycle()

    // The outcome has to appear *inside* this sheet: the host reports through a snackbar that
    // sits behind the modal, so a refusal used to read as a tap that did nothing at all.
    var pendingDeviceId by remember { mutableStateOf<String?>(null) }
    var transferError by remember { mutableStateOf<String?>(null) }

    // The root hook already asked for the Android 17 local-network grant; this is the second
    // chance, because a launch-time denial would otherwise leave the picker permanently empty.
    StartDeviceSync(sync = sync, onFailure = onMessage)

    val entries =
        playOnEntries(
            localName = sync.localDeviceName,
            discovered = peers,
            pairedButAbsent = sync.pairedButAbsent(),
            activeDeviceId = activeDeviceId,
        )
    // Resolved here, where a composable context exists. Deliberately concatenated rather than
    // String.format'ed inside the click: `outcome.message` can originate from the peer's error
    // frame, and formatting untrusted text would let a stray `%s` throw or inject.
    val failurePrefix = stringResource(R.string.devices_transfer_failed, "")
    // Hoisted for the same reason: the click lambda is not a composable context.
    val reclaimFailedMessage = failurePrefix + stringResource(R.string.devices_reclaim_failed)
    val otherDeviceName = stringResource(R.string.devices_another_device)
    val remoteName = entries.firstOrNull { it.deviceId == activeDeviceId }?.name ?: otherDeviceName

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

        if (pendingDeviceId != null) {
            Text(
                text = stringResource(R.string.devices_connecting),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
        }

        transferError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
        }

        // The peer's music is the state the user is acting on while it is the one making sound;
        // hiding it behind the device list made the phone look like it was still the player.
        if (activeDeviceId != null && remoteState != null) {
            RemotePlaybackSection(
                deviceName = remoteName,
                state = remoteState!!,
                queue = remoteQueue,
                onPlayPause = {
                    scope.launch {
                        if (remoteState?.playing == true) sync.sendRemotePause() else sync.sendRemotePlay()
                    }
                },
                onPrevious = { scope.launch { sync.sendRemoteSkipPrevious() } },
                onNext = { scope.launch { sync.sendRemoteSkipNext() } },
                onPlayIndex = { index -> scope.launch { sync.sendRemotePlayIndex(index) } },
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
                    Modifier.clickable(enabled = entry.selectable && pendingDeviceId == null) {
                        if (entry.deviceId == LOCAL_DEVICE_ID) {
                            scope.launch {
                                transferError = null
                                // Without a remote session there is nothing to take back; tapping
                                // "This device" then just closes the sheet.
                                if (activeDeviceId == null || sync.reclaimPlayback()) {
                                    onDismiss()
                                } else {
                                    transferError = reclaimFailedMessage
                                    onMessage(reclaimFailedMessage)
                                }
                            }
                        } else {
                            scope.launch {
                                transferError = null
                                pendingDeviceId = entry.deviceId
                                try {
                                    when (val outcome = sync.offerTo(entry.deviceId)) {
                                        is TransferOutcome.Accepted -> onDismiss()
                                        is TransferOutcome.Rejected -> {
                                            transferError = failurePrefix + outcome.message
                                            onMessage(failurePrefix + outcome.message)
                                        }
                                    }
                                } finally {
                                    pendingDeviceId = null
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

        SyncLogSection(
            entries = syncLog,
            onClear = sync::clearSyncLog,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * The stages this phone went through, on the phone itself.
 *
 * A failed hand-off otherwise leaves no trace unless someone is attached to logcat, and the one
 * line the picker shows (`unreachable`, `auth_failed`) does not say whether discovery, resolve,
 * connect, the handshake or the transfer ack is where it stopped. Collapsed by default so the
 * picker still reads as a picker.
 */
@Composable
private fun SyncLogSection(
    entries: List<SyncLogEntry>,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val timeFormat = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }

    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(
                    text =
                        stringResource(
                            if (expanded) R.string.devices_log_hide else R.string.devices_log_show,
                            entries.size,
                        ),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            if (entries.isNotEmpty()) {
                TextButton(
                    onClick = {
                        clipboard.setText(
                            AnnotatedString(entries.joinToString("\n") { formatLogEntry(it, timeFormat) }),
                        )
                    },
                ) {
                    Text(text = stringResource(R.string.devices_log_copy))
                }
                TextButton(onClick = onClear) {
                    Text(text = stringResource(R.string.devices_log_clear))
                }
            }
        }
        if (expanded) {
            if (entries.isEmpty()) {
                Text(
                    text = stringResource(R.string.devices_log_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                )
            } else {
                // Newest first, height-capped: the outer menu already scrolls, and a log inside a
                // scrolling parent must not be what decides how tall the sheet gets.
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp),
                ) {
                    entries.asReversed().forEach { entry ->
                        Text(
                            text = formatLogEntry(entry, timeFormat),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun formatLogEntry(
    entry: SyncLogEntry,
    formatter: DateTimeFormatter,
): String = "${Instant.ofEpochMilli(entry.at).atZone(ZoneId.systemDefault()).format(formatter)}  ${entry.message}"

/**
 * The peer's now-playing and queue, mirroring what the desktop shows when the phone is the
 * player. Rows are tappable because the indices refer to the peer's queue, not ours — the
 * `play_index` command is the only safe way to act on a row we do not own.
 */
@Composable
private fun RemotePlaybackSection(
    deviceName: String,
    state: DeviceState,
    queue: List<TrackRef>,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayIndex: (Int) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.devices_playing_on, deviceName),
            style = MaterialTheme.typography.titleMedium,
        )
        val track = state.track
        if (track != null) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (track.artist.isNotBlank()) {
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                text = stringResource(R.string.devices_remote_idle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // The position arrives once a second on the heartbeat, so the bar moves with the device
        // that is actually playing instead of sitting still until the next state frame.
        val length = track?.durationMs?.takeIf { it > 0L }
        if (length != null) {
            LinearProgressIndicator(
                progress = { (state.positionMs.toFloat() / length).coerceIn(0f, 1f) },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            IconButton(onClick = onPrevious) {
                Icon(painterResource(R.drawable.skip_previous), contentDescription = null)
            }
            IconButton(onClick = onPlayPause) {
                Icon(
                    painterResource(if (state.playing) R.drawable.pause else R.drawable.play),
                    contentDescription = null,
                )
            }
            IconButton(onClick = onNext) {
                Icon(painterResource(R.drawable.skip_next), contentDescription = null)
            }
        }

        if (queue.isNotEmpty()) {
            Text(
                text = stringResource(R.string.devices_remote_queue, queue.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            queue.take(MAX_MIRRORED_QUEUE_ROWS).forEachIndexed { index, item ->
                ListItem(
                    headlineContent = {
                        Text(
                            text = item.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (index == state.index) MaterialTheme.colorScheme.primary else Color.Unspecified,
                        )
                    },
                    supportingContent = {
                        Text(
                            text = item.artist,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.clickable { onPlayIndex(index) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** The outer menu already scrolls; composing an entire 500-track queue would not. */
private const val MAX_MIRRORED_QUEUE_ROWS = 50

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
