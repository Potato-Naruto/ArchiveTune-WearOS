/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.ui.devicesync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.devicesync.DeviceSyncManager
import moe.rukamori.archivetune.devicesync.session.ApprovalRequest
import moe.rukamori.archivetune.devicesync.session.PairingPrompt

/**
 * The approval half of pairing: this device holds the code and the human says yes.
 *
 * The code is shown grouped and at display size because the whole security property is that a
 * person compares six digits across two screens; a cramped or unreadable code degrades into
 * "just tap Allow".
 */
@Composable
fun DeviceApprovalDialog(
    deviceName: String,
    code: String,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text(text = stringResource(R.string.devices_pairing_title, deviceName)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.devices_pairing_body, deviceName),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = groupedPairingCode(code),
                    style = MaterialTheme.typography.displaySmall.copy(letterSpacing = 4.sp),
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onAllow) { Text(text = stringResource(R.string.allow)) }
        },
        dismissButton = {
            TextButton(onClick = onDeny) { Text(text = stringResource(R.string.devices_deny)) }
        },
    )
}

/** The other half: this device must retype the code the peer is showing. */
@Composable
fun PairingCodeEntryDialog(
    deviceName: String,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(text = stringResource(R.string.devices_pairing_code_title, deviceName)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { value ->
                    input = value.filter { it.isDigit() }.take(6)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(input) },
                enabled = isCompletePairingCode(input),
            ) {
                Text(text = stringResource(R.string.allow))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(text = stringResource(R.string.devices_deny)) }
        },
    )
}

/**
 * Owns whichever pairing dialog is currently relevant.
 *
 * Both flows are collected with `LaunchedEffect` into local state rather than
 * `collectAsStateWithLifecycle`, because a prompt must survive a recomposition without the
 * newest emission replacing an unanswered one mid-typing.
 */
@Composable
fun DeviceSyncDialogs(sync: DeviceSyncManager) {
    var approval by remember { mutableStateOf<ApprovalRequest?>(null) }
    var prompt by remember { mutableStateOf<PairingPrompt?>(null) }

    LaunchedEffect(sync) {
        sync.approvalRequests.collect { approval = it }
    }
    LaunchedEffect(sync) {
        sync.codePrompts.collect { prompt = it }
    }

    approval?.let { request ->
        DeviceApprovalDialog(
            deviceName = request.peer.deviceName,
            code = request.code,
            onAllow = {
                sync.respondToApproval(request.id, allow = true)
                approval = null
            },
            onDeny = {
                sync.respondToApproval(request.id, allow = false)
                approval = null
            },
        )
    }

    prompt?.let { request ->
        PairingCodeEntryDialog(
            deviceName = request.peerName,
            onSubmit = { code ->
                sync.submitCode(request.id, code)
                prompt = null
            },
            onCancel = {
                sync.cancelCode(request.id)
                prompt = null
            },
        )
    }
}
