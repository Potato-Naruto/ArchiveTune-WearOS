/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuitRequestTest {
    @Test
    fun `a request is consumed exactly once`() {
        val root = Files.createTempDirectory("archivetune-quit").toFile()

        // Nothing pending: the running window must keep running.
        assertFalse(QuitRequest.consume(root))

        val request = QuitRequest.write(root)
        assertTrue(request.isFile, "the helper writes where the window looks")

        assertTrue(QuitRequest.consume(root), "the window answers it")
        assertFalse(request.exists(), "deleting the file is the helper's proof the window exited")
        assertFalse(QuitRequest.consume(root), "a second poll must not quit again")
    }
}
