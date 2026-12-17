package com.daegu.trafficalert.fcm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * 고품질 무료 온디바이스 한국어 신경망 TTS 안내기.
 * - 삼성/구글 기본 탑재 무료 고품질 로컬 한국어 신경망 보이스 자동 선택 (API 과금 0원, 터널·오프라인 동작, 배터리 절약)
 * - 내비게이션 오디오 포커스 덕킹(AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK):
 *   백그라운드·화면 꺼짐·음악 재생 중에도 음악 볼륨을 부드럽게 줄이고 경보 음성을 또렷하게 송출 후 복구
 */
object DrivingTtsAnnouncer {
    private val _activeVoiceLabel = MutableStateFlow("무료 한국어 TTS 준비 대기")
    val activeVoiceLabel: StateFlow<String> = _activeVoiceLabel.asStateFlow()

    private val lock = Any()
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready: Boolean = false
    @Volatile
    private var enabled: Boolean = true
    @Volatile
    private var lastSpokenAtMs: Long = 0L
    @Volatile
    private var pendingText: String? = null
    @Volatile
    private var audioManager: AudioManager? = null
    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    private val navAudioAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    fun setEnabled(isEnabled: Boolean) {
        enabled = isEnabled
        if (!isEnabled) {
            runCatching { tts?.stop() }
            abandonAudioFocus()
        }
    }

    fun isEnabled(): Boolean = enabled

    /**
     * 사용자가 설정/대시보드에서 즉시 음성 품질을 확인할 수 있는 테스트 발화.
     */
    fun speakTest(context: Context) {
        val sample = "전방 3킬로미터 신천대로 정체 조짐 구간입니다. 현재 시속 24킬로미터, 백그라운드 음성 안내가 정상 동작 중입니다."
        speakInternal(context, sample, bypassThrottle = true)
    }

    fun speak(context: Context, text: String) {
        if (!enabled || text.isBlank()) return
        speakInternal(context, text, bypassThrottle = false)
    }

    private fun speakInternal(context: Context, text: String, bypassThrottle: Boolean) {
        val now = System.currentTimeMillis()
        if (!bypassThrottle && (now - lastSpokenAtMs) < 10_000L) return
        lastSpokenAtMs = now

        val appCtx = context.applicationContext
        if (audioManager == null) {
            audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }

        val engine = tts
        if (engine != null && ready) {
            dispatchSpeak(engine, text, "dta_tts_$now")
            return
        }

        pendingText = text
        synchronized(lock) {
            if (tts != null) return
            val hasGoogleTts = runCatching {
                appCtx.packageManager.getPackageInfo("com.google.android.tts", 0)
                true
            }.getOrDefault(false)

            val initListener = TextToSpeech.OnInitListener { status ->
                if (status == TextToSpeech.SUCCESS) {
                    configureEngine(tts)
                } else {
                    // 구글 엔진 초기화 실패 시 삼성/시스템 기본 엔진으로 자동 폴백
                    runCatching { tts?.shutdown() }
                    tts = null
                    tts = TextToSpeech(appCtx) { fallbackStatus ->
                        if (fallbackStatus == TextToSpeech.SUCCESS) {
                            configureEngine(tts)
                        } else {
                            _activeVoiceLabel.value = "TTS 초기화 실패"
                        }
                    }
                }
            }

            tts = runCatching {
                if (hasGoogleTts) {
                    TextToSpeech(appCtx, initListener, "com.google.android.tts")
                } else {
                    TextToSpeech(appCtx, initListener)
                }
            }.getOrElse {
                TextToSpeech(appCtx, initListener)
            }
        }
    }

    private fun configureEngine(engine: TextToSpeech?) {
        if (engine == null) return
        runCatching {
            engine.setAudioAttributes(navAudioAttributes)
            engine.language = Locale.KOREAN
            engine.setSpeechRate(1.02f)
            engine.setPitch(1.0f)

            val bestVoice = selectBestKoreanVoice(engine)
            if (bestVoice != null) {
                engine.voice = bestVoice
                val qualityTag = when {
                    bestVoice.quality >= Voice.QUALITY_VERY_HIGH -> "초고품질"
                    bestVoice.quality >= Voice.QUALITY_HIGH -> "고품질"
                    else -> "표준"
                }
                val modeTag = if (!bestVoice.isNetworkConnectionRequired) "오프라인 신경망" else "네트워크"
                _activeVoiceLabel.value = "무료 한국어 $qualityTag $modeTag TTS"
            } else {
                _activeVoiceLabel.value = "무료 한국어 기본 TTS"
            }

            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    abandonAudioFocus()
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    abandonAudioFocus()
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    abandonAudioFocus()
                }
            })

            ready = true
            val pending = pendingText
            pendingText = null
            if (!pending.isNullOrBlank()) {
                dispatchSpeak(engine, pending, "dta_tts_init")
            }
        }
    }

    private fun selectBestKoreanVoice(engine: TextToSpeech): Voice? {
        val voices = runCatching { engine.voices }.getOrNull() ?: return null
        val koreanVoices = voices.filter { v ->
            v.locale.language.equals("ko", ignoreCase = true) &&
                !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        }
        if (koreanVoices.isEmpty()) return null

        return koreanVoices.maxByOrNull { v ->
            var score = 0
            // 오프라인 로컬 신경망 보이스 최우선 (배터리 절약 + 터널/음영지역 무지연)
            if (!v.isNetworkConnectionRequired) score += 100
            when {
                v.quality >= Voice.QUALITY_VERY_HIGH -> score += 60
                v.quality >= Voice.QUALITY_HIGH -> score += 40
                v.quality >= Voice.QUALITY_NORMAL -> score += 20
            }
            val nameLower = v.name.lowercase(Locale.US)
            if (nameLower.contains("ism") || nameLower.contains("kod") ||
                nameLower.contains("koc") || nameLower.contains("neural") ||
                nameLower.contains("hd") || nameLower.contains("local")
            ) {
                score += 20
            }
            score
        }
    }

    private fun dispatchSpeak(engine: TextToSpeech, text: String, utteranceId: String) {
        requestAudioFocus()
        runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(navAudioAttributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener {}
                    .build()
                activeFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                )
            }
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                activeFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        }
    }

    fun shutdown() {
        abandonAudioFocus()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }
}
