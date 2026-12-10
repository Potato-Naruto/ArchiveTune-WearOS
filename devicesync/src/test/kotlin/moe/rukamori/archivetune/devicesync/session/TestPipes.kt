/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import moe.rukamori.archivetune.devicesync.wire.DeviceMessage

/** Two connected in-memory pipes. Lets the whole handshake be tested without sockets. */
fun inMemoryPipePair(): Pair<DevicePipe, DevicePipe> {
    val aToB = Channel<DeviceMessage>(Channel.UNLIMITED)
    val bToA = Channel<DeviceMessage>(Channel.UNLIMITED)
    return ChannelPipe(aToB, bToA) to ChannelPipe(bToA, aToB)
}

private class ChannelPipe(
    private val outgoing: SendChannel<DeviceMessage>,
    private val incoming: ReceiveChannel<DeviceMessage>,
) : DevicePipe {
    override suspend fun send(message: DeviceMessage) {
        outgoing.send(message)
    }

    override suspend fun receive(): DeviceMessage = incoming.receive()

    override suspend fun close() {
        outgoing.close()
    }
}
