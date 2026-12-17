package com.daegu.trafficalert.fcm

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * 주행 중 시선 분산을 막기 위한 짧은 한국어 TTS 음성 경보 안내기.
 * - [확정 돌발] 및 [추정 정체] 코리더 경보를 10초 이내 음성으로 송출한다.
 * - 최소 10초 간격 중복 발화 방지 및 미지원 단말 안전 폴백.
 */
object DrivingTtsAnnouncer {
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

    fun setEnabled(isEnabled: Boolean) {
        enabled = isEnabled
        if (!isEnabled) {
            runCatching { tts?.stop() }
        }
    }

    fun isEnabled(): Boolean = enabled

    fun speak(context: Context, text: String) {
        if (!enabled || text.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - lastSpokenAtMs < 10_000L) return
        lastSpokenAtMs = now

        val engine = tts
        if (engine != null && ready) {
            runCatching {
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "dta_corridor_${now}")
            }
            return
        }

        pendingText = text
        if (tts == null) {
            val appCtx = context.applicationContext
            runCatching {
                tts = TextToSpeech(appCtx) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        runCatching {
                            tts?.language = Locale.KOREAN
                            tts?.setSpeechRate(1.05f)
                            ready = true
                            val pending = pendingText
                            pendingText = null
                            if (enabled && !pending.isNullOrBlank()) {
                                tts?.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "dta_corridor_init")
                            }
                        }
                    }
                }
            }
        }
    }
}
