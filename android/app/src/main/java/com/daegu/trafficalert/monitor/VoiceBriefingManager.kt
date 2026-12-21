package com.daegu.trafficalert.monitor

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.daegu.trafficalert.domain.IntuitiveBriefing
import com.daegu.trafficalert.domain.VoiceSignalTone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class BriefingTrigger {
    APPROACHING,
    GRADE_WORSENED,
    INCIDENT,
    MANUAL,
}

enum class VoicePersona(val labelKo: String, val speechRate: Float, val pitch: Float) {
    NATURAL_FEMALE_HD("자연스러운 여성(HD)", 0.97f, 1.02f),
    CALM_MALE_HD("차분한 남성(HD)", 0.96f, 0.94f),
    OFFLINE_FAST("오프라인 절전", 1.02f, 1.00f),
}

/**
 * 직관적 주행 관제 전용 음성 브리핑(TTS + 0.4초 이어콘 신호등 차임) 매니저.
 * - 말하기 직전 0.3~0.4초 신호음(초록 1음 / 주황 2음 / 빨강 3음)으로 언어 해석 전 위험도 즉각 인지
 * - Android TextToSpeech(Locale.KOREAN) + 오프라인 로컬 신경망 보이스 자동 선택
 * - AudioFocusRequest(USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
 *   요청 후 발화 종료/오류 시 반드시 abandonAudioFocusRequest 수행
 * - 통화 중 차단, 정차(0~5km/h) 억제, 5분 쿨다운 관리
 */
