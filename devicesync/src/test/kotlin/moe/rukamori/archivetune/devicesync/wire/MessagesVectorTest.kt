/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.wire

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the canonical encoding. The handshake is unreadable to a reviewer, so the vectors
 * are the artifact that makes a wire change obvious in review.
 */
class MessagesVectorTest {
    private data class Vector(
        val name: String,
        val type: String,
        val json: String,
    )

    private fun vectors(): List<Vector> {
        val text =
            checkNotNull(javaClass.getResourceAsStream("/vectors.json")) {
                "vectors.json is missing from the test resources"
            }.bufferedReader().use { it.readText() }
        return deviceJson
            .parseToJsonElement(text)
            .jsonArray
            .map { element ->
                val obj = element.jsonObject
                Vector(
                    name = obj.getValue("name").jsonPrimitive.content,
                    type = obj.getValue("type").jsonPrimitive.content,
                    json = obj.getValue("json").jsonPrimitive.content,
                )
            }
    }

    private fun typeOf(message: DeviceMessage): String =
        when (message) {
            is Hello -> TYPE_HELLO
            is Challenge -> TYPE_CHALLENGE
            is Auth -> TYPE_AUTH
            is Approve -> TYPE_APPROVE
            is State -> TYPE_STATE
            is Cmd -> TYPE_CMD
            is Transfer -> TYPE_TRANSFER
            is Bye -> TYPE_BYE
            is ErrorMessage -> TYPE_ERROR
        }

    @Test
    fun `every vector decodes to the expected type`() {
        val vectors = vectors()
        assertTrue("vectors.json must not be empty", vectors.isNotEmpty())
        vectors.forEach { vector ->
            assertEquals(vector.name, vector.type, typeOf(MessageCodec.decode(vector.json)))
        }
    }

    @Test
    fun `every vector re-encodes byte identically`() {
        vectors().forEach { vector ->
            assertEquals(vector.name, vector.json, MessageCodec.encode(MessageCodec.decode(vector.json)))
        }
    }

    @Test
    fun `vectors cover every message type`() {
        assertEquals(
            "a new message type needs a vector and this list updated",
            setOf(
                TYPE_HELLO,
                TYPE_CHALLENGE,
                TYPE_AUTH,
                TYPE_APPROVE,
                TYPE_STATE,
                TYPE_CMD,
                TYPE_TRANSFER,
                TYPE_BYE,
                TYPE_ERROR,
            ),
            vectors().map { it.type }.toSet(),
        )
    }

    @Test(expected = UnknownMessageTypeException::class)
    fun `unknown type is rejected`() {
        MessageCodec.decode("""{"v":1,"type":"teleport","x":1}""")
    }

    @Test(expected = UnsupportedProtocolVersionException::class)
    fun `future version is rejected`() {
        MessageCodec.decode("""{"v":2,"type":"bye","reason":"x"}""")
    }

    @Test(expected = UnsupportedProtocolVersionException::class)
    fun `missing version is rejected`() {
        MessageCodec.decode("""{"type":"bye","reason":"x"}""")
    }
}
