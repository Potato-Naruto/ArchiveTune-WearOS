/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import moe.rukamori.archivetune.devicesync.session.PeerInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceChoicesTest {
    private fun peer(
        id: String,
        name: String,
        paired: Boolean = true,
    ) = PeerInfo(
        deviceId = id,
        deviceName = name,
        platform = "android",
        address = "192.168.1.20",
        port = 44_000,
        groupTag = "tag",
        paired = paired,
    )

    @Test
    fun `this computer comes first and is playing here when nothing is remote`() {
        val choices = deviceChoices("Bedroom PC", emptyList(), emptyList(), null)

        assertEquals(1, choices.size)
        assertEquals(LOCAL_DEVICE_ID, choices[0].deviceId)
        assertEquals(DeviceChoiceStatus.PLAYING_HERE, choices[0].status)
        assertTrue(choices[0].selectable)
    }

    @Test
    fun `the active peer is marked as playing there`() {
        val choices =
            deviceChoices(
                localName = "Bedroom PC",
                discovered = listOf(peer("phone", "Pixel")),
                pairedButAbsent = emptyList(),
                activeDeviceId = "phone",
            )

        assertEquals(DeviceChoiceStatus.PLAYING_THERE, choices[1].status)
        assertEquals(DeviceChoiceStatus.PAIRED, choices[0].status)
    }

    @Test
    fun `paired peers sort before unpaired ones, then by name`() {
        val choices =
            deviceChoices(
                localName = "Bedroom PC",
                discovered =
                    listOf(
                        peer("c", "zebra", paired = false),
                        peer("b", "Beta", paired = true),
                        peer("a", "alpha", paired = true),
                    ),
                pairedButAbsent = emptyList(),
                activeDeviceId = null,
            )

        assertEquals(listOf("Bedroom PC", "alpha", "Beta", "zebra"), choices.map { it.name })
        assertEquals(DeviceChoiceStatus.NOT_PAIRED, choices.last().status)
    }

    @Test
    fun `a paired device that is not advertising is shown offline and cannot be tapped`() {
        val choices =
            deviceChoices(
                localName = "Bedroom PC",
                discovered = emptyList(),
                pairedButAbsent = listOf("gone" to "Living room phone"),
                activeDeviceId = null,
            )

        val offline = choices.single { it.deviceId == "gone" }
        assertEquals(DeviceChoiceStatus.OFFLINE, offline.status)
        assertFalse(offline.selectable)
    }

    @Test
    fun `a visible peer is not repeated from the offline list`() {
        val choices =
            deviceChoices(
                localName = "Bedroom PC",
                discovered = listOf(peer("phone", "Pixel")),
                pairedButAbsent = listOf("phone" to "Pixel"),
                activeDeviceId = null,
            )

        assertEquals(1, choices.count { it.deviceId == "phone" })
    }

    @Test
    fun `the indicator names the device a click will play on`() {
        assertEquals("Playing on Pixel", playOnIndicator(true, "Pixel", hasKnownDevices = true))
        assertEquals(
            "an unnamed active peer still reads as a destination",
            "Playing on another device",
            playOnIndicator(true, null, hasKnownDevices = true),
        )
        assertEquals("Playing here", playOnIndicator(false, null, hasKnownDevices = true))
    }

    @Test
    fun `with no devices known the chip stays an offer`() {
        assertEquals("Play on", playOnIndicator(false, null, hasKnownDevices = false))
        assertEquals(
            "a remote session implies a device, so the name wins over the fallback",
            "Playing on Pixel",
            playOnIndicator(true, "Pixel", hasKnownDevices = false),
        )
    }
}
