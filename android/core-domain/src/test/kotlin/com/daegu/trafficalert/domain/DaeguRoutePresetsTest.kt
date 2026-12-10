package com.daegu.trafficalert.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DaeguRoutePresetsTest {
    @Test
    fun `presets contain AM beomeo-to-buk and PM buk-to-beomeo corridors with valid coordinates`() {
        assertEquals(2, DaeguRoutePresets.presets.size)
        val am = DaeguRoutePresets.findByArea("오전 | 수성구(범어동) → 대구 북구")
        assertEquals("beomeo_to_buk_am", am.id)
        assertTrue(am.routeAWaypoints.size >= 4)
        assertTrue(am.routeBWaypoints.size >= 4)

        val pm = DaeguRoutePresets.findByArea("오후 | 대구 북구 → 수성구(범어동)")
        assertEquals("buk_to_beomeo_pm", pm.id)
    }
}
