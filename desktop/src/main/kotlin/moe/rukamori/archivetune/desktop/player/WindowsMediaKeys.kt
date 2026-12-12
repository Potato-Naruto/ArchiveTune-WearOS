/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.player

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import java.awt.EventQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** `VK_MEDIA_PLAY_PAUSE` from winuser.h: the single key the keyboard's play and pause share. */
private const val VK_MEDIA_PLAY_PAUSE = 0xB3

/** `WM_HOTKEY`, the only message the listening thread ever reads. */
private const val WM_HOTKEY = 0x0312

/** Any id works; it only has to match the unregister call and be unique inside this process. */
private const val HOTKEY_ID = 0x4154

/** `MSG.message` sits at offset 8 on 64-bit Windows (HWND is pointer-sized). */
private const val MSG_MESSAGE_OFFSET = 8L

/**
 * The keyboard's play/pause key, handled while the window is not focused.
 *
 * Windows gives media keys to the foreground window or to whichever app registered them globally,
 * and a Java window receives neither: Compose only sees keys typed into its own window. Registering
 * `VK_MEDIA_PLAY_PAUSE` as a global hotkey is the smallest way to make the hardware key work, and
 * it keeps working when the player is in the tray.
 *
 * The callback runs on the AWT event thread, because the state it reads (which device is playing,
 * whether it is paused) is the state the window renders.
 */
internal object WindowsMediaKeys {
    @Volatile
    private var started = false

    /**
     * Registers the key once per process; false when there is nothing to register.
     *
     * A failure is not an error worth surfacing: another player may already own the key, and the
     * transport in the window still works. Repeating the call is harmless.
     */
    @Synchronized
    fun start(onPlayPause: () -> Unit): Boolean {
        if (started) return true
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) return false
        val user32 =
            runCatching { NativeLibrary.getInstance("user32") }.getOrNull()
                ?: return false
        val register = runCatching { user32.getFunction("RegisterHotKey") }.getOrNull() ?: return false
        val getMessage = runCatching { user32.getFunction("GetMessageW") }.getOrNull() ?: return false

        val ready = CountDownLatch(1)
        val registered = booleanArrayOf(false)
        Thread(
            {
                // The registration has to happen on the thread that pumps messages: Windows posts
                // WM_HOTKEY to the registering thread's queue, so registering from the caller and
                // listening on a new thread leaves every key press in a queue nobody reads.
                registered[0] =
                    runCatching { register.invokeInt(arrayOf(null, HOTKEY_ID, 0, VK_MEDIA_PLAY_PAUSE)) }
                        .getOrDefault(0) != 0
                ready.countDown()
                if (registered[0]) loop(getMessage, onPlayPause)
            },
            "archivetune-media-keys",
        ).apply {
            isDaemon = true
            start()
        }

        // Registration is one call; waiting for it means the caller (and a test) learns whether the
        // key was actually granted instead of assuming it was.
        ready.await(2, TimeUnit.SECONDS)
        started = registered[0]
        return registered[0]
    }

    /**
     * Blocks on the thread's message queue and forwards every hotkey it delivers.
     *
     * `GetMessageW` returns 0 when the thread is asked to quit and -1 on an error; both end the
     * loop. Nothing else is ever posted here, so any other message is ignored rather than being
     * mistaken for a key press.
     */
    private fun loop(
        getMessage: Function,
        onPlayPause: () -> Unit,
    ) {
        val message = Memory(64)
        while (true) {
            val result = runCatching { getMessage.invokeInt(arrayOf(message, null, 0, 0)) }.getOrDefault(0)
            if (result <= 0) return
            if (message.getInt(MSG_MESSAGE_OFFSET) != WM_HOTKEY) continue
            EventQueue.invokeLater(onPlayPause)
        }
    }
}
