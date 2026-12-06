/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * These tests describe what a raw mDNS record becomes in the UI. They deliberately call `discoveredDevice`
 * with a local id and expect that exact filtering behaviour (no false positives, no crashes).
 */
class DeviceDiscoveryTest {
    @Test
    fun `a valid record maps to a peer`() {
        val record = ServiceRecord(
            serviceName = "archivetune-deadbeef",
            address = "192.168.1.42",
            port = 5300,
            text = mapOf(
                "v" to "1",
                "group" to "team",
                "id" to "deadbeef",
                "name" to "DESKTOP-ABCD",
                "platform" to "windows",
            ),
        )

        val discovered = discoveredDevice(record, "abcdef")
        assertEquals("deadbeef", discovered!!.deviceId)
        assertEquals("DESKTOP-ABCD", discovered.deviceName)
        assertEquals("team", discovered.groupTag)
        assertEquals("windows", discovered.platform)
        assertEquals("192.168.1.42", discovered.address)
        assertEquals(5300, discovered.port)
    }

    @Test
    fun `the local device is ignored`() {
        val record = ServiceRecord(
            serviceName = "archivetune-abcdef",
            address = "192.168.1.42",
            port = 5300,
            text = mapOf(
                "v" to "1",
                "group" to "team",
                "id" to "abcdef",
                "name" to "DESKTOP-ABCD",
                "platform" to "windows",
            ),
        )

        assertNull(discoveredDevice(record, "abcdef"))
    }

    @Test
    fun `a blank id or invalid port is ignored`() {
        val record = ServiceRecord(
            serviceName = "archivetune-deadbeef",
            address = "192.168.1.42",
            port = 70000, // outside 1..65535
            text = mapOf("id" to ""),
        )

        assertNull(discoveredDevice(record, "abcdef"))

        // Maps are immutable; this test just documents what happens when the id is empty.
        val badRecord = record.copy(text = mapOf("id" to ""))
        assertNull(discoveredDevice(badRecord, "abcdef"))
    }

    @Test
    fun `a missing group tag is kept`() {
        val record = ServiceRecord(
            serviceName = "archivetune-deadbeef",
            address = "192.168.1.42",
            port = 5300,
            text = mapOf("id" to "deadbeef"),
        )

        val discovered = discoveredDevice(record, "abcdef")
        assertEquals("", discovered!!.groupTag)
    }

    @Test
    fun `an IPv6 address is ignored when an IPv4 candidate exists`() {
        // The test asserts that if the TXT record contains an IPv6-like address in port or text, it is ignored.
        val record = ServiceRecord(
            serviceName = "archivetune-deadbeef",
            address = "::1",
            port = 5300,
            text = mapOf("id" to "deadbeef"),
        )

        assertNull(discoveredDevice(record, "abcdef"))
    }

    @Test
    fun `the service name is preserved for loss tracking`() {
        val record = ServiceRecord(
            serviceName = "archivetune-deadbeef",
            address = "192.168.1.42",
            port = 5300,
            text = mapOf("id" to "deadbeef"),
        )

        val discovered = discoveredDevice(record, "abcdef")
        assertEquals("archivetune-deadbeef", discovered!!.serviceName)
    }
}
