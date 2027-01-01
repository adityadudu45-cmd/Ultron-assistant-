package com.ultron.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File

/**
 * "Hey Ultron" while the app is closed: a foreground service that listens for the wake word,
 * plays Ultron's line (assets/wake.mp3: "Yes, boss. I am here in your serve.") and opens the app,
 * where the conversation starts. It stops listening the moment the app is on screen (the app has
 * its own ears) and starts again when the app goes away.
 *
 * Android only lets an app hold the microphone in the background from a foreground service with
 * the microphone type: that is why the notification stays up while this is on.
 */
class WakeService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var on = false
    private var player: MediaPlayer? = null

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onError(error: Int) = restart(500L)
        override fun onResults(results: Bundle?) {
            if (woke(text(results))) return
            restart(200L)
        }
        override fun onPartialResults(partialResults: Bundle?) {
            woke(text(partialResults))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Ultron wake word", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Stays up while Ultron listens for “Hey Ultron”."
                }
            )
        }
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundNow()
        on = true
        if (!appVisible) listen()
        return START_STICKY
    }

    override fun onDestroy() {
        on = false
        main.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        player?.release()
        player = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundNow() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = androidx.core.app.NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Ultron")
            .setContentText("Listening for “Hey Ultron”")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION, n)
        }
    }

    // ------------------------------------------------------------------ listening

    private fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        putStringArrayListExtra("android.speech.extra.BIASING_STRINGS", arrayListOf("Ultron", "Hey Ultron"))
    }

    private fun listen() {
        if (!on || appVisible) return
        main.post {
            if (!on || appVisible) return@post
            try {
                recognizer?.destroy()
            } catch (_: Exception) {
            }
            try {
                if (!SpeechRecognizer.isRecognitionAvailable(this)) return@post
                val r = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer = r
                r.setRecognitionListener(listener)
                r.startListening(intent())
            } catch (_: Exception) {
                restart(1000L)
            }
        }
    }

    private fun stopListening() {
        main.post {
            try {
                recognizer?.cancel()
                recognizer?.destroy()
            } catch (_: Exception) {
            }
            recognizer = null
        }
    }

    private fun restart(delay: Long) {
        if (!on || appVisible) return
        main.postDelayed({ if (on && !appVisible) listen() }, delay)
    }

    private fun text(b: Bundle?): String =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ") ?: ""

    private fun woke(said: String): Boolean {
        if (!WAKE.containsMatchIn(said)) return false
        wake()
        return true
    }

    private fun wake() {
        stopListening()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong(AT, System.currentTimeMillis()).apply()
        playGreeting()
        try {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            )
        } catch (_: Exception) {
        }
        // the app now listens itself; if it didn't come to the front, listen again
        main.postDelayed({ if (on && !appVisible) listen() }, 8000L)
    }

    /** The voice the user attached: "Yes, boss. I am here in your serve." (assets/wake.mp3). */
    private fun playGreeting() {
        try {
            player?.release()
            val p = MediaPlayer()
            try {
                val afd = assets.openFd("wake.mp3")
                p.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
            } catch (_: Exception) {
                // compressed asset: copy it out first
                val f = File(cacheDir, "wake.mp3")
                if (!f.exists() || f.length() == 0L) assets.open("wake.mp3").use { i -> f.outputStream().use { o -> i.copyTo(o) } }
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

    companion object {
        private const val CHANNEL = "ultron.wake"
        private const val NOTIFICATION = 7411
        private const val PREFS = "wake"
        private const val AT = "at"
        const val ACTION_STOP = "com.ultron.phone.WAKE_STOP"
        private val WAKE = Regex("""\b(ultron|ultrons|ultran|altron|alltron|all tron|ul tron|ultra on)\b""", RegexOption.IGNORE_CASE)

        @Volatile
        var appVisible = false

        @Volatile
        private var instance: WakeService? = null

        fun isOn(): Boolean = instance != null

        fun lastAt(c: Context): Long = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(AT, 0L)

        /** The app is on screen now: its own ears take over. */
        fun pause() {
            instance?.stopListening()
        }

        /** The app went away: listen for "Hey Ultron" again. */
        fun resume() {
            instance?.listen()
        }
    }
}
