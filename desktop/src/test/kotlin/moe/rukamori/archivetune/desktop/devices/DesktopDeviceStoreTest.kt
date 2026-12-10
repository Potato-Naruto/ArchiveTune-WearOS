/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import moe.rukamori.archivetune.devicesync.session.Peer
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_WINDOWS
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The identity and trust half of device sync, on disk.
 *
 * Both failure modes here are silent: a regenerated key looks like "my phone asks to pair again
 * every launch", and a corrupt file that throws would break the player's start-up. The tests pin
 * the stable-identity and corrupt-file-degrades behaviour, and that a forgotten peer really is
 * forgotten (pins and failure counters together).
 */
class DesktopDeviceStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `identity is stable across reopen`() {
        val root = folder.newFolder("devices")
        val first = DesktopDeviceStore(root)
        val second = DesktopDeviceStore(root)

        assertArrayEquals(first.identity.publicKey, second.identity.publicKey)
        assertEquals(first.deviceId, second.deviceId)
    }

    @Test
    fun `peer pins and failure counts persist`() {
        val store = DesktopDeviceStore(folder.newFolder("pins"))
        val peer = Peer("dev-b", "DESKTOP", PLATFORM_WINDOWS, ByteArray(32) { it.toByte() })
        store.peerStore.pin(peer)
        store.peerStore.recordFailedApproval("dev-b")

        val reopened = DesktopDeviceStore(store.root)

        assertArrayEquals(peer.publicKey, checkNotNull(reopened.peerStore.pinned("dev-b")).publicKey)
        assertEquals(1, reopened.peerStore.failedApprovals("dev-b"))
    }

    @Test
    fun `forget removes a peer and its failures`() {
        val store = DesktopDeviceStore(folder.newFolder("forget"))
        store.peerStore.pin(Peer("dev-b", "DESKTOP", PLATFORM_WINDOWS, ByteArray(32)))
        store.peerStore.recordFailedApproval("dev-b")

        store.peerStore.forget("dev-b")

        assertNull(store.peerStore.pinned("dev-b"))
        assertEquals(0, store.peerStore.failedApprovals("dev-b"))
        assertTrue(store.peerStore.all().isEmpty())
    }

    @Test
    fun `corrupt file yields a fresh identity without throwing`() {
        val root = folder.newFolder("corrupt")
        File(root, "devices.json").writeText("{not json")

        assertNotNull(DesktopDeviceStore(root).identity)
    }

    @Test
    fun `device id and name are wire-safe`() {
        val store = DesktopDeviceStore(folder.newFolder("safe"))

        assertTrue(store.deviceId.isNotBlank())
        assertTrue("device id is ${store.deviceId.length} chars", store.deviceId.length <= 64)
        assertTrue(store.deviceName.isNotBlank())
        assertTrue(store.deviceName.length <= 64)
    }
}
