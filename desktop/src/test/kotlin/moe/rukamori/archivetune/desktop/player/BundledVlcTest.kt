/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BundledVlcTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a development run has no bundled runtime`() {
        // No jpackage.app-path means nothing was packaged, so the installed VLC is the only option.
        assertNull(BundledVlc.locate(null))
        assertNull(BundledVlc.locate(""))
    }

    @Test
    fun `the resources layout is found from the launcher path`() {
        val image = folder.newFolder("ArchiveTune")
        val launcher = File(image, "ArchiveTune.exe")
        launcher.writeText("")
        val vlc = File(image, "app/resources/vlc").apply { mkdirs() }
        File(vlc, "libvlc.dll").writeText("")
        File(vlc, "plugins").mkdirs()

        assertEquals(vlc.canonicalPath, BundledVlc.locate(launcher.absolutePath)?.toFile()?.canonicalPath)
    }

    @Test
    fun `the app-vlc layout is also accepted`() {
        val image = folder.newFolder("ArchiveTune")
        val launcher = File(image, "ArchiveTune.exe")
        launcher.writeText("")
        val vlc = File(image, "app/vlc").apply { mkdirs() }
        File(vlc, "libvlc.dll").writeText("")
        File(vlc, "plugins").mkdirs()

        assertEquals(vlc.canonicalPath, BundledVlc.locate(launcher.absolutePath)?.toFile()?.canonicalPath)
    }

    @Test
    fun `a libvlc without its plugins is not usable`() {
        val image = folder.newFolder("ArchiveTune")
        val launcher = File(image, "ArchiveTune.exe")
        launcher.writeText("")
        File(image, "app/resources/vlc").mkdirs()
        File(image, "app/resources/vlc/libvlc.dll").writeText("")

        // This is the failure that would otherwise present as a player that runs and stays silent.
        assertNull(BundledVlc.locate(launcher.absolutePath))
    }

    @Test
    fun `an unparseable launcher path is not fatal`() {
        assertNull(BundledVlc.locate("\u0000not a path"))
    }
}
