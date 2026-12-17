package com.daegu.trafficalert.monitor

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class BriefingTrigger {
    APPROACHING,
    GRADE_WORSENED,
    INCIDENT,
    MANUAL,
}

/**
 * 주행 관제 전용 음성 브리핑(TTS) 매니저.
 * - Android 기본 TextToSpeech(Locale.KOREAN) + 로컬 고품질 신경망 보이스 자동 선택
 * - AudioFocusRequest(USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
 *   요청 후 발화 종료/오류 시 반드시 abandonAudioFocusRequest 수행
 * - 통화 중 차단, 정차 중(0~5km/h) 자동 반복 억제, 동일 구간·등급 쿨다운(기본 5분, 설정 가능) 관리
 */
class VoiceBriefingManager(
    context: Context,
    @Volatile var cooldownMinutes: Int = 5,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val cooldownMap = ConcurrentHashMap<String, Long>()
    private val pendingQueue = ArrayDeque<Pair<String, Int>>()
    private val initLock = Any()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var isReady: Boolean = false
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
        }
    }

    private fun configureEngine(engine: TextToSpeech?) {
        if (engine == null) return
        runCatching {
            engine.setAudioAttributes(navAudioAttributes)
            engine.language = Locale.KOREAN
            engine.setSpeechRate(1.02f)
            engine.setPitch(1.0f)
            pickBestLocalKoreanVoice(engine)?.let { engine.voice = it }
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
            isReady = true
            flushPendingQueue()
        }
    }

    private fun pickBestLocalKoreanVoice(engine: TextToSpeech): Voice? {
        val voices = runCatching { engine.voices }.getOrNull() ?: return null
        return voices.filter { v ->
            v.locale.language.equals("ko", ignoreCase = true) &&
                !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        }.maxByOrNull { v ->
            var s = 0
            if (!v.isNetworkConnectionRequired) s += 100
            if (v.quality >= Voice.QUALITY_VERY_HIGH) s += 60 else if (v.quality >= Voice.QUALITY_HIGH) s += 40
            s
        }
    }

    fun remainingCooldownSec(nowMs: Long = System.currentTimeMillis()): Int {
        if (lastAutoSpokenAtMs <= 0L) return 0
        val remainMs = (cooldownMinutes * 60_000L) - (nowMs - lastAutoSpokenAtMs)
        return (remainMs / 1000L).toInt().coerceAtLeast(0)
    }

    fun speakIfAllowed(
        trigger: BriefingTrigger,
        dedupKey: String,
        message: String,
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

        // 2) 수동 요청이 아니면 정차(0~5km/h 15초+) 억제 및 동일 구간·등급 쿨다운 검사
        if (trigger != BriefingTrigger.MANUAL) {
            val isStationary = speedKmh <= 5.0 && stationaryDurationMs >= 15_000L
            if (isStationary && trigger != BriefingTrigger.INCIDENT) {
                return false
            }
            val lastForKey = cooldownMap[dedupKey]
            val cooldownMs = cooldownMinutes.coerceAtLeast(1) * 60_000L
            if (lastForKey != null && (nowMs - lastForKey) < cooldownMs) {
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
        enqueueOrSpeak(message, queueMode)
        return true
    }

    fun buildApproachText(
        roadName: String,
        directionKo: String,
        spotHint: String,
        gradeKo: String,
        speedKmh: Int?,
    ): String {
        val spdText = if (speedKmh != null && speedKmh > 0) " 현재 시속 ${speedKmh}킬로미터입니다." else ""
        return "잠시 후 진입 예정인 $roadName $directionKo 방향, $spotHint $gradeKo 중입니다.$spdText"
    }

    fun buildGradeWorsenedText(
        roadName: String,
        prevGradeKo: String,
        newGradeKo: String,
        speedKmh: Int?,
    ): String {
        val spdText = if (speedKmh != null && speedKmh > 0) " 현재 시속 ${speedKmh}킬로미터입니다." else ""
        return "$roadName 전방 구간이 $prevGradeKo 에서 $newGradeKo 상태로 악화되었습니다.$spdText"
    }

    private fun enqueueOrSpeak(text: String, queueMode: Int) {
        val engine = tts
        if (engine == null || !isReady) {
            synchronized(pendingQueue) {
                if (queueMode == TextToSpeech.QUEUE_FLUSH) pendingQueue.clear()
                if (pendingQueue.size >= 3) pendingQueue.removeFirst()
                pendingQueue.addLast(text to queueMode)
            }
            if (engine == null) initTts()
            return
        }
        if (!requestAudioFocus()) return
        runCatching {
            engine.speak(text, queueMode, null, "vbm_${System.currentTimeMillis()}")
        }.onFailure {
            abandonAudioFocus()
        }
    }

    private fun flushPendingQueue() {
        val items = synchronized(pendingQueue) {
            val copy = pendingQueue.toList()
            pendingQueue.clear()
            copy
        }
        for ((text, mode) in items) {
            enqueueOrSpeak(text, mode)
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
        abandonAudioFocus()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        isReady = false
    }
}
