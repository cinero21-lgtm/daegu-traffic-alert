package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntuitiveVoiceScriptBuilderTest {
    @Test
    fun convertsDistanceToIntuitiveEtaMinutes() {
        // 3km at 60km/h -> 3분
        assertEquals(3, IntuitiveVoiceScriptBuilder.distanceToEtaMin(3.0, 60.0))
        // 매우 가까운 0.3km -> 최소 1분
        assertEquals(1, IntuitiveVoiceScriptBuilder.distanceToEtaMin(0.3, 40.0))
    }

    @Test
    fun producesActionFirstShortScriptWithoutSpeedJargon() {
        val clear = IntuitiveVoiceScriptBuilder.buildApproach("신천대로", "중동교 앞", CongestionLevel.FREE)
        assertEquals(VoiceSignalTone.GREEN_CLEAR, clear.tone)
        assertTrue(clear.spokenText.contains("그대로 진입하세요"))
        assertFalse(clear.spokenText.contains("킬로미터"))

        val jam = IntuitiveVoiceScriptBuilder.buildApproach("신천대로", "중동교 앞", CongestionLevel.MODERATE)
        assertEquals(VoiceSignalTone.AMBER_CAUTION, jam.tone)
        assertTrue(jam.spokenText.contains("우회하세요"))

        val crash = IntuitiveVoiceScriptBuilder.buildConfirmedIncident("경부고속도로", "추돌사고", 2.0, 60.0)
        assertEquals(VoiceSignalTone.RED_DANGER, crash.tone)
        assertTrue(crash.spokenText.contains("앞 2분 거리"))
        assertTrue(crash.spokenText.contains("속도 줄이세요"))
    }
}