class VoiceBriefingManager(
    context: Context,
    @Volatile var cooldownMinutes: Int = 5,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cooldownMap = ConcurrentHashMap<String, Long>()
    private val pendingQueue = ArrayDeque<Triple<String, Int, VoiceSignalTone>>()
    private val initLock = Any()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _activeTone = MutableStateFlow(VoiceSignalTone.GREEN_CLEAR)
    val activeTone: StateFlow<VoiceSignalTone> = _activeTone.asStateFlow()

    private val _persona = MutableStateFlow(VoicePersona.NATURAL_FEMALE_HD)
    val persona: StateFlow<VoicePersona> = _persona.asStateFlow()

    private val _activeVoiceLabel = MutableStateFlow("한국어 HD 신경망 TTS")
    val activeVoiceLabel: StateFlow<String> = _activeVoiceLabel.asStateFlow()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var isReady: Boolean = false
    @Volatile
    private var enTts: TextToSpeech? = null
    @Volatile
    private var isEnReady: Boolean = false
    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var lastAutoSpokenAtMs: Long = 0L
    @Volatile
    var lastBriefingText: String = ""
        private set

    private val navAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    init {
        initTts()
    }

    private fun initTts() {
        synchronized(initLock) {
            if (tts != null) return
            val hasGoogle = runCatching {
                appContext.packageManager.getPackageInfo("com.google.android.tts", 0)
                true
            }.getOrDefault(false)

            val listener = TextToSpeech.OnInitListener { status ->
                if (status == TextToSpeech.SUCCESS) {
                    configureEngine(tts)
                } else {
                    runCatching { tts?.shutdown() }
                    tts = null
                    tts = TextToSpeech(appContext) { fallback ->
                        if (fallback == TextToSpeech.SUCCESS) configureEngine(tts)
                    }
                }
            }
            tts = runCatching {
                if (hasGoogle) TextToSpeech(appContext, listener, "com.google.android.tts")
                else TextToSpeech(appContext, listener)
            }.getOrElse {
                TextToSpeech(appContext, listener)
            }

            // 긴급 교통상황(사고·도로공사·정체예상) 영어 여성 아나운서 전용 TTS 초기화
            val enListener = TextToSpeech.OnInitListener { status ->
                if (status == TextToSpeech.SUCCESS) {
                    configureEnglishFemaleEngine(enTts)
                }
            }
            enTts = runCatching {
                if (hasGoogle) TextToSpeech(appContext, enListener, "com.google.android.tts")
                else TextToSpeech(appContext, enListener)
            }.getOrElse {
                TextToSpeech(appContext, enListener)
            }
        }
    }

    private fun configureEnglishFemaleEngine(engine: TextToSpeech?) {
        if (engine == null) return
        runCatching {
            engine.setAudioAttributes(navAudioAttributes)
            engine.language = Locale.US
            engine.setSpeechRate(0.95f)
            engine.setPitch(1.06f)
            val voices = runCatching { engine.voices }.getOrNull().orEmpty()
            val enFemale = voices
                .filter { v ->
                    v.locale.language.equals("en", ignoreCase = true) &&
                        !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                }
                .maxByOrNull { v ->
                    var s = 0
                    val n = v.name.lowercase(Locale.US)
                    if (v.locale.country.equals("US", ignoreCase = true)) s += 40
                    if (v.quality >= Voice.QUALITY_VERY_HIGH) s += 80
                    else if (v.quality >= Voice.QUALITY_HIGH) s += 55
                    if (v.isNetworkConnectionRequired) s += 45
                    if (n.contains("female") || n.contains("sfg") || n.contains("tpf") || n.contains("iob") || n.contains("f0")) s += 60
                    if (n.contains("male") || n.contains("iom") || n.contains("tpd") || n.contains("m0")) s -= 80
                    s
                }
            if (enFemale != null) {
                engine.voice = enFemale
            }
            isEnReady = true
        }
    }

    fun cyclePersona(): VoicePersona {
        val next = when (_persona.value) {
            VoicePersona.NATURAL_FEMALE_HD -> VoicePersona.CALM_MALE_HD
            VoicePersona.CALM_MALE_HD -> VoicePersona.OFFLINE_FAST
            VoicePersona.OFFLINE_FAST -> VoicePersona.NATURAL_FEMALE_HD
        }
        _persona.value = next
        tts?.let { applyPersonaVoice(it, next) }
        return next
    }

    private fun configureEngine(engine: TextToSpeech?) {
        if (engine == null) return
        runCatching {
            engine.setAudioAttributes(navAudioAttributes)
            engine.language = Locale.KOREAN
            applyPersonaVoice(engine, _persona.value)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                }
                override fun onDone(utteranceId: String?) {
                    _isSpeaking.value = false
                    abandonAudioFocus()
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _isSpeaking.value = false
                    abandonAudioFocus()
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    _isSpeaking.value = false
                    abandonAudioFocus()
                }
            })
            isReady = true
            flushPendingQueue()
        }
    }

    private fun applyPersonaVoice(engine: TextToSpeech, persona: VoicePersona) {
        runCatching {
            engine.setSpeechRate(persona.speechRate)
            engine.setPitch(persona.pitch)
            val best = pickHumanLikeKoreanVoice(engine, persona)
            if (best != null) {
                engine.voice = best
                val netTag = if (best.isNetworkConnectionRequired) "클라우드 신경망" else "로컬 신경망"
                _activeVoiceLabel.value = "${persona.labelKo} · $netTag"
            } else {
                _activeVoiceLabel.value = persona.labelKo
            }
        }
    }

    /**
     * 사람에 가장 가까운 자연스러운 한국어 신경망(HD/Network Neural) 보이스 우선 선택.
     * - NATURAL_FEMALE_HD / CALM_MALE_HD: LTE/5G 환경에서 품질이 월등히 자연스러운 신경망 보이스(ism/kod/koc/SMTf/SMTm) 최우선
     * - OFFLINE_FAST: 터널·배터리 절전용 오프라인 로컬 보이스 최우선
     */
    private fun pickHumanLikeKoreanVoice(engine: TextToSpeech, persona: VoicePersona): Voice? {
        val voices = runCatching { engine.voices }.getOrNull() ?: return null
        val koVoices = voices.filter { v ->
            v.locale.language.equals("ko", ignoreCase = true) &&
                !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        }
        if (koVoices.isEmpty()) return null

        return koVoices.maxByOrNull { v ->
            var s = 0
            val n = v.name.lowercase(Locale.US)
            when {
                v.quality >= Voice.QUALITY_VERY_HIGH -> s += 80
                v.quality >= Voice.QUALITY_HIGH -> s += 55
                v.quality >= Voice.QUALITY_NORMAL -> s += 20
            }
            when (persona) {
                VoicePersona.NATURAL_FEMALE_HD -> {
                    if (v.isNetworkConnectionRequired) s += 50 // 클라우드 신경망이 가장 사람 목소리에 가까움
                    if (n.contains("ism") || n.contains("kod") || n.contains("smtf") || n.contains("female") || n.contains("f0")) s += 45
                    if (n.contains("neural") || n.contains("wavenet") || n.contains("hd")) s += 30
                }
                VoicePersona.CALM_MALE_HD -> {
                    if (v.isNetworkConnectionRequired) s += 50
                    if (n.contains("koc") || n.contains("smtm") || n.contains("male") || n.contains("m0")) s += 50
                    if (n.contains("neural") || n.contains("wavenet") || n.contains("hd")) s += 30
                }
                VoicePersona.OFFLINE_FAST -> {
                    if (!v.isNetworkConnectionRequired) s += 120
                    if (n.contains("ism") || n.contains("local")) s += 30
                }
            }
            s
        }
    }

    fun remainingCooldownSec(nowMs: Long = System.currentTimeMillis()): Int {
        if (lastAutoSpokenAtMs <= 0L) return 0
        val remainMs = (cooldownMinutes * 60_000L) - (nowMs - lastAutoSpokenAtMs)
        return (remainMs / 1000L).toInt().coerceAtLeast(0)
    }

    fun speakBriefingIfAllowed(
        trigger: BriefingTrigger,
        dedupKey: String,
        briefing: IntuitiveBriefing,
        speedKmh: Double,
        stationaryDurationMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = speakIfAllowed(
        trigger = trigger,
        dedupKey = dedupKey,
        message = briefing.spokenText,
        tone = briefing.tone,
        speedKmh = speedKmh,
        stationaryDurationMs = stationaryDurationMs,
        nowMs = nowMs,
    )

    /**
     * 교통사고·도로공사 등으로 긴급 정체가 예상될 때:
     * 1) 긴급 알림음 재생 -> 2) 영어 여성 아나운서 음성으로 "Traffic situation detected." 발화
     * -> 3) 이어서 한국어 상세 위치·우회 관제 안내를 발화한다.
     */
    fun speakUrgentEnglishFemaleAlert(
        dedupKey: String,
        koreanDetail: String,
        speedKmh: Double,
        stationaryDurationMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
            return false
        }
        val lastForKey = cooldownMap[dedupKey]
        val cooldownMs = cooldownMinutes.coerceAtLeast(1) * 60_000L
        if (lastForKey != null && (nowMs - lastForKey) < cooldownMs) {
            return false
        }
        cooldownMap[dedupKey] = nowMs
        lastAutoSpokenAtMs = nowMs
        lastBriefingText = "Traffic situation detected. $koreanDetail"
        _activeTone.value = VoiceSignalTone.RED_DANGER

        if (!requestAudioFocus()) return false
        _isSpeaking.value = true

        // 1) 긴급 알림음 2연음 재생
        playToneSequence(
            listOf(
                ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD to 150,
                ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD to 150,
            )
        )

        // 2) 380ms 후 영어 여성 아나운서로 "Traffic situation detected." 발화
        mainHandler.postDelayed({
            val enEngine = enTts
            if (enEngine != null && isEnReady) {
                runCatching {
                    enEngine.speak("Traffic situation detected.", TextToSpeech.QUEUE_FLUSH, null, "vbm_en_${System.currentTimeMillis()}")
                }
            }
            // 3) 이어서 한국어 상세 안내 발화
            if (koreanDetail.isNotBlank()) {
                mainHandler.postDelayed({
                    val koEngine = tts
                    if (koEngine != null && isReady) {
                        runCatching {
                            koEngine.speak(koreanDetail, TextToSpeech.QUEUE_FLUSH, null, "vbm_ko_${System.currentTimeMillis()}")
                        }.onFailure {
                            _isSpeaking.value = false
                            abandonAudioFocus()
                        }
                    } else {
                        _isSpeaking.value = false
                        abandonAudioFocus()
                    }
                }, 1750L)
            } else {
                mainHandler.postDelayed({
                    _isSpeaking.value = false
                    abandonAudioFocus()
                }, 1800L)
            }
        }, 380L)
        return true
    }

    fun speakIfAllowed(
        trigger: BriefingTrigger,
        dedupKey: String,
        message: String,
        tone: VoiceSignalTone = VoiceSignalTone.AMBER_CAUTION,
        speedKmh: Double,
        stationaryDurationMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (message.isBlank()) return false

        // 1) 통화 중 절대 차단
        val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
            return false
        }

        // 2) 수동 요청이 아니면 3분 이상 장기 주차 정차 억제 (신호대기 중에는 전방 정체/예상 안내 허용) 및 쿨다운 검사
        if (trigger != BriefingTrigger.MANUAL) {
            val isParkedStationary = speedKmh <= 3.0 && stationaryDurationMs >= 180_000L
            if (isParkedStationary && trigger != BriefingTrigger.INCIDENT) {
                return false
            }
            val lastForKey = cooldownMap[dedupKey]
            val cooldownMs = cooldownMinutes.coerceAtLeast(1) * 60_000L
            if (lastForKey != null && (nowMs - lastForKey) < cooldownMs) {
                return false
            }
            // 동일 문구 반복 송출 절대 차단 (10분 이내 같은 문장 재발화 금지)
            if (message == lastBriefingText && (nowMs - lastAutoSpokenAtMs) < cooldownMs) {
                return false
            }
            cooldownMap[dedupKey] = nowMs
            lastAutoSpokenAtMs = nowMs
        }

        val queueMode = when (trigger) {
            BriefingTrigger.MANUAL, BriefingTrigger.INCIDENT -> TextToSpeech.QUEUE_FLUSH
            BriefingTrigger.APPROACHING, BriefingTrigger.GRADE_WORSENED -> TextToSpeech.QUEUE_ADD
        }

        lastBriefingText = message
        _activeTone.value = tone
        enqueueOrSpeak(message, queueMode, tone)
        return true
    }

    /**
     * 귀로 듣는 신호등 (0.3~0.4초 이어콘 차임) 재생 후 TTS 발화.
     */
    private fun playEarconAndSpeak(engine: TextToSpeech, text: String, queueMode: Int, tone: VoiceSignalTone) {
        if (!requestAudioFocus()) return
        _isSpeaking.value = true
        val delayMs = when (tone) {
            VoiceSignalTone.GREEN_CLEAR -> {
                playToneSequence(listOf(ToneGenerator.TONE_PROP_BEEP to 140))
                220L
            }
            VoiceSignalTone.AMBER_CAUTION -> {
                playToneSequence(listOf(ToneGenerator.TONE_PROP_BEEP2 to 220))
                300L
            }
            VoiceSignalTone.RED_DANGER -> {
                playToneSequence(
                    listOf(
                        ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD to 140,
                        ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD to 140,
                    )
                )
                380L
            }
        }
        mainHandler.postDelayed({
            runCatching {
                engine.speak(text, queueMode, null, "vbm_${System.currentTimeMillis()}")
            }.onFailure {
                _isSpeaking.value = false
                abandonAudioFocus()
            }
        }, delayMs)
    }

    private fun playToneSequence(beeps: List<Pair<Int, Int>>) {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            var offsetMs = 0L
            for ((toneType, durMs) in beeps) {
                mainHandler.postDelayed({
                    runCatching { tg.startTone(toneType, durMs) }
                }, offsetMs)
                offsetMs += durMs + 60L
            }
            mainHandler.postDelayed({
                runCatching { tg.release() }
            }, offsetMs + 150L)
        }
    }

    private fun enqueueOrSpeak(text: String, queueMode: Int, tone: VoiceSignalTone) {
        val engine = tts
        if (engine == null || !isReady) {
            synchronized(pendingQueue) {
                if (queueMode == TextToSpeech.QUEUE_FLUSH) pendingQueue.clear()
                if (pendingQueue.size >= 3) pendingQueue.removeFirst()
                pendingQueue.addLast(Triple(text, queueMode, tone))
            }
            if (engine == null) initTts()
            return
        }
        playEarconAndSpeak(engine, text, queueMode, tone)
    }

    private fun flushPendingQueue() {
        val items = synchronized(pendingQueue) {
            val copy = pendingQueue.toList()
            pendingQueue.clear()
            copy
        }
        for ((text, mode, tone) in items) {
            enqueueOrSpeak(text, mode, tone)
        }
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        return runCatching {
            val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(navAudioAttributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener {}
                    .build()
                activeFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
            res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }.getOrDefault(false)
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

    fun release() {
        _isSpeaking.value = false
        abandonAudioFocus()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        runCatching {
            enTts?.stop()
            enTts?.shutdown()
        }
        tts = null
        enTts = null
        isReady = false
        isEnReady = false
    }
}
