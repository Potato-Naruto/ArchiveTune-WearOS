/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import java.io.File

/**
 * Finds an installed Chromium browser to host the Google sign-in window.
 *
 * The app deliberately does not bundle a browser engine: the only thing it needs from one is a page
 * the user can log in to, plus a localhost DevTools endpoint to read the resulting cookies from.
 * Any Edge or Chrome install already provides both.
 *
 * Edge ships in two layouts and has changed once already: the historical
 * `Microsoft\Edge\Application\msedge.exe` and the newer `Microsoft\EdgeCore\<version>\msedge.exe`.
 * Both are probed, with the versioned layout ranked highest-first so an updated browser is picked
 * over a stale sibling directory. A missing candidate is simply skipped; [locate] never throws.
 */
internal class BrowserLocator(
    private val candidates: List<File>,
) {
    /** The first candidate that exists on disk, or null when no Chromium browser is installed. */
    fun locate(): File? = candidates.firstOrNull { it.isFile }

    companion object {
        fun forThisMachine(
            env: Map<String, String> = System.getenv(),
            defaultBrowser: File? = DefaultBrowser.executable(),
        ): BrowserLocator = BrowserLocator(windowsCandidates(env, defaultBrowser))

        /**
         * Every install path worth trying, most preferred first.
         *
         * The environment is a parameter rather than read inline so the ordering can be tested
         * against a temporary directory tree instead of the build agent's own browsers.
         */
        internal fun windowsCandidates(
            env: Map<String, String>,
            defaultBrowser: File? = null,
        ): List<File> {
            val roots =
                listOfNotNull(
                    env["ProgramFiles(x86)"],
                    env["ProgramFiles"],
                    env["LOCALAPPDATA"],
                ).filter { it.isNotBlank() }.distinct()
            val probed =
                roots.flatMap { root ->
                    val base = File(root)
                    // `File` normalises the separators, so these stay readable and remain correct
                    // on a non-Windows JVM (where `:desktop` still compiles and its tests run).
                    edgeCoreCandidates(File(base, "Microsoft/EdgeCore")) +
                        listOf(File(base, "Microsoft/Edge/Application/msedge.exe")) +
                        listOf(File(base, "Google/Chrome/Application/chrome.exe"))
                }
            // The browser the user already browses with comes first: it is the one they expect a
            // sign-in to open, and a stock browser profile is what Google's sign-in accepts.
            val preferred = listOfNotNull(defaultBrowser?.takeIf(::isChromium))
            return (preferred + probed).distinctBy { it.absolutePath.lowercase() }
        }

        /** Whether this executable can host the capture, i.e. speaks the DevTools protocol. */
        internal fun isChromium(file: File): Boolean =
            file.nameWithoutExtension.lowercase() in CHROMIUM_EXECUTABLES

        private val CHROMIUM_EXECUTABLES =
            setOf("msedge", "chrome", "brave", "vivaldi", "opera", "chromium")

        /** `EdgeCore\<version>\msedge.exe`, newest version first. */
        internal fun edgeCoreCandidates(root: File): List<File> =
            root
                .listFiles { file -> file.isDirectory && VERSION_DIRECTORY.matches(file.name) }
                .orEmpty()
                .sortedWith { a, b -> compareVersions(b.name, a.name) }
                .map { File(it, "msedge.exe") }

        /** Component-wise numeric comparison, so `153.0.4234.32` beats `121.0.2.0`. */
        private fun compareVersions(a: String, b: String): Int {
            val left = versionKey(a)
            val right = versionKey(b)
            for (index in 0 until maxOf(left.size, right.size)) {
                val result = (left.getOrNull(index) ?: 0).compareTo(right.getOrNull(index) ?: 0)
                if (result != 0) return result
            }
            return 0
        }

        private fun versionKey(name: String): List<Int> = name.split('.').map { it.toIntOrNull() ?: 0 }

        private val VERSION_DIRECTORY = Regex("""\d+(\.\d+)*""")
    }
}
