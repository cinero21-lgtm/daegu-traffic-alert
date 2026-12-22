package com.daegu.trafficalert.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadFlowLearningEngineTest {
    @Test
    fun suppressesHabitualSlowArterialAndDetectsSurgeAgainstLearnedBaseline() {
        // 1) 평소에도 21km/h로 흐르는 도심 신호 구간을 4회 학습
        var prof: RoadFlowProfile? = null
        repeat(4) { prof = RoadFlowLearningEngine.updateProfile(prof, 21.0) }
        val normalDay = RoadFlowLearningEngine.assessWithBaseline("중앙대로", 19.0, prof)
        assertEquals(LearnedFlowState.FREE, normalDay.state)
        assertTrue(normalDay.isHabitualSlowSuppressed)

        // 2) 평소 58km/h로 달리는 신천대로가 36km/h(-38%)로 급락 -> 정체예정·급증 정확 감지
        var expProf: RoadFlowProfile? = null
        repeat(4) { expProf = RoadFlowLearningEngine.updateProfile(expProf, 58.0) }
        val surge = RoadFlowLearningEngine.assessWithBaseline("신천대로", 36.0, expProf)
        assertEquals(LearnedFlowState.SURGE_EXPECTED, surge.state)
        assertTrue(surge.dropFromBaselinePct >= 28)
    }
}
