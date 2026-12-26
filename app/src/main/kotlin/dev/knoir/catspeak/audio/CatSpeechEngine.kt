package dev.knoir.catspeak.audio

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.knoir.catspeak.ml.CatPersonality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class CatVoicePreset(
    val displayName: String,
    val tagline: String,
    val defaultPitch: Float,
    val speechRate: Float,
    val preferredLocaleTag: String?,
    val accentBadge: String?,
    val sampleLine: String,
) {
    ARISTOCRAT(
        displayName = "Posh Aristocrat",
        tagline = "Unimpressed royalty",
        defaultPitch = 0.85f,
        speechRate = 0.88f,
        preferredLocaleTag = "en-GB",
        accentBadge = "UK",
        sampleLine = "Honestly, the state of this kibble bowl is an absolute disgrace.",
    ),
    GREMLIN(
        displayName = "Tiny Gremlin",
        tagline = "Chaotic 3 AM energy",
        defaultPitch = 1.45f,
        speechRate = 1.28f,
        preferredLocaleTag = null,
        accentBadge = "Fast",
        sampleLine = "Open the door! No, close it! Wait, I have zoomies now!",
    ),
    GRANDPA(
        displayName = "Grumpy Grandpa",
        tagline = "Deep & deadpan",
        defaultPitch = 0.65f,
        speechRate = 0.82f,
        preferredLocaleTag = null,
        accentBadge = "Deep",
        sampleLine = "Back in my day, dinner was served on time. Without excuses.",
    ),
    DIVA(
        displayName = "Dramatic Diva",
        tagline = "Theatrical & demanding",
        defaultPitch = 1.15f,
        speechRate = 0.90f,
        preferredLocaleTag = "en-AU",
        accentBadge = "AU",
        sampleLine = "I am literally wasting away before your very eyes.",
    ),
    SCIENTIST(
        displayName = "Deadpan Scientist",
        tagline = "Clinical report",
        defaultPitch = 1.00f,
        speechRate = 1.08f,
        preferredLocaleTag = null,
        accentBadge = "Flat",
        sampleLine = "Observation: the food receptacle is twelve percent depleted. Action required.",
    ),
    KITTEN(
        displayName = "Tiny Kitten",
        tagline = "Squeaky & pleading",
        defaultPitch = 1.60f,
        speechRate = 1.05f,
        preferredLocaleTag = null,
        accentBadge = "High",
        sampleLine = "Excuse me, could I maybe have just one tiny treat, please?",
    );

    companion object {
        const val MIN_PITCH: Float = 0.50f
        const val MAX_PITCH: Float = 2.00f

        fun clampPitch(pitch: Float): Float = pitch.coerceIn(MIN_PITCH, MAX_PITCH)

        fun defaultFor(personality: CatPersonality): CatVoicePreset = when (personality) {
            CatPersonality.DRAMATIC -> DIVA
            CatPersonality.POLITE -> ARISTOCRAT
            CatPersonality.GREMLIN -> GREMLIN
            CatPersonality.LITERAL -> SCIENTIST
        }
    }
}

class CatSpeechEngine(context: Context) {
    private data class PendingUtterance(
        val utteranceId: String,
        val text: String,
        val preset: CatVoicePreset,
        val pitch: Float,
    )

    private val appContext = context.applicationContext
    private val lock = Any()

    private var tts: TextToSpeech? = null
    private var isReady: Boolean = false
    private var isInitializing: Boolean = false
    private var isShutdown: Boolean = false
    private var pending: PendingUtterance? = null

    private val _speakingId = MutableStateFlow<String?>(null)
    val speakingId: StateFlow<String?> = _speakingId.asStateFlow()

    init {
        ensureInitialized()
    }

