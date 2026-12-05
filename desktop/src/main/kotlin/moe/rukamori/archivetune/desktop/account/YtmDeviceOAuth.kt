/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * YouTube sign-in over the OAuth2 **device-code** flow, the same flow the phone uses in
 * `YouTubeOAuthRepository`.
 *
 * That flow is the right one for a desktop player: it needs no embedded browser, no redirect
 * listener and no local HTTPS certificate. The app shows a short code, the user types it on any
 * device that can reach Google, and the app polls until the grant exists. The token it produces is
 * a normal YouTube-scoped OAuth token, so signing in here gives the desktop the same account — and
 * therefore the same YouTube Music playlists — the phone sees.
 *
 * Ported from the Android implementation with the DataStore replaced by [DesktopAccountStore]; the
 * OAuth client is the public YouTube VR client every open-source YouTube client uses, and is not a
 * secret.
 */
class YtmDeviceOAuth(
    private val store: DesktopAccountStore,
    private val client: OkHttpClient = defaultClient(),
) {
    /** What the user has to be shown: type [userCode] at [verificationUrl]. */
    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verificationUrl: String,
        val intervalSeconds: Int,
        val expiresInSeconds: Int,
    )

    sealed interface PollResult {
        data object Pending : PollResult
        data class Success(val session: StoredSession) : PollResult
        data class Failed(val reason: String) : PollResult
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun post(url: String, form: FormBody): Map<String, String>? =
        runCatching {
            client.newCall(Request.Builder().url(url).post(form).build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                json.parseToJsonElement(body).jsonObject.mapValues { it.value.jsonPrimitive.content }
            }
        }.getOrNull()

    /** Step 1: ask Google for a device/user code pair. Null when the request fails. */
    suspend fun requestDeviceCode(): DeviceCode? =
        withContext(Dispatchers.IO) {
            val form =
                FormBody
                    .Builder()
                    .add("client_id", CLIENT_ID)
                    .add("scope", SCOPE)
                    .add("device_id", UUID.randomUUID().toString())
                    .add("device_model", "ytlr::")
                    .build()
            val json = post(DEVICE_CODE_URL, form) ?: return@withContext null
            val deviceCode = json["device_code"]?.takeIf { it.isNotBlank() } ?: return@withContext null
            val userCode = json["user_code"]?.takeIf { it.isNotBlank() } ?: return@withContext null
            DeviceCode(
                deviceCode = deviceCode,
                userCode = userCode,
                verificationUrl =
                    json["verification_url"]?.takeIf { it.isNotBlank() } ?: "https://www.google.com/device",
                intervalSeconds = (json["interval"]?.toIntOrNull() ?: 5).coerceAtLeast(1),
                expiresInSeconds = json["expires_in"]?.toIntOrNull() ?: 1800,
            )
        }

    /**
     * Step 2: poll until the user finishes (or the code expires). Honours the server's `interval`
     * rather than a fixed delay — polling faster earns `slow_down` and then a hard failure.
     * Persists the session on success.
     */
    suspend fun pollForToken(code: DeviceCode): PollResult =
        withContext(Dispatchers.IO) {
            val deadline = System.currentTimeMillis() + code.expiresInSeconds * 1000L
            var interval = code.intervalSeconds * 1000L
            while (System.currentTimeMillis() < deadline) {
                delay(interval)
                val form =
                    FormBody
                        .Builder()
                        .add("client_id", CLIENT_ID)
                        .add("client_secret", CLIENT_SECRET)
                        .add("code", code.deviceCode)
                        .add("grant_type", GRANT_TYPE_DEVICE)
                        .build()
                val json = post(TOKEN_URL, form) ?: return@withContext PollResult.Failed("network")
                when (val error = json["error"].orEmpty()) {
                    "" -> {
                        val access = json["access_token"]?.takeIf { it.isNotBlank() }
                            ?: return@withContext PollResult.Failed("no access token")
                        val session =
                            persist(
                                accessToken = access,
                                refreshToken = json["refresh_token"]?.takeIf { it.isNotBlank() },
                                expiresInSeconds = (json["expires_in"]?.toIntOrNull() ?: 3600),
                            )
                        return@withContext PollResult.Success(session)
                    }
                    // The user has not finished yet; keep waiting.
                    "authorization_pending" -> Unit
                    // Explicitly asked to back off. Ignoring this escalates to access_denied.
                    "slow_down" -> interval += 5_000L
                    else -> return@withContext PollResult.Failed(error)
                }
            }
            PollResult.Failed("expired")
        }

    /**
     * Returns a valid access token, refreshing when it is near expiry. Null when no session exists
     * or the refresh was rejected — a rejected refresh means the grant was revoked, so the stored
     * session is cleared rather than left to fail on every request.
     */
    suspend fun validAccessToken(): String? =
        withContext(Dispatchers.IO) {
            val session = store.loadSession()
            if (session.accessToken.isNotBlank() && session.expiresAt - REFRESH_SKEW_MS > System.currentTimeMillis()) {
                return@withContext session.accessToken
            }
            if (session.refreshToken.isBlank()) return@withContext null

            val form =
                FormBody
                    .Builder()
                    .add("client_id", CLIENT_ID)
                    .add("client_secret", CLIENT_SECRET)
                    .add("refresh_token", session.refreshToken)
                    .add("grant_type", "refresh_token")
                    .build()
            val json = post(TOKEN_URL, form)
            val access = json?.get("access_token")?.takeIf { it.isNotBlank() }
            if (access == null) {
                store.clearSession()
                return@withContext null
            }
            persist(
                accessToken = access,
                // Google usually omits a new refresh token here; keep the existing one.
                refreshToken = json["refresh_token"]?.takeIf { it.isNotBlank() },
                expiresInSeconds = (json["expires_in"]?.toIntOrNull() ?: 3600),
            )
            access
        }

    /** Stores the display name/email once the token has been verified against the account. */
    @Synchronized
    fun recordAccount(
        name: String,
        email: String,
        handle: String,
    ) {
        val current = store.loadSession()
        store.saveSession(current.copy(accountName = name, accountEmail = email, accountHandle = handle))
    }

    /** Signs out: revokes the grant server-side (best effort) and drops the local session. */
    suspend fun signOut() {
        withContext(Dispatchers.IO) {
            val refresh = store.loadSession().refreshToken
            if (refresh.isNotBlank()) {
                post(REVOKE_URL, FormBody.Builder().add("token", refresh).build())
            }
            store.clearSession()
        }
    }

    private fun persist(
        accessToken: String,
        refreshToken: String?,
        expiresInSeconds: Int,
    ): StoredSession {
        val current = store.loadSession()
        val updated =
            current.copy(
                accessToken = accessToken,
                refreshToken = refreshToken ?: current.refreshToken,
                expiresAt = System.currentTimeMillis() + expiresInSeconds * 1000L,
            )
        store.saveSession(updated)
        return updated
    }

    companion object {
        // The public YouTube VR (Oculus) OAuth client. Public by construction — a device-flow
        // client cannot keep a secret on the device — and the same pair every open-source YouTube
        // client uses. If Google rotates it this path stops working.
        private const val CLIENT_ID = "861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com"
        private const val CLIENT_SECRET = "SboVhoG9s0rNafixCSGGKXAT"
        private const val SCOPE = "https://www.googleapis.com/auth/youtube"
        private const val GRANT_TYPE_DEVICE = "http://oauth.net/grant_type/device/1.0"

        private const val DEVICE_CODE_URL = "https://www.youtube.com/o/oauth2/device/code"
        private const val TOKEN_URL = "https://www.youtube.com/o/oauth2/token"
        private const val REVOKE_URL = "https://oauth2.googleapis.com/revoke"

        /** Refresh this far before actual expiry, so a request never races the deadline. */
        private const val REFRESH_SKEW_MS = 5 * 60 * 1000L

        private fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
    }
}
