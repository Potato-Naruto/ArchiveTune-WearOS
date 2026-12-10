/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.playback

import java.util.concurrent.atomic.AtomicReference

/**
 * The process's current [PlayerConnection], for callers that cannot depend on
 * [ImmersivePlayerRepository].
 *
 * The repository is `@ViewModelScoped`, so anything long-lived — the Devices sync listener, which
 * has to answer a peer while no player screen is composed — cannot inject it without dragging a
 * ViewModel-scoped binding into the singleton component (Dagger rejects that outright). This
 * holder is the narrow seam instead: one reference, published by the same `attach` that already
 * decides who the active connection is.
 *
 * It is deliberately not a second source of truth. Nothing here constructs or owns a connection;
 * it only remembers which one `ImmersivePlayerViewModel.bind` handed over, and `clear` will not
 * remove a newer connection published in the meantime.
 */
object PlayerConnectionHolder {
    private val ref = AtomicReference<PlayerConnection?>(null)

    val current: PlayerConnection? get() = ref.get()

    fun publish(playerConnection: PlayerConnection) {
        ref.set(playerConnection)
    }

    fun clear(playerConnection: PlayerConnection) {
        ref.compareAndSet(playerConnection, null)
    }
}

/**
 * Seeks to [positionMs] in the song on screen.
 *
 * Mid-crossfade the UI already shows the incoming song while the session player still sits on the
 * outgoing one, so a plain `seekTo` would land in the track that is fading out. This mirrors the
 * player sheet's own seek and is shared with it so the two cannot drift apart.
 */
fun seekToSongOnScreen(
    connection: PlayerConnection,
    positionMs: Long,
) {
    val player = connection.player
    val target = positionMs.coerceAtLeast(0L)
    if (player.currentMediaItem?.mediaId != connection.mediaMetadata.value?.id) {
        player.seekToNext()
    }
    player.seekTo(target)
}
