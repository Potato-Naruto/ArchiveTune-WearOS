/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import androidx.media3.common.MediaItem
import moe.rukamori.archivetune.playback.queues.Queue

/** A change to the queue made here, in the terms the device that is playing can apply. */
sealed interface QueueEdit {
    data class Insert(val items: List<MediaItem>, val playNext: Boolean) : QueueEdit

    data class Remove(val item: MediaItem) : QueueEdit

    /** [item] ends up immediately before [before], or at the end when it is null. */
    data class Move(val item: MediaItem, val before: MediaItem?) : QueueEdit
}

/**
 * The seam every "play this" tap and every queue edit passes through on its way to the local
 * player.
 *
 * A settable object rather than an injected dependency because [moe.rukamori.archivetune.playback.MusicService]
 * is created by the system before this feature's graph exists, and because it must answer "not
 * mine" cheaply on every play for the overwhelming majority of sessions where no peer is connected.
 */
object DevicePlayRouter {
    @Volatile
    private var playHandler: ((Queue) -> Boolean)? = null

    @Volatile
    private var editHandler: ((QueueEdit, () -> Unit) -> Boolean)? = null

    fun install(
        play: ((Queue) -> Boolean)?,
        edit: ((QueueEdit, () -> Unit) -> Boolean)? = null,
    ) {
        playHandler = play
        editHandler = edit
    }

    /** True when the pick was handed to the peer and must not also start here. */
    fun route(queue: Queue): Boolean = playHandler?.invoke(queue) == true

    /** True when a "play next"/"add to queue" edit was handed to the peer's queue. */
    fun routeEdit(
        items: List<MediaItem>,
        playNext: Boolean,
        playLocally: () -> Unit,
    ): Boolean = route(QueueEdit.Insert(items, playNext), playLocally)

    /** True when a removal was handed to the peer's queue. */
    fun routeRemove(
        item: MediaItem,
        removeHere: () -> Unit,
    ): Boolean = route(QueueEdit.Remove(item), removeHere)

    /** True when a reorder was handed to the peer's queue. */
    fun routeMove(
        item: MediaItem,
        before: MediaItem?,
        moveHere: () -> Unit,
    ): Boolean = route(QueueEdit.Move(item, before), moveHere)

    /**
     * Every edit answers through here so a failed write always has a way back.
     *
     * [applyLocally] runs on the main thread when the peer could not be written to, so an edit made
     * during a dying session is applied here instead of vanishing.
     */
    private fun route(
        edit: QueueEdit,
        applyLocally: () -> Unit,
    ): Boolean = editHandler?.invoke(edit, applyLocally) == true
}
