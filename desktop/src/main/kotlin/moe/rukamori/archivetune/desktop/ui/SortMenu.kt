/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * A "Sort: …" button with a menu of columns and a direction toggle.
 *
 * [choices] must list the unsorted order first: the menu reads that first key as "Original" and
 * clears the direction when it is picked, because "descending original order" is not a state the
 * lists can show. The direction item is disabled when [canReverse] is false for the same reason.
 */
@Composable
internal fun <K> SortMenu(
    selected: K,
    choices: List<Pair<K, String>>,
    descending: Boolean,
    canReverse: Boolean,
    onSelected: (K) -> Unit,
    onDescendingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val original = choices.firstOrNull()?.first
    val sorted = selected != original
    val label = choices.firstOrNull { it.first == selected }?.second ?: choices.firstOrNull()?.second.orEmpty()

    Box(modifier = modifier) {
        TextButton(onClick = { expanded = true }) {
            Text("Sort: $label")
            if (sorted) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    contentDescription = if (descending) "Descending" else "Ascending",
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (key, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        expanded = false
                        onSelected(key)
                        // Order has no direction, so picking it must not leave a stale arrow on.
                        if (key == original) onDescendingChange(false)
                    },
                    trailingIcon = {
                        if (key == selected) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Descending") },
                enabled = canReverse,
                onClick = {
                    expanded = false
                    onDescendingChange(!descending)
                },
                trailingIcon = {
                    if (descending) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
            )
        }
    }
}
