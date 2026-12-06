/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Signs in by letting the user log in to Google in a normal browser window, then reading the
 * resulting YouTube Music session over the browser's own DevTools protocol.
 *
 * This exists because of an asymmetry in YouTube's API: the OAuth device-code flow is a real Google
 * login and authenticates playback, but the library and playlist endpoints (`WEB_REMIX`) accept only
 * the web session cookie. A cookie-free login therefore cannot show playlists, and asking a user to
 * open developer tools and copy a request header is not a sign-in experience.
 *
 * The browser is launched with a **disposable profile** under `%LOCALAPPDATA%`, so this never reads
 * the user's real browser profile, their other Google sessions, or their settings. The profile is
 * deleted when the capture ends; the sweep covers a delete that a locked file prevented.
 *
 * The browser chosen is the user's default one when it is Chromium-based (Edge, Chrome, Brave,
 * Vivaldi, Opera), falling back to a probed install. It is launched with the automation marker
 * suppressed, because a DevTools-enabled browser otherwise reports `navigator.webdriver = true` and
 * Google's sign-in refuses it with "This browser or app may not be secure".
 *
 * The credential this returns is still the web session cookie — there is no other credential the
 * library endpoint accepts. What changes is only how it is obtained and that it is remembered.
 */
class BrowserLogin internal constructor(
    private val locateBrowser: () -> File?,
    private val profileRoot: File,
    private val client: OkHttpClient,
) {
    constructor() : this(
        // Resolved when the window opens rather than at startup: it reads the registry, and the
        // account screen is created long before anyone asks to sign in.
        locateBrowser = { BrowserLocator.forThisMachine().locate() },
        profileRoot = File(systemLocalAppData(), "ArchiveTune"),
        client = defaultClient(),
    )

    sealed interface Result {
        /** A validated `name=value; ...` YouTube Music cookie header. */
        data class Success(val cookie: String) : Result

        data class Failure(val reason: Reason) : Result
    }

    enum class Reason {
        /** No Edge or Chrome installation could be found. */
        NoBrowser,

        /** The user (or the browser) closed the window before signing in. */
        Closed,

        /** The window stayed open past the deadline without producing a usable session. */
        Timeout,

        /** The window was open but never held any YouTube cookie at all. */
        NoCookie,
    }

    /**
     * Runs the whole flow and returns the captured cookie.
     *
     * Cancellation is the "Cancel" button: the `finally` block kills the browser and removes the
     * profile, so a cancelled job never leaves a signed-in browser running in the background.
     */
    suspend fun capture(): Result =
        withContext(Dispatchers.IO) {
            val browser = locateBrowser() ?: return@withContext Result.Failure(Reason.NoBrowser)
            sweepStaleProfiles()
            val profile = File(profileRoot, "login-" + UUID.randomUUID()).apply { mkdirs() }
            var process: Process? = null
            var session: CdpSession? = null
            try {
                process = launchBrowser(browser, profile)
                val port = awaitDevToolsPort(profile, process)
                val target = awaitPageTarget(port, process)
                session = CdpSession.open(client, target) ?: throw Abort(if (process.isAlive) Reason.Timeout else Reason.Closed)
                awaitLoginCookies(session, process)
            } catch (abort: Abort) {
                Result.Failure(abort.reason)
            } finally {
                session?.close()
                process?.let(::killTree)
                runCatching { profile.deleteRecursively() }
            }
        }

    private fun launchBrowser(browser: File, profile: File): Process =
        ProcessBuilder(
            browser.absolutePath,
            "--user-data-dir=${profile.absolutePath}",
            "--remote-debugging-port=0",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-features=Translate",
            // Chromium reports `navigator.webdriver = true` to any page whenever this browser is
            // launched with a DevTools endpoint. Google's sign-in reads exactly that flag and
            // refuses with "This browser or app may not be secure", which makes the whole flow
            // dead on arrival. The window is a real browser driven by its own user, so hiding the
            // automation marker restores the truth rather than spoofing anything.
            "--disable-blink-features=AutomationControlled",
            googleLoginUrl(),
        )
            // The browser writes diagnostics continuously. Discarding rather than piping them keeps
            // a full pipe buffer from blocking the process this code is waiting on.
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()

    /** Reads the port Chrome picked for its DevTools endpoint (`--remote-debugging-port=0`). */
    private suspend fun awaitDevToolsPort(profile: File, process: Process): Int {
        val portFile = File(profile, "DevToolsActivePort")
        val deadline = System.currentTimeMillis() + PORT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (portFile.isFile) {
                val port = runCatching { portFile.readLines().firstOrNull()?.trim()?.toInt() }.getOrNull()
                if (port != null && port > 0) return port
            }
            if (!process.isAlive) throw Abort(Reason.Closed)
            delay(POLL_MS)
        }
        throw Abort(Reason.Timeout)
    }

    /**
     * Picks a page target. Cookies are browser-wide, so the tab does not matter; a real web page is
     * preferred only because internal pages (`edge://…`) come and go while a capture is running.
     */
    private suspend fun awaitPageTarget(port: Int, process: Process): String {
        val deadline = System.currentTimeMillis() + TARGET_TIMEOUT_MS
        val listUrl = "http://127.0.0.1:$port/json/list"
        while (System.currentTimeMillis() < deadline) {
            val target =
                runCatching {
                    client.newCall(Request.Builder().url(listUrl).build()).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (body.isBlank()) return@use null
                        val pages =
                            Json
                                .parseToJsonElement(body)
                                .jsonArray
                                .mapNotNull { it as? JsonObject }
                                .filter { it["type"]?.jsonPrimitive?.contentOrNull == "page" }
                        val chosen =
                            pages.firstOrNull {
                                it["url"]?.jsonPrimitive?.contentOrNull?.startsWith("http") == true
                            } ?: pages.firstOrNull()
                        chosen?.get("webSocketDebuggerUrl")?.jsonPrimitive?.contentOrNull
                    }
                }.getOrNull()
            if (!target.isNullOrBlank()) return target
            if (!process.isAlive) throw Abort(Reason.Closed)
            delay(POLL_MS)
        }
        throw Abort(Reason.Timeout)
    }

    /**
     * Polls the browser's cookie jar until it holds a usable YouTube session.
     *
     * Polling rather than waiting for a navigation is deliberate: Google's login can end on an
     * interstitial, a consent page or a challenge, and none of those are distinguishable from a
     * finished login by URL alone. The credential itself is the only reliable signal.
     */
    private suspend fun awaitLoginCookies(session: CdpSession, process: Process): Result {
        val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
        var sawAnyCookie = false
        while (System.currentTimeMillis() < deadline) {
            val response = session.cookies(COOKIE_URLS)
            if (response != null) {
                val header = cookieHeaderFrom(response)
                if (header != null) {
                    sawAnyCookie = true
                    if (hasYouTubeLoginCookie(header)) return Result.Success(header)
                }
            }
            if (!process.isAlive) throw Abort(Reason.Closed)
            delay(COOKIE_POLL_MS)
        }
        throw Abort(if (sawAnyCookie) Reason.Timeout else Reason.NoCookie)
    }

    private fun sweepStaleProfiles() {
        val cutoff = System.currentTimeMillis() - STALE_PROFILE_MS
        profileRoot
            .listFiles { file -> file.isDirectory && file.name.startsWith(PROFILE_PREFIX) }
            ?.filter { it.lastModified() < cutoff }
            ?.forEach { runCatching { it.deleteRecursively() } }
    }

    private fun killTree(process: Process) {
        runCatching {
            process.toHandle().descendants().use { children -> children.forEach { it.destroyForcibly() } }
        }
        runCatching { process.destroyForcibly() }
        runCatching { process.waitFor(5, TimeUnit.SECONDS) }
    }

    /** Unwinds [capture] to a typed failure; not a `CancellationException`, which must propagate. */
    private class Abort(val reason: Reason) : Exception(null, null, false, false)

    private companion object {
        const val PROFILE_PREFIX = "login-"

        val COOKIE_URLS =
            listOf(
                "https://music.youtube.com",
                "https://www.youtube.com",
                "https://youtube.com",
            )

        const val PORT_TIMEOUT_MS = 20_000L
        const val TARGET_TIMEOUT_MS = 30_000L
        const val LOGIN_TIMEOUT_MS = 5 * 60_000L
        const val POLL_MS = 250L
        const val COOKIE_POLL_MS = 1_500L
        const val STALE_PROFILE_MS = 24 * 60 * 60_000L

        fun systemLocalAppData(): String =
            System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: System.getProperty("java.io.tmpdir")

        fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                // A DevTools WebSocket is long-lived and silent between polls; a read timeout would
                // kill it, and a ping keeps a proxy from dropping it instead.
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
    }
}

