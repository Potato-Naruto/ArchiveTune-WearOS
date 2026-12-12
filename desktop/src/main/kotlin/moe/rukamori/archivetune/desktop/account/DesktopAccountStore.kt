/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The signed-in YouTube Music session, as it is persisted between runs.
 *
 * Two credentials can exist, and they do different jobs:
 *  - [cookie] is the WebView-style YouTube Music session. It is the only one `WEB_REMIX` accepts,
 *    so it is what unlocks the account's library and playlists.
 *  - [refreshToken] is the OAuth device-code grant, which authenticates playback.
 *
 * A user may sign in with either; when both exist the cookie takes precedence for library calls.
 */
@Serializable
data class StoredSession(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("refresh_token") val refreshToken: String = "",
    @SerialName("expires_at") val expiresAt: Long = 0L,
    @SerialName("cookie") val cookie: String = "",
    @SerialName("visitor_data") val visitorData: String = "",
    @SerialName("data_sync_id") val dataSyncId: String = "",
    @SerialName("name") val accountName: String = "",
    @SerialName("email") val accountEmail: String = "",
    @SerialName("handle") val accountHandle: String = "",
) {
    val isSignedIn: Boolean get() = refreshToken.isNotBlank() || cookie.isNotBlank()
}

/**
 * Everything the desktop remembers about how the user likes it.
 *
 * Deliberately small and flat: this is a JSON file a person could read, and a bug that drops one
 * field must not take the others with it. New fields therefore need defaults.
 */
@Serializable
data class DesktopSettings(
    @SerialName("volume") val volume: Int = 80,
    @SerialName("tab") val tab: String = "search",
    @SerialName("dark_theme") val darkTheme: String = "system",
    @SerialName("seed_color") val seedColor: Long = 0xFFED5564,
    @SerialName("compact_rows") val compactRows: Boolean = false,
    @SerialName("lyrics_provider") val lyricsProvider: String = "lrclib",
    // Provider timings and the recording drift apart often enough to need a nudge; the step and
    // limit live in LyricsPane so the pane's buttons and this stored value cannot disagree.
    @SerialName("lyrics_offset_ms") val lyricsOffsetMs: Int = 0,
    @SerialName("romanize_lyrics") val romanizeLyrics: Boolean = false,
    // An OpenAI-compatible endpoint, so OpenRouter, a local server and a direct provider key all
    // live behind the same three fields. Blank endpoint means OpenRouter.
    @SerialName("ai_base_url") val aiBaseUrl: String = "",
    @SerialName("ai_model") val aiModel: String = "",
    @SerialName("ai_api_key") val aiApiKey: String = "",
    @SerialName("swipe_actions_reversed") val swipeActionsReversed: Boolean = false,
    @SerialName("sticker_density") val stickerDensity: String = "subtle",
    @SerialName("sort_library") val librarySort: String = "original",
    @SerialName("sort_library_desc") val librarySortDescending: Boolean = false,
    @SerialName("sort_tracks") val trackSort: String = "original",
    @SerialName("sort_tracks_desc") val trackSortDescending: Boolean = false,
    @SerialName("sort_search") val searchSort: String = "original",
    @SerialName("sort_search_desc") val searchSortDescending: Boolean = false,
    @SerialName("playlist_added_at") val playlistAddedAt: Map<String, Long> = emptyMap(),
)

/**
 * Reads and writes the two JSON documents the desktop owns.
 *
 * Files live under `%APPDATA%/ArchiveTune` on Windows (the location a user expects, and the one a
 * roaming profile follows) and under `~/.archivetune` elsewhere so `:desktop:run` works on any JVM.
 * A corrupt file is treated as absent rather than crashing the player: a bad preferences file must
 * never be the reason music cannot start.
 */
class DesktopAccountStore(
    private val root: File = defaultRoot(),
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    private val sessionFile: File get() = File(root, "session.json")
    private val settingsFile: File get() = File(root, "settings.json")

    @Synchronized
    fun loadSession(): StoredSession =
        runCatching {
            if (!sessionFile.isFile) return@runCatching StoredSession()
            json.decodeFromString<StoredSession>(sessionFile.readText())
        }.getOrElse { StoredSession() }

    @Synchronized
    fun saveSession(session: StoredSession) {
        writeAtomically(sessionFile, json.encodeToString(StoredSession.serializer(), session))
    }

    @Synchronized
    fun clearSession() {
        runCatching { sessionFile.delete() }
    }

    @Synchronized
    fun loadSettings(): DesktopSettings =
        runCatching {
            if (!settingsFile.isFile) return@runCatching DesktopSettings()
            json.decodeFromString<DesktopSettings>(settingsFile.readText())
        }.getOrElse { DesktopSettings() }

    @Synchronized
    fun saveSettings(settings: DesktopSettings) {
        writeAtomically(settingsFile, json.encodeToString(DesktopSettings.serializer(), settings))
    }

    /** Write-then-rename so a crash mid-write cannot leave a half file the next start misreads. */
    private fun writeAtomically(target: File, content: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(content)
            if (!temp.renameTo(target)) {
                // renameTo is atomic on the same volume on Windows only when the target is absent;
                // falling back to a copy keeps the update working rather than losing the write.
                target.writeText(content)
                temp.delete()
            }
        }
    }

    companion object {
        fun defaultRoot(): File {
            val appData = System.getenv("APPDATA")
            return if (!appData.isNullOrBlank()) {
                File(appData, "ArchiveTune")
            } else {
                File(System.getProperty("user.home"), ".archivetune")
            }
        }
    }
}
