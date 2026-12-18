package com.daegu.trafficalert.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import com.daegu.trafficalert.domain.ControlDecisionClassifier
import com.daegu.trafficalert.domain.ControlDecisionDraft
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "control_decision_logs")
data class ControlDecisionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val recordedAtMs: Long,
    val roadName: String,
    val forwardLinkCount: Int,
    val spaceMeanSpeedKmh: Int?,
    val ruleTagKo: String,
    val decisionReason: String,
)

@Dao
interface ControlDecisionLogDao {
    @Query("SELECT * FROM control_decision_logs ORDER BY recordedAtMs DESC, id DESC LIMIT 30")
    fun observeRecent(): Flow<List<ControlDecisionLogEntity>>

    @Query("SELECT * FROM control_decision_logs ORDER BY recordedAtMs DESC, id DESC LIMIT :limit")
    suspend fun latest(limit: Int): List<ControlDecisionLogEntity>

    @Insert
    suspend fun insert(row: ControlDecisionLogEntity)

    @Query(
        "DELETE FROM control_decision_logs WHERE id NOT IN " +
            "(SELECT id FROM control_decision_logs ORDER BY recordedAtMs DESC, id DESC LIMIT 30)"
    )
    suspend fun trimToLatest30()
}

class ControlDecisionLogRepository(private val dao: ControlDecisionLogDao) {
    fun observeRecent(): Flow<List<ControlDecisionLogEntity>> = dao.observeRecent()

    suspend fun append(next: ControlDecisionDraft) {
        val previous = dao.latest(1).firstOrNull()?.toDraft()
        if (!ControlDecisionClassifier.shouldRecord(previous, next)) return
        dao.insert(
            ControlDecisionLogEntity(
                recordedAtMs = next.recordedAtMs,
                roadName = next.roadName,
                forwardLinkCount = next.forwardLinkCount,
                spaceMeanSpeedKmh = next.spaceMeanSpeedKmh,
                ruleTagKo = next.ruleTagKo,
                decisionReason = next.decisionReason,
            )
        )
        dao.trimToLatest30()
    }

    private fun ControlDecisionLogEntity.toDraft() = ControlDecisionDraft(
        recordedAtMs = recordedAtMs,
        roadName = roadName,
        forwardLinkCount = forwardLinkCount,
        spaceMeanSpeedKmh = spaceMeanSpeedKmh,
        ruleTagKo = ruleTagKo,
        decisionReason = decisionReason,
    )
}
