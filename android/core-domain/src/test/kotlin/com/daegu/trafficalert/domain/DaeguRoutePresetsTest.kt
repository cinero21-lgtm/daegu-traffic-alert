package com.daegu.trafficalert.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DaeguRoutePresetsTest {
    @Test
    fun `presets contain suseong-dalseo and buk-dong corridors with valid coordinates`() {
        assertEquals(2, DaeguRoutePresets.presets.size)
        val suseong = DaeguRoutePresets.findByArea("수성구 → 달서구")
        assertEquals("suseong_dalseo", suseong.id)
        assertTrue(suseong.routeAWaypoints.size >= 3)
        assertTrue(suseong.routeBWaypoints.size >= 3)

        val buk = DaeguRoutePresets.findByArea("북구(칠곡) → 동구")
        assertEquals("buk_dong", buk.id)
    }
}
