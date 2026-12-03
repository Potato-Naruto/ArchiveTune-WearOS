/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.identity

import moe.rukamori.archivetune.devicesync.wire.WireBase64
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private const val GROUP_TAG_DOMAIN = "archivetune-group-v1"
private const val GROUP_TAG_BYTES = 12

/**
 * Derives the "same account" tag.
 *
 * Two devices signed into one account hold **different** cookies (SAPISID rotates, and
 * dataSyncId/visitorData are minted per device), so the cookie set cannot be a shared secret.
 * The channel id would be shared but is public, and the account menu does not even expose it:
 * `AccountInfo` carries name, email, handle and photo only. So [accountKey] is the account
 * handle when present and the email otherwise — any stable, account-scoped string that both
 * devices derive identically will do.
 *
 * The tag only *identifies* a group: it is unlinkable without already knowing [accountKey], and
 * it authenticates nothing. Trust is established by the pairing code in [PairingCode].
 */
fun groupTag(accountKey: String): String {
    require(accountKey.isNotBlank()) { "accountKey must not be blank" }
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(GROUP_TAG_DOMAIN.toByteArray(StandardCharsets.UTF_8))
    digest.update(accountKey.toByteArray(StandardCharsets.UTF_8))
    return WireBase64.encode(digest.digest().copyOf(GROUP_TAG_BYTES))
}

/** Constant-time comparison; a tag leak lets an attacker enumerate your devices. */
fun matchesGroupTag(
    first: String,
    second: String,
): Boolean =
    MessageDigest.isEqual(
        first.toByteArray(StandardCharsets.UTF_8),
        second.toByteArray(StandardCharsets.UTF_8),
    )
