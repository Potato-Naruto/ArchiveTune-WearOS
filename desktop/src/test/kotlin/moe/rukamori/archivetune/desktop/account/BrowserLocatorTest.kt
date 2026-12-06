/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Edge has already moved its executable once, from `Edge\Application` to `EdgeCore\<version>`, and
 * the registry entry on this machine still points at the old path. These tests pin the probe order
 * so a future layout change is a one-line fix rather than a sign-in button that does nothing.
 */
class BrowserLocatorTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the newest edge core version is preferred`() {
        val edgeCore = folder.newFolder("Microsoft", "EdgeCore")
        listOf("120.0.1.0", "153.0.4234.32", "121.0.2.0").forEach { version ->
            File(File(edgeCore, version), "msedge.exe").apply {
                parentFile.mkdirs()
                writeText("stub")
            }
        }

        val candidates = BrowserLocator.windowsCandidates(mapOf("ProgramFiles" to folder.root.absolutePath))

        assertEquals(File(File(edgeCore, "153.0.4234.32"), "msedge.exe"), candidates.first())
    }

    @Test
    fun `non-version directories beside EdgeCore are ignored`() {
        val edgeCore = folder.newFolder("Microsoft", "EdgeCore")
        File(File(edgeCore, "Optimized"), "msedge.exe").apply {
            parentFile.mkdirs()
            writeText("stub")
        }

        assertTrue(BrowserLocator.edgeCoreCandidates(edgeCore).isEmpty())
    }

    @Test
    fun `missing candidates are skipped and a later one is used`() {
        val candidates = BrowserLocator.windowsCandidates(mapOf("ProgramFiles" to folder.root.absolutePath))
        assertNull(BrowserLocator(candidates).locate())

        val chrome = File(folder.root, "Google/Chrome/Application/chrome.exe").apply {
            parentFile.mkdirs()
            writeText("stub")
        }

        assertEquals(chrome, BrowserLocator(candidates).locate())
    }

    @Test
    fun `a repeated root contributes its candidates once`() {
        val primary = folder.newFolder("pf86").absolutePath
        val secondary = folder.newFolder("pf").absolutePath

        val candidates =
            BrowserLocator.windowsCandidates(
                mapOf(
                    "ProgramFiles(x86)" to primary,
                    "ProgramFiles" to secondary,
                    "LOCALAPPDATA" to primary,
                ),
            )

        // No EdgeCore version directory exists in either root, so each contributes exactly the
        // two plain layouts — one per distinct root, not one per environment variable.
        assertEquals(4, candidates.size)
        assertTrue(candidates[0].path.startsWith(primary))
        assertTrue(candidates[1].path.startsWith(primary))
        assertTrue(candidates[2].path.startsWith(secondary))
    }

    @Test
    fun `the user's own browser outranks a probed one`() {
        val brave = File("C:\\Users\\me\\AppData\\Local\\BraveSoftware\\Brave-Browser\\Application\\brave.exe")

        val candidates =
            BrowserLocator.windowsCandidates(
                mapOf("ProgramFiles" to folder.root.absolutePath),
                defaultBrowser = brave,
            )

        assertEquals(brave, candidates.first())
    }

    @Test
    fun `a non-chromium default is ignored`() {
        val firefox = File("C:\\Program Files\\Mozilla Firefox\\firefox.exe")

        val candidates =
            BrowserLocator.windowsCandidates(
                mapOf("ProgramFiles" to folder.root.absolutePath),
                defaultBrowser = firefox,
            )

        assertTrue(candidates.none { it == firefox })
    }
}
