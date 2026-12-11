/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import moe.rukamori.archivetune.desktop.devices.DeviceChoice
import moe.rukamori.archivetune.desktop.devices.DeviceChoiceStatus
import moe.rukamori.archivetune.devicesync.session.ApprovalRequest
import moe.rukamori.archivetune.devicesync.session.PairingPrompt

/**
 * The "Play on" surface.
 *
 * A dialog rather than a rail entry: it is a momentary choice, and the phone presents it the same
 * way (a sheet from the player menu). [message] carries a failed transfer's reason, which the
 * picker keeps visible instead of closing over it — a switch that silently did nothing is the bug
 * this surface exists to avoid.
 */
@Composable
fun DevicePickerDialog(
    localName: String,
    choices: List<DeviceChoice>,
    discoveryError: String?,
    message: String?,
    onSelect: (DeviceChoice) -> Unit,
    /** Shown while a peer holds playback: asks it to mirror its queue again. */
    onResync: (() -> Unit)? = null,
    /** Forgets every pairing; the next connection has to be approved again. */
    onFlush: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    // Two clicks: forgetting every device is recoverable only by pairing again, and this button
    // sits beside "Done" where a mis-click is easy.
    var confirmingFlush by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(modifier = Modifier.width(440.dp).padding(vertical = 16.dp)) {
                Text(
                    text = "Play on",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp),
                )
                Text(
                    text = localName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp),
                )

                discoveryError?.let { error ->
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
                    )
                }
                message?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
                    )
                }

                Spacer(Modifier.height(8.dp))

                choices.forEach { choice ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = choice.selectable) { onSelect(choice) }
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = choice.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = statusLabel(choice.status),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!choice.selectable) {
                            Text(
                                text = "Offline",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 24.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }

                if (choices.size <= 1 && discoveryError == null) {
                    Text(
                        text = "No other devices found on this network. Keep the app open on the other device and make sure both are on the same Wi-Fi.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                ) {
                    onResync?.let { resync ->
                        TextButton(onClick = resync) { Text("Re-sync queue") }
                    }
                    onFlush?.let { flush ->
                        TextButton(
                            onClick = {
                                if (confirmingFlush) {
                                    flush()
                                    confirmingFlush = false
                                } else {
                                    confirmingFlush = true
                                }
                            },
                        ) {
                            Text(if (confirmingFlush) "Forget all devices?" else "Reset connection")
                        }
                    }
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
            }
        }
    }
}

/**
 * First-contact approval. The code is shown here; the other device types it, which binds the
 * pairing to that device's key rather than to anything visible on the network.
 */
@Composable
fun DeviceApprovalDialog(
    request: ApprovalRequest,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text("Allow ${request.peer.deviceName} to control playback?") },
        text = {
            Column {
                Text("Enter this code on the other device:")
                Spacer(Modifier.height(8.dp))
                Text(
                    text = groupCode(request.code),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = { TextButton(onClick = onAllow) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onDeny) { Text("Deny") } },
    )
}

/** The initiator side of pairing: type the code the other device is showing. */
@Composable
fun PairingCodeDialog(
    prompt: PairingPrompt,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Enter the code shown on ${prompt.peerName}") },
        text = {
            OutlinedTextField(
                value = code,
                onValueChange = { input -> code = input.filter { it.isDigit() }.take(6) },
                singleLine = true,
                label = { Text("Six-digit code") },
            )
        },
        // Disabled until complete, so an accidental click cannot spend one of the five attempts.
        confirmButton = {
            TextButton(enabled = code.length == 6, onClick = { onSubmit(code) }) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

private fun statusLabel(status: DeviceChoiceStatus): String =
    when (status) {
        DeviceChoiceStatus.PLAYING_HERE -> "Playing on this computer"
        DeviceChoiceStatus.PLAYING_THERE -> "Playing on this device"
        DeviceChoiceStatus.PAIRED -> "Paired"
        DeviceChoiceStatus.NOT_PAIRED -> "Not paired yet"
        DeviceChoiceStatus.OFFLINE -> "Not on this network"
    }

/** `"482913"` -> `"482 913"`, so it can be read across the room without losing the place. */
private fun groupCode(code: String): String {
    val digits = code.filter { it.isDigit() }.take(6)
    return if (digits.length <= 3) digits else "${digits.substring(0, 3)} ${digits.substring(3)}"
}
