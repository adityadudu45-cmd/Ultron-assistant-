package com.ultron.phone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.media.MediaPlayer
import android.util.Base64
import android.webkit.WebView
import app.tauri.PermissionState
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.Permission
import app.tauri.annotation.PermissionCallback
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONObject

@InvokeArg
class ListenArgs {
    var lang: String = "en-US"
}

@InvokeArg
class SpeakArgs {
    var text: String = ""
    var lang: String = "en-US"
    var male: Boolean = true
    var rate: Float = 1f
    var fishKey: String = "" // Fish Audio: a natural, deep voice (fish.audio API key)
    var fishVoice: String = "" // its voice id (reference_id); empty = Fish's default voice
}

@InvokeArg
class QrArgs {
    var gray: String = "" // base64, one brightness byte per pixel
    var width: Int = 0
}

/**
 * The phone's own ears and voice for the Ultron HUD (Android's WebView has no
 * Web Speech API). listen: one sentence via SpeechRecognizer. speak: Android
 * TextToSpeech, resolved when the sentence finishes. stop: cut both off.
 * qr: the text of a QR code in one camera picture (Android's web BarcodeDetector
 * needs a Google module many phones lack, and then silently finds nothing).
 * Nothing here talks to the network itself; Android's recognizer may.
 */
@TauriPlugin(
    permissions = [Permission(strings = [Manifest.permission.RECORD_AUDIO], alias = "microphone")]
)
class VoicePlugin(private val activity: Activity) : Plugin(activity) {
    private var recognizer: SpeechRecognizer? = null
    private var pending: Invoke? = null // the listen call still waiting for a sentence
    private var disconnects = 0 // error 11s in a row, without a sentence in between
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val chosen = ConcurrentHashMap<String, Voice>() // looked up once: a phone has hundreds of voices
    private val broken = ConcurrentHashMap.newKeySet<String>() // voices that failed since the app opened
    private val sentences = ConcurrentHashMap<String, Pair<SpeakArgs, Voice?>>() // what is being said, in which chosen voice
    @Volatile private var using: Voice? = null
    @Volatile private var onlineAgain = 0L // no internet: leave the online voices alone until then
    private val speaking = ConcurrentHashMap<String, Invoke>()
    private val fishWork = Executors.newSingleThreadExecutor()
    private var fishPlayer: MediaPlayer? = null

