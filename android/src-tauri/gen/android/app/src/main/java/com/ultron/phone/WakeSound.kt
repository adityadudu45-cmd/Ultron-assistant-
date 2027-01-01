package com.ultron.phone

import android.content.Context
import android.media.MediaPlayer
import java.io.File

/**
 * Ultron's own voice line, from the clip the user attached: "Yes, boss. I am here in your serve."
 * Played by WakeService when "Hey Ultron" is heard from the home screen, and by VoicePlugin when
 * the app hears it on screen.
 */
object WakeSound {
    private var player: MediaPlayer? = null

    fun play(c: Context) {
        try {
            player?.release()
            val p = MediaPlayer()
            try {
                val afd = c.assets.openFd("wake.mp3")
                p.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
            } catch (_: Exception) {
                // compressed asset: copy it out first
                val f = File(c.cacheDir, "wake.mp3")
                if (!f.exists() || f.length() == 0L) c.assets.open("wake.mp3").use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                p.setDataSource(f.path)
            }
            p.setOnCompletionListener {
                it.release()
                if (player === it) player = null
            }
            p.prepare()
            p.start()
            player = p
        } catch (_: Exception) {
            player = null
        }
    }
}
