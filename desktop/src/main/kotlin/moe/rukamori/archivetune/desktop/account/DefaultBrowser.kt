/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The browser the user actually browses with, read from the Windows URL association.
 *
 * The sign-in opens a browser the user already trusts, in the browser they chose, rather than
 * always Edge. That matters for more than politeness: a browser the machine genuinely uses looks
 * ordinary to Google, which is the whole point of the window.
 *
 * Resolution goes `https` URL association → ProgId → the shell `open` command, so Brave, Vivaldi
 * and Opera work without a list of install locations. Everything is best-effort: any failure falls
 * back to probing for Edge/Chrome, and a non-Chromium default (Firefox) is filtered out by the
 * caller because it cannot be driven over the DevTools protocol.
 */
internal object DefaultBrowser {
    fun executable(): File? =
        runCatching {
            val progId = registryValue(USER_CHOICE_KEY, "ProgId") ?: return@runCatching null
            val command = registryValue("HKCR\\$progId\\shell\\open\\command", name = null) ?: return@runCatching null
            executableFromCommandLine(command)?.takeIf { it.isFile }
        }.getOrNull()

    /** Reads one value from `reg.exe`; null when the key, value or tool is unavailable. */
    private fun registryValue(key: String, name: String?): String? {
        val command =
            buildList {
                add(regExe())
                add("query")
                add(key)
                if (name != null) {
                    add("/v")
                    add(name)
                }
            }
        val process =
            runCatching { ProcessBuilder(command).redirectErrorStream(true).start() }.getOrNull()
                ?: return null
        val output = runCatching { process.inputStream.bufferedReader().use { it.readText() } }.getOrNull().orEmpty()
        if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly()
        return output.lineSequence().firstNotNullOfOrNull { line ->
            val type =
                when {
                    line.contains("REG_EXPAND_SZ") -> "REG_EXPAND_SZ"
                    line.contains("REG_SZ") -> "REG_SZ"
                    else -> null
                } ?: return@firstNotNullOfOrNull null
            line.substringAfter(type).trim().takeIf { it.isNotBlank() }
        }
    }

    private const val USER_CHOICE_KEY =
        "HKCU\\Software\\Microsoft\\Windows\\Shell\\Associations\\UrlAssociations\\https\\UserChoice"

    /**
     * `reg.exe` by absolute path.
     *
     * A packaged image's environment is not guaranteed to include `System32` on `PATH`, and a
     * missing tool here would silently drop the preference for the user's own browser. Falling back
     * to the bare name still works when the directory cannot be read.
     */
    private fun regExe(): String {
        val systemRoot = System.getenv("SystemRoot") ?: System.getenv("WINDIR") ?: "C:\\Windows"
        val absolute = File(systemRoot, "System32/reg.exe")
        return if (absolute.isFile) absolute.absolutePath else "reg.exe"
    }
}

/**
 * Pulls the executable out of a shell `open` command line.
 *
 * The value looks like `"C:\Program Files\...\msedge.exe" --single-argument %1`; the path is
 * quoted only when it contains spaces, so both forms are handled.
 */
internal fun executableFromCommandLine(commandLine: String): File? {
    val trimmed = commandLine.trim()
    if (trimmed.isEmpty()) return null
    val path =
        if (trimmed.startsWith("\"")) {
            trimmed.substringAfter('"').substringBefore('"')
        } else {
            trimmed.substringBefore(' ')
        }
    return path.trim().takeIf { it.isNotEmpty() }?.let(::File)
}