    override fun load(webView: WebView) {
        tts = TextToSpeech(activity) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) = finish(id)
                @Deprecated("Deprecated in Java")
                override fun onError(id: String) = failed(id)
                override fun onStop(id: String, interrupted: Boolean) = finish(id)
            })
        }
    }

    @Command
    fun listen(invoke: Invoke) {
        if (getPermissionState("microphone") != PermissionState.GRANTED) {
            requestPermissionForAlias("microphone", invoke, "micAnswered")
            return
        }
        startListening(invoke)
    }

    @PermissionCallback
    private fun micAnswered(invoke: Invoke) {
        if (getPermissionState("microphone") == PermissionState.GRANTED) startListening(invoke)
        else invoke.reject("Microphone permission denied")
    }

    private fun startListening(invoke: Invoke) {
        val args = invoke.parseArgs(ListenArgs::class.java)
        activity.runOnUiThread {
            if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
                invoke.reject("This phone has no speech recognizer")
                return@runOnUiThread
            }
            if (pending != null) {
                recognizer?.cancel()
                answer(pending, "") // a newer listen replaces it
            }
            pending = invoke
            begin(invoke, args.lang)
        }
    }

    /** Resolve a waiting listen once with what was heard ("" means listen again). */
    private fun answer(invoke: Invoke?, text: String) {
        if (invoke == null || pending !== invoke) return
        pending = null
        disconnects = 0
        val out = JSObject()
        out.put("text", text)
        invoke.resolve(out)
    }

    private fun fail(invoke: Invoke, error: Int) {
        if (pending !== invoke) return
        pending = null
        invoke.reject(if (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) "Your phone's speech service isn't answering. Tap the core to try again." else "Speech recognizer error $error")
    }

    // One recognizer, reused. Destroying and re-binding it for every sentence makes some
    // phones' recognition service drop the connection: error 11, ERROR_SERVER_DISCONNECTED.
    private fun begin(invoke: Invoke, lang: String) {
        if (pending !== invoke) return // stopped or replaced while waiting to retry
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(activity).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                answer(invoke, results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: "")
            }
            override fun onError(error: Int) {
                // A dropped recognizer may send more errors after its first: those are not about the new one.
                if (pending !== invoke || recognizer !== r) return
                when (error) {
                    // silence, nothing matched, or cut off by stop: just listen again
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> answer(invoke, "")
                    // The recognition service went away (seen on an Honor and a Pixel 11, also while
                    // nobody speaks): start over with a fresh one, a few times, slower each time: a new
                    // connection made while the old one still closes is dropped with it.
                    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                        recognizer?.destroy()
                        recognizer = null
                        if (++disconnects <= 3) {
                            Handler(Looper.getMainLooper()).postDelayed({ begin(invoke, lang) }, 1_000L * disconnects)
                        } else {
                            disconnects = 0
                            fail(invoke, error)
                        }
                    }
                    else -> fail(invoke, error)
                }
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            // Android 13 and newer: words of ours it otherwise hears wrong ("orb mode" became "OB mode")
            putStringArrayListExtra("android.speech.extra.BIASING_STRINGS", arrayListOf("Ultron", "orb mode", "humanoid mode", "Pilot"))
        })
    }

    /** The voice you chose in Settings. Where the phone has none, its usual one, lowered or raised. */
    private fun choose(t: TextToSpeech, want: Locale, male: Boolean) {
        // Without that language Android silently keeps the last one: English read by a Hindi voice.
        val locale = if (t.setLanguage(want) >= TextToSpeech.LANG_AVAILABLE) want else Locale.US.also { t.language = it }
        val key = "$locale $male"
        val voice = chosen[key] ?: find(t, locale, male)?.also { if (!it.isNetworkConnectionRequired) chosen[key] = it }
        using = voice?.takeIf { t.setVoice(it) == TextToSpeech.SUCCESS }
        val sex = if (using != null) male else runCatching { t.voice?.name }.getOrNull()?.let { VoiceRules.isMale(it) }
        // Ultron's voice is deep: a little below the engine's own pitch when the male voice speaks.
        t.setPitch(if (sex == male) 0.65f else if (male) 0.6f else 1.2f)
    }

    private fun find(t: TextToSpeech, locale: Locale, male: Boolean): Voice? {
        val all = runCatching { t.voices.orEmpty().filterNotNull() }.getOrDefault(emptyList())
            .filter { it.name !in broken && (!it.isNetworkConnectionRequired || System.currentTimeMillis() > onlineAgain) }
        val best = VoiceRules.pick(all.map {
            VoiceInfo(it.name, iso(it.locale), land(it.locale), it.quality, it.isNetworkConnectionRequired,
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty())
        }, iso(locale), land(locale), male)
        return all.firstOrNull { it.name == best?.name }
    }

    /** One sentence. A voice that turns out not to work is left out from then on, and the sentence said again. */
    private fun say(id: String, args: SpeakArgs) {
        if (args.fishKey.isNotBlank()) return fishSay(id, args)
        val t = tts ?: return
        synchronized(speaking) {
            choose(t, Locale.forLanguageTag(args.lang), args.male)
            t.setSpeechRate(args.rate.coerceIn(0.5f, 2f))
            sentences[id] = args to using
            if (t.speak(args.text, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) failed(id)
        }
    }

    /**
     * Fish Audio (api.fish.audio/v1/tts): Ultron's natural, deep voice. Returns mp3 audio; played
     * with MediaPlayer. Any failure falls back to the phone's own text-to-speech.
     */
    private fun fishSay(id: String, args: SpeakArgs) {
        fishWork.execute {
            try {
                val conn = URL("https://api.fish.audio/v1/tts").openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15000
                conn.readTimeout = 60000
                conn.doOutput = true
                conn.setRequestProperty("Authorization", "Bearer " + args.fishKey)
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("model", "s3-pro-free")
                val body = JSONObject().apply {
                    put("text", args.text)
                    put("format", "mp3")
                    // lowest latency: speech starts as soon as the first words are ready
                    put("latency", "low")
                    if (args.fishVoice.isNotBlank()) put("reference_id", args.fishVoice)
                }.toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code != 200) {
                    conn.disconnect()
                    activity.runOnUiThread { fallbackTts(id, args) }
                    return@execute
                }
                val audio = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                val f = File(activity.cacheDir, "fish-" + id + ".mp3")
                f.writeBytes(audio)
                activity.runOnUiThread {
                    if (!speaking.containsKey(id)) { f.delete(); return@runOnUiThread }
                    try {
                        val p = MediaPlayer()
                        fishPlayer?.release()
                        fishPlayer = p
                        p.setDataSource(f.path)
                        p.setOnCompletionListener { it.release(); if (fishPlayer === it) fishPlayer = null; f.delete(); finish(id) }
                        p.setOnErrorListener { mp, _, _ -> mp.release(); f.delete(); fallbackTts(id, args); true }
                        p.prepare()
                        p.start()
                    } catch (_: Exception) {
                        f.delete()
                        fallbackTts(id, args)
                    }
                }
            } catch (_: Exception) {
                activity.runOnUiThread { fallbackTts(id, args) }
            }
        }
    }

    /** Fish Audio failed: say it with the phone's own voice instead. */
    private fun fallbackTts(id: String, args: SpeakArgs) {
        if (!speaking.containsKey(id)) return finish(id)
        val a = SpeakArgs().also { it.text = args.text; it.lang = args.lang; it.male = args.male; it.rate = args.rate }
        say(id, a)
    }

    private fun failed(id: String) {
        val (args, voice) = sentences.remove(id) ?: return finish(id)
        if (voice == null || !speaking.containsKey(id)) return finish(id) // the usual voice failed too, or you stopped it
        if (voice.isNetworkConnectionRequired) onlineAgain = System.currentTimeMillis() + 60_000
        else {
            broken.add(voice.name)
            chosen.values.removeAll { it.name == voice.name }
        }
        say(id, args)
    }

    private fun finish(id: String) {
        sentences.remove(id)
        speaking.remove(id)?.resolve()
    }

    private fun iso(l: Locale) = runCatching { l.isO3Language }.getOrDefault(l.language)
    private fun land(l: Locale) = runCatching { l.isO3Country }.getOrDefault(l.country)

    @Command
    fun speak(invoke: Invoke) {
        val args = invoke.parseArgs(SpeakArgs::class.java)
        val t = tts
        if (t == null || !ttsReady) {
            invoke.reject("Text-to-speech is not ready")
            return
        }
        val id = UUID.randomUUID().toString()
        speaking[id] = invoke
        say(id, args)
    }

    @Command
    fun stop(invoke: Invoke) {
        activity.runOnUiThread {
            recognizer?.cancel()
            answer(pending, "") // the page stops waiting too
        }
        tts?.stop()
        fishPlayer?.stop()
        speaking.values.forEach { it.resolve() }
        speaking.clear()
        invoke.resolve()
    }

    /** "Hey Ultron" from the home screen: WakeService.kt listens in the background until this is stopped. */
    @Command
    fun wakeStart(invoke: Invoke) {
        if (getPermissionState("microphone") != PermissionState.GRANTED) {
            requestPermissionForAlias("microphone", invoke, "wakeAnswered")
            return
        }
        startWake()
        invoke.resolve()
    }

    @PermissionCallback
    private fun wakeAnswered(invoke: Invoke) {
        if (getPermissionState("microphone") == PermissionState.GRANTED) {
            startWake()
            invoke.resolve()
        } else {
            invoke.reject("Microphone permission denied")
        }
    }

    private fun startWake() {
        val i = Intent(activity, WakeService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) activity.startForegroundService(i)
        else activity.startService(i)
    }

    @Command
    fun wakeStop(invoke: Invoke) {
        activity.stopService(Intent(activity, WakeService::class.java))
        invoke.resolve()
    }

    /** The app is listening now: the wake service waits (one mic user at a time). */
    @Command
    fun wakePause(invoke: Invoke) {
        WakeService.pause()
        invoke.resolve()
    }

    /** The app is done listening: the wake service watches for "Hey Ultron" again. */
    @Command
    fun wakeResume(invoke: Invoke) {
        WakeService.resume()
        invoke.resolve()
    }

    /** The attached Ultron line ("Yes, boss. I am here in your serve."): played when "Hey Ultron" is heard on screen. */
    @Command
    fun wakeSound(invoke: Invoke) {
        WakeSound.play(activity)
        invoke.resolve()
    }

    /** on: the service is listening. at: when "Hey Ultron" was last heard (0 = never). */
    @Command
    fun wakeState(invoke: Invoke) {
        val out = JSObject()
        out.put("on", WakeService.isOn())
        out.put("at", WakeService.lastAt(activity).toDouble())
        invoke.resolve(out)
    }

    @Command
    fun qr(invoke: Invoke) {
        val args = invoke.parseArgs(QrArgs::class.java)
        val gray = Base64.decode(args.gray, Base64.DEFAULT)
        val w = args.width
        if (w <= 0 || gray.size < w || gray.size > 4_000_000) return invoke.reject("Bad picture")
        val h = gray.size / w
        val out = JSObject()
        val picture = PlanarYUVLuminanceSource(gray, w, h, 0, 0, w, h, false)
        out.put("text", try {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture))).text
        } catch (_: ReaderException) {
            "" // no code in this picture
        })
        invoke.resolve(out)
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}