/**
 * A single DevTools WebSocket with request/response correlation.
 *
 * DevTools replies are asynchronous frames tagged with the request `id`, so a blocking
 * "send and read the next frame" helper would hand back whatever happened to arrive first. Each
 * request therefore parks a deferred in [pending] and the listener completes the matching one.
 */
internal class CdpSession private constructor(
    private val socket: WebSocket,
    private val pending: ConcurrentHashMap<Long, CompletableDeferred<String>>,
    private val nextId: AtomicLong,
) {
    /** Raw `Network.getCookies` reply for [urls], or null if the browser did not answer. */
    suspend fun cookies(urls: List<String>): String? =
        request(
            method = "Network.getCookies",
            params =
                buildJsonObject {
                    put("urls", JsonArray(urls.map { JsonPrimitive(it) }))
                },
        )

    private suspend fun request(method: String, params: JsonObject): String? {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<String>()
        pending[id] = reply
        val payload =
            buildJsonObject {
                put("id", id)
                put("method", method)
                put("params", params)
            }
        return try {
            if (!socket.send(payload.toString())) return null
            withTimeoutOrNull(REQUEST_TIMEOUT_MS) { reply.await() }
        } finally {
            pending.remove(id)
        }
    }

    fun close() {
        runCatching { socket.close(1000, "done") }
    }

    companion object {
        suspend fun open(client: OkHttpClient, webSocketUrl: String): CdpSession? {
            val pending = ConcurrentHashMap<Long, CompletableDeferred<String>>()
            val nextId = AtomicLong(1)
            val opened = CompletableDeferred<WebSocket>()
            val listener =
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        opened.complete(webSocket)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val id =
                            runCatching {
                                Json.parseToJsonElement(text).jsonObject["id"]?.jsonPrimitive?.longOrNull
                            }.getOrNull() ?: return
                        pending.remove(id)?.complete(text)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        opened.completeExceptionally(t)
                        pending.values.forEach { it.cancel() }
                    }
                }
            val socket = client.newWebSocket(Request.Builder().url(webSocketUrl).build(), listener)
            val ready = withTimeoutOrNull(OPEN_TIMEOUT_MS) { runCatching { opened.await() }.getOrNull() }
            if (ready == null) {
                socket.cancel()
                return null
            }
            return CdpSession(socket, pending, nextId)
        }

        private const val OPEN_TIMEOUT_MS = 10_000L
        private const val REQUEST_TIMEOUT_MS = 5_000L
    }
}

