/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.desktop.stream.ResolvedStream
import java.io.File

/**
 * Downloads through yt-dlp, with ffmpeg doing the remux.
 *
 * The built-in path resolves a URL and fetches it directly, which works for playback and worked
 * for downloads until YouTube started answering "server answered 403" for audio URLs fetched with
 * a stale client. yt-dlp keeps up with that, so it is preferred whenever it is installed; the
 * built-in fetch stays as the fallback for machines without the tools.
 */
internal object YtDlp {
    const val MISSING =
        "yt-dlp was not found, so this song could not be downloaded. Install it with " +
            "`winget install yt-dlp` (or put yt-dlp.exe in the ArchiveTune tools folder) and try again."

    /** The yt-dlp executable, or null when none of the places it is looked for has one. */
    fun binary(): String? = locate("yt-dlp")

    /** ffmpeg, which turns whatever yt-dlp fetched into the `.m4a` the tag writer can fill in. */
    fun ffmpeg(): String? = locate("ffmpeg")

    /** True only when both halves are there; a lone yt-dlp cannot produce a taggable file. */
    fun isAvailable(): Boolean = binary() != null && ffmpeg() != null

    private fun locate(name: String): String? {
        System.getenv(envName(name))?.takeIf { it.isNotBlank() }?.let { configured ->
            if (File(configured).isFile) return configured
        }
        val executables = if (WINDOWS) listOf("$name.exe", name) else listOf(name)
        val folders =
            listOf(toolsFolder(), appFolder()).filterNotNull() +
                System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() }.map(::File)
        for (folder in folders) {
            for (executable in executables) {
                val candidate = File(folder, executable)
                if (candidate.isFile) return candidate.absolutePath
            }
        }
        return null
    }

    private fun envName(tool: String): String = "ARCHIVETUNE_${tool.uppercase().replace('-', '_')}"

    /** A per-user folder that survives reinstalling the app, where the tools can be dropped. */
    private fun toolsFolder(): File =
        File(System.getenv("APPDATA") ?: System.getProperty("user.home").orEmpty(), "ArchiveTune/tools")

    /** Beside the launcher, so a portable copy of the tools travels with a portable app. */
    private fun appFolder(): File? =
        System.getProperty("jpackage.app-path")?.let { File(it).parentFile }?.takeIf { it.isDirectory }

    private val WINDOWS = System.getProperty("os.name").orEmpty().lowercase().contains("win")
}

/** The stream the rest of the downloader sees: the watch page, which yt-dlp resolves itself. */
internal fun ytDlpStream(videoId: String): ResolvedStream =
    ResolvedStream(url = sourceUrlFor(videoId), mimeType = "audio/mp4", bitrate = 0, expiresAtMs = null)

/**
 * The yt-dlp invocation for one song.
 *
 * `%(id)s` rather than the title: the file is renamed to `Artist - Title` afterwards anyway, and a
 * video title is full of characters Windows refuses. The format falls back to any audio when no
 * MP4 track exists; `--audio-format m4a` then has ffmpeg convert it rather than saving an untaggable
 * WebM.
 */
internal fun ytDlpCommand(
    executable: String,
    url: String,
    outputTemplate: String,
    ffmpeg: String?,
): List<String> =
    buildList {
        add(executable)
        add("--no-playlist")
        // One line per update, which is what the progress parser below expects.
        add("--newline")
        add("--no-update")
        add("-f")
        add("bestaudio[ext=m4a]/bestaudio")
        add("--extract-audio")
        add("--audio-format")
        add("m4a")
        add("--audio-quality")
        add("0")
        if (ffmpeg != null) {
            add("--ffmpeg-location")
            add(ffmpeg)
        }
        add("-o")
        add(outputTemplate)
        add(url)
    }

/** `[download]  42.3% of ...`, or null for the lines that are not progress. */
internal fun ytDlpProgress(line: String): Float? =
    PROGRESS.find(line)?.groupValues?.get(1)?.toFloatOrNull()?.div(100f)?.coerceIn(0f, 1f)

/**
 * Fetches one song into [into] with yt-dlp.
 *
 * yt-dlp writes the file itself, so it gets a scratch folder of its own and the finished audio is
 * copied to the name the downloader already reserved. The scratch folder is removed either way, so
 * a cancelled download leaves nothing behind but the partial file the downloader deletes.
 */
internal suspend fun fetchWithYtDlp(
    url: String,
    into: File,
    onProgress: (Float) -> Unit,
): Unit =
    withContext(Dispatchers.IO) {
    if (url.isBlank()) error("This song has no YouTube video to download.")
    val ytDlp = YtDlp.binary() ?: error(YtDlp.MISSING)
    val ffmpeg = YtDlp.ffmpeg() ?: error("ffmpeg was not found; yt-dlp needs it to produce a .m4a file.")
    val folder = into.parentFile ?: error("The download folder is not usable.")
    val scratch = File(folder, ".ytdlp-${System.nanoTime()}")
    scratch.mkdirs()
    var reported: String? = null
    try {
        val process =
            ProcessBuilder(ytDlpCommand(ytDlp, url, "${scratch.absolutePath}/%(id)s.%(ext)s", ffmpeg))
                .redirectErrorStream(true)
                .start()
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    currentCoroutineContext().ensureActive()
                    ytDlpProgress(line)?.let(onProgress)
                    if (line.startsWith("ERROR:")) reported = line.removePrefix("ERROR:").trim()
                }
            }
            val exit = process.waitFor()
            if (exit != 0) error(reported ?: "yt-dlp exited with code $exit.")
        } finally {
            process.destroy()
        }

        val produced =
            scratch
                .listFiles()
                .orEmpty()
                .filter { it.isFile && it.extension.equals("m4a", ignoreCase = true) }
                .maxByOrNull { it.length() }
                ?: error(reported ?: "yt-dlp did not produce an audio file.")
        produced.copyTo(into, overwrite = true)
    } finally {
        scratch.deleteRecursively()
    }
}

private val PROGRESS = Regex("""\[download]\s+([\d.]+)%""")
