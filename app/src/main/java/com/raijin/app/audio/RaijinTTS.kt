package com.raijin.app.audio

import android.content.Context
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Tactical TTS Engine with Kokoro Neural Voice Synthesis + Native Offline Fallback.
 *
 * - Primary: Kokoro neural voices (af_heart, bf_emma, am_adam, bm_george, etc.)
 *   for lifelike Karen / F.R.I.D.A.Y. persona voicing.
 * - Fallback: Android system TextToSpeech (for offline operation or Hindi utterances).
 * - Skips speaking if ringer is silent.
 * - Calls [onDone] when the utterance finishes (or fails).
 */
class RaijinTTS(context: Context) {

    private val appContext = context.applicationContext

    companion object {
        private const val TAG = "RaijinTTS"

        /** Devanagari Unicode block: U+0900–U+097F */
        private fun isHindi(text: String): Boolean =
            text.any { it.code in 0x0900..0x097F }
    }

    /** Owner's chosen form of address; replaces the default "boss" in everything spoken. */
    var addressProvider: () -> String? = { null }

    private fun addr(text: String) = io.raijin.brain.AddressForm.rewrite(text, addressProvider())

    private var tts: TextToSpeech? = null
    private var ready = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val kokoroConfigStore = KokoroConfigStore(context)
    val kokoroClient = KokoroAudioClient(context, configProvider = { kokoroConfigStore.load() })

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                Log.d(TAG, "Native Android TTS engine ready")
            } else {
                Log.e(TAG, "Native Android TTS init failed: $status")
            }
        }

        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                // ConcurrentHashMap rejects null keys, so guard the nullable id.
                utteranceId?.let { utteranceCallbacks.remove(it) }?.invoke(true)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                utteranceId?.let { utteranceCallbacks.remove(it) }?.invoke(false)
            }
        })
    }

    private val utteranceCallbacks = java.util.concurrent.ConcurrentHashMap<String, (Boolean) -> Unit>()

    private enum class ReplyVoice { KOKORO, NATIVE }
    @Volatile private var activeReplyVoice: ReplyVoice? = null
    @Volatile private var speechGeneration: Long = 0L

    fun speak(rawText: String, onDone: ((Boolean) -> Unit)? = null) {
        val text = addr(rawText)
        val gen = ++speechGeneration
        queue.clear()
        activeReplyVoice = null
        kokoroClient.stop()
        tts?.stop()
        if (audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) {
            Log.d(TAG, "Ringer silent — skipping speech synthesis")
            onDone?.invoke(true)
            return
        }

        if (kokoroClient.isAvailable && !isHindi(text)) {
            Log.d(TAG, "Attempting Kokoro voice synthesis...")
            kokoroClient.speak(text) { success ->
                if (gen != speechGeneration) return@speak
                if (success) {
                    kokoroConfigStore.lastFallback = null
                    onDone?.invoke(true)
                } else {
                    kokoroConfigStore.lastFallback = "system voice used: ${kokoroClient.lastProblem ?: "on-device voice did not finish"}"
                    Log.d(TAG, "Kokoro synthesis unavailable, falling back to native TTS")
                    speakWithNativeTts(text, onDone)
                }
            }
            return
        }

        recordFallback(text)
        speakWithNativeTts(text, onDone)
    }

    fun speakQueued(rawText: String) {
        val text = addr(rawText)
        if (audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        if (!queue.isBusy) {
            activeReplyVoice = if (kokoroClient.isAvailable && !isHindi(text)) {
                ReplyVoice.KOKORO
            } else {
                ReplyVoice.NATIVE
            }
        }
        queue.enqueue(text)
    }

    fun speakBlocking(rawText: String): Boolean {
        val text = addr(rawText)
        if (audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) return true
        val useKokoro = kokoroClient.isAvailable && !isHindi(text)
        if (useKokoro) {
            val done = java.util.concurrent.CountDownLatch(1)
            var ok = false
            kokoroClient.speak(text) { success -> ok = success; done.countDown() }
            done.await(30, java.util.concurrent.TimeUnit.SECONDS)
            if (ok) {
                kokoroConfigStore.lastFallback = null
                return true
            }
        }
        val done = java.util.concurrent.CountDownLatch(1)
        var ok = false
        speakWithNativeTts(text, { s -> ok = s; done.countDown() }, flush = true)
        done.await(15, java.util.concurrent.TimeUnit.SECONDS)
        return ok
    }

    private fun playQueuedSentence(text: String) {
        val gen = speechGeneration
        val lockedVoice = activeReplyVoice ?: if (kokoroClient.isAvailable && !isHindi(text)) ReplyVoice.KOKORO else ReplyVoice.NATIVE
        if (lockedVoice == ReplyVoice.KOKORO && kokoroClient.isAvailable && !isHindi(text)) {
            val done = java.util.concurrent.CountDownLatch(1)
            var ok = false
            kokoroClient.speak(text) { success -> ok = success; done.countDown() }
            done.await(90, java.util.concurrent.TimeUnit.SECONDS)
            if (gen != speechGeneration) return
            if (ok) {
                kokoroConfigStore.lastFallback = null
                return
            }
            activeReplyVoice = ReplyVoice.NATIVE
            kokoroConfigStore.lastFallback = "system voice used: ${kokoroClient.lastProblem ?: "on-device voice did not finish"}"
        } else {
            recordFallback(text)
        }
        if (gen != speechGeneration) return
        val done = java.util.concurrent.CountDownLatch(1)
        speakWithNativeTts(text, { done.countDown() }, flush = false)
        done.await(60, java.util.concurrent.TimeUnit.SECONDS)
    }

    private val queue = SpeechQueue { playQueuedSentence(it) }

    /** Why this text used the system voice, kept for the voice card. */
    private fun recordFallback(text: String) {
        val cfg = kokoroConfigStore.load()
        kokoroConfigStore.lastFallback = when {
            !cfg.enabled -> null
            isHindi(text) -> "system voice used: Hindi text"
            !KokoroAssets.engineAvailable() || !KokoroAssets.bundled(appContext) -> "system voice used: voice files not in this build"
            else -> null
        }
    }

    private fun speakWithNativeTts(text: String, onDone: ((Boolean) -> Unit)?, flush: Boolean = true) {
        if (!ready) {
            Log.w(TAG, "Native TTS not ready")
            onDone?.invoke(false)
            return
        }

        val locale = if (isHindi(text)) Locale("hi", "IN") else Locale.ENGLISH
        val result = tts?.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "Language not supported: $locale — falling back to English")
            tts?.setLanguage(Locale.ENGLISH)
        }

        val id = UUID.randomUUID().toString()
        if (onDone != null) utteranceCallbacks[id] = onDone

        applyOwnerVoice(locale)

        tts?.speak(text, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
    }

    /** Owner's speed, pitch and voice (or the best installed voice) for this utterance. */
    private fun applyOwnerVoice(locale: Locale) {
        val engine = tts ?: return
        try {
            val prefs = com.raijin.app.prefs.UserPreferencesStore(appContext)
            engine.setSpeechRate(prefs.ttsSpeed)
            engine.setPitch(prefs.ttsPitch)
            val installed = engine.voices.orEmpty()
            val options = installed.map {
                VoiceOption(
                    name = it.name,
                    languageTag = it.locale.toLanguageTag(),
                    quality = it.quality,
                    needsNetwork = it.isNetworkConnectionRequired,
                    installed = !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED),
                )
            }
            val pick = VoiceChooser.resolve(options, locale.language, prefs.systemVoice)
            installed.firstOrNull { it.name == pick?.name }?.let { engine.voice = it }
        } catch (e: Exception) {
            Log.w(TAG, "Could not apply owner voice settings: ${e.message}")
        }
    }

    /** True while the native engine is mid-utterance. */
    val isSpeaking: Boolean get() = tts?.isSpeaking == true

    fun stop() {
        speechGeneration++
        activeReplyVoice = null
        queue.clear()
        utteranceCallbacks.clear()
        kokoroClient.stop()
        tts?.stop()
    }

    fun shutdown() {
        utteranceCallbacks.clear()
        kokoroClient.shutdown()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