/**
 * Folds a `Network.getCookies` reply into the single `name=value; ...` header the app already
 * validates and stores.
 *
 * Keyed by name like the phone's `mergeYouTubeCookies`: the response can contain the same cookie
 * for more than one path, and duplicate names in a header are ambiguous to the server.
 */
internal fun cookieHeaderFrom(cdpResponse: String): String? {
    val cookies =
        runCatching {
            Json.parseToJsonElement(cdpResponse).jsonObject["result"]?.jsonObject?.get("cookies")?.jsonArray
        }.getOrNull() ?: return null

    val parts = LinkedHashMap<String, String>()
    cookies.forEach { element ->
        val cookie = runCatching { element.jsonObject }.getOrNull() ?: return@forEach
        val name = cookie["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
        val value = cookie["value"]?.jsonPrimitive?.contentOrNull ?: return@forEach
        parts[name] = value
    }
    return parts.entries.joinToString(separator = "; ") { (name, value) -> "$name=$value" }.takeIf { it.isNotBlank() }
}

/**
 * The account chooser, returning to YouTube Music afterwards.
 *
 * Same destination as the phone's `DEFAULT_LOGIN_URL`; the `continue` value is encoded because an
 * unencoded URL in that parameter is silently truncated at its own `?`.
 */
internal fun googleLoginUrl(continueUrl: String = "https://music.youtube.com"): String =
    "https://accounts.google.com/ServiceLogin?continue=" + URLEncoder.encode(continueUrl, "UTF-8")
