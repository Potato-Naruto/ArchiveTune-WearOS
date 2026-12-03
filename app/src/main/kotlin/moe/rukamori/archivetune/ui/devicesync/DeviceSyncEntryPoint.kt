/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.ui.devicesync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import moe.rukamori.archivetune.devicesync.DeviceSyncManager

/**
 * Reaches the singleton from composables that are not backed by a ViewModel.
 *
 * A `@HiltViewModel` would also work, but the player menu already has a lot of state and adding
 * a ViewModel scope just to read three flows would outlive the sheet. An entry point keeps the
 * lifetime equal to the app's, which is what the manager actually is.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DeviceSyncEntryPoint {
    fun deviceSyncManager(): DeviceSyncManager
}

@Composable
fun rememberDeviceSyncManager(): DeviceSyncManager {
    val context = LocalContext.current
    return remember(context) {
        EntryPointAccessors
            .fromApplication(context.applicationContext, DeviceSyncEntryPoint::class.java)
            .deviceSyncManager()
    }
}