    private fun ensureInitialized() {
        synchronized(lock) {
            if (isShutdown || isReady || isInitializing) return
            isInitializing = true
        }
        runCatching {
            val engine = TextToSpeech(appContext) { status ->
                val toSpeak: PendingUtterance?
                synchronized(lock) {
                    isInitializing = false
                    if (isShutdown) {
                        tts?.shutdown()
                        tts = null
                        return@TextToSpeech
                    }
                    isReady = (status == TextToSpeech.SUCCESS)
                    if (isReady) {
                        configureEngineLocked(tts)
                        toSpeak = pending
                        pending = null
                    } else {
                        toSpeak = null
                        pending = null
                        _speakingId.value = null
                    }
                }
                if (toSpeak != null) {
                    speakInternal(toSpeak)
                }
            }
            synchronized(lock) {
                if (isShutdown) {
                    engine.shutdown()
                } else {
                    tts = engine
                }
            }
        }.onFailure {
            synchronized(lock) {
                isInitializing = false
                isReady = false
                pending = null
                _speakingId.value = null
            }
        }
    }

    private fun configureEngineLocked(engine: TextToSpeech?) {
        engine ?: return
        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId != null) {
                            _speakingId.value = utteranceId
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (_speakingId.value == utteranceId) {
                            _speakingId.value = null
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (_speakingId.value == utteranceId) {
                            _speakingId.value = null
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (_speakingId.value == utteranceId) {
                            _speakingId.value = null
                        }
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) {
                        if (_speakingId.value == utteranceId) {
                            _speakingId.value = null
                        }
                    }
                },
            )
        }
    }

    fun speak(
        utteranceId: String,
        text: String,
        preset: CatVoicePreset,
        pitch: Float = preset.defaultPitch,
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        val request = PendingUtterance(
            utteranceId = utteranceId,
            text = cleaned,
            preset = preset,
            pitch = CatVoicePreset.clampPitch(pitch),
        )

        val readyNow: Boolean
        synchronized(lock) {
            if (isShutdown) return
            readyNow = isReady && tts != null
            if (!readyNow) {
                pending = request
                _speakingId.value = utteranceId
            }
        }

        if (readyNow) {
            speakInternal(request)
        } else {
            ensureInitialized()
        }
    }

    fun toggleSpeak(
        utteranceId: String,
        text: String,
        preset: CatVoicePreset,
        pitch: Float = preset.defaultPitch,
    ) {
        if (_speakingId.value == utteranceId) {
            stop()
        } else {
            speak(utteranceId, text, preset, pitch)
        }
    }

    private fun speakInternal(request: PendingUtterance) {
        val engine = synchronized(lock) {
            if (isShutdown || !isReady) return
            tts
        } ?: return

        runCatching {
            val locale = resolveLocale(engine, request.preset.preferredLocaleTag)
            engine.language = locale
            engine.setPitch(request.pitch)
            engine.setSpeechRate(request.preset.speechRate)
            _speakingId.value = request.utteranceId
            val result = engine.speak(
                request.text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                request.utteranceId,
            )
            if (result == TextToSpeech.ERROR) {
                _speakingId.value = null
            }
        }.onFailure {
            _speakingId.value = null
        }
    }

    private fun resolveLocale(engine: TextToSpeech, preferredTag: String?): Locale {
        if (!preferredTag.isNullOrBlank()) {
            val preferred = Locale.forLanguageTag(preferredTag)
            val availability = runCatching { engine.isLanguageAvailable(preferred) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (availability >= TextToSpeech.LANG_AVAILABLE) {
                return preferred
            }
        }
        val usAvailability = runCatching { engine.isLanguageAvailable(Locale.US) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        return if (usAvailability >= TextToSpeech.LANG_AVAILABLE) Locale.US else Locale.getDefault()
    }

    fun stop() {
        val engine = synchronized(lock) {
            pending = null
            tts
        }
        runCatching { engine?.stop() }
        _speakingId.value = null
    }

    fun shutdown() {
        val engine = synchronized(lock) {
            isShutdown = true
            isReady = false
            isInitializing = false
            pending = null
            val current = tts
            tts = null
            current
        }
        runCatching {
            engine?.stop()
            engine?.shutdown()
        }
        _speakingId.value = null
    }
}
