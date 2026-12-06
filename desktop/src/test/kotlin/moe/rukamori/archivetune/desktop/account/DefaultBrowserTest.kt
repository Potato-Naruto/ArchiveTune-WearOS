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
import org.junit.Test
import java.io.File

/**
 * The default browser is only reachable through the shell `open` command string, which is written
 * differently by every installer: quoted or not, with or without arguments. Misreading it means the
 * sign-in silently falls back to a browser the user does not use.
 */
class DefaultBrowserTest {
    @Test
    fun `a quoted command yields the executable, not its arguments`() {
        val command = "\"C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe\" --single-argument %1"

        assertEquals(
            File("C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe"),
            executableFromCommandLine(command),
        )
    }

    @Test
    fun `an unquoted command yields the first token`() {
        // A path containing spaces is always quoted by the installer, so an unquoted command means
        // the executable itself has no spaces.
        val command = "C:\\Brave\\brave.exe -- %1"

        assertEquals(File("C:\\Brave\\brave.exe"), executableFromCommandLine(command))
    }

    @Test
    fun `an empty command yields nothing`() {
        assertNull(executableFromCommandLine(""))
        assertNull(executableFromCommandLine("   "))
    }
}
