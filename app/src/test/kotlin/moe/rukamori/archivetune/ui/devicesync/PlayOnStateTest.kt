/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.ui.devicesync

import moe.rukamori.archivetune.devicesync.session.PeerInfo
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_ANDROID
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_WINDOWS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayOnStateTest {
    private val desktop = peer("dev-desktop", "DESKTOP-7F2", paired = true)
    private val phone = peer("dev-phone", "Pixel 9", paired = true)
    private val stranger = peer("dev-other", "Someone else", paired = false)

    @Test
    fun `this device is always first`() {
        val entries = playOnEntries("Pixel 9", listOf(desktop, phone), emptyList(), activeDeviceId = null)
        assertEquals(LOCAL_DEVICE_ID, entries.first().deviceId)
        assertEquals(PlayOnStatus.PLAYING_HERE, entries.first().status)
    }

    @Test
    fun `peers follow, paired before unpaired`() {
        val entries =
            playOnEntries(
                localName = "Pixel 9",
                discovered = listOf(stranger, desktop, phone),
                pairedButAbsent = emptyList(),
                activeDeviceId = null,
            )
        val ids = entries.map { it.deviceId }
        assertEquals(listOf(LOCAL_DEVICE_ID, "dev-desktop", "dev-phone", "dev-other"), ids)
        assertEquals(PlayOnStatus.NOT_PAIRED, entries.last().status)
    }

    @Test
    fun `the device currently playing is labelled as such`() {
        val entries = playOnEntries("Pixel 9", listOf(desktop), emptyList(), activeDeviceId = "dev-desktop")
        val remote = entries.first { it.deviceId == "dev-desktop" }
        assertEquals(PlayOnStatus.PLAYING_THERE, remote.status)
        assertEquals("local device must not also claim to be playing", PlayOnStatus.PAIRED, entries.first().status)
    }

    @Test
    fun `a paired device that is not advertising is listed but not selectable`() {
        val entries =
            playOnEntries(
                localName = "Pixel 9",
                discovered = listOf(phone),
                pairedButAbsent = listOf("dev-desktop" to "DESKTOP-7F2"),
                activeDeviceId = null,
            )
        val offline = entries.first { it.deviceId == "dev-desktop" }
        assertEquals(PlayOnStatus.OFFLINE, offline.status)
        assertFalse("an offline device cannot receive a transfer", offline.selectable)
    }

    @Test
    fun `an absent device that is also discovered is not listed twice`() {
        val entries =
            playOnEntries(
                localName = "Pixel 9",
                discovered = listOf(desktop),
                pairedButAbsent = listOf("dev-desktop" to "DESKTOP-7F2"),
                activeDeviceId = null,
            )
        assertEquals(1, entries.count { it.deviceId == "dev-desktop" })
        assertTrue(entries.first { it.deviceId == "dev-desktop" }.selectable)
    }

    @Test
    fun `no peers still yields this device`() {
        val entries = playOnEntries("Pixel 9", emptyList(), emptyList(), activeDeviceId = null)
        assertEquals(1, entries.size)
    }

    @Test
    fun `pairing code is grouped three and three`() {
        assertEquals("482 913", groupedPairingCode("482913"))
        assertEquals("000 001", groupedPairingCode("000001"))
        assertEquals("12", groupedPairingCode("12"))
    }

    @Test
    fun `incomplete codes are rejected`() {
        assertFalse(isCompletePairingCode("48291"))
        assertFalse(isCompletePairingCode(""))
        assertTrue(isCompletePairingCode("482913"))
        assertTrue("spaces typed by the user must not block submission", isCompletePairingCode("482 913"))
    }

    private fun peer(
        id: String,
        name: String,
        paired: Boolean,
    ) = PeerInfo(
        deviceId = id,
        deviceName = name,
        platform = PLATFORM_ANDROID,
        address = "192.168.0.2",
        port = 1234,
        groupTag = "tag",
        paired = paired,
    )
}
