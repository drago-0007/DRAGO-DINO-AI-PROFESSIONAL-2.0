package com.example.data

import com.example.domain.ControlMode
import com.example.domain.SessionOutcome
import com.example.domain.SessionRecord
import com.example.domain.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

class RoomSessionRepository(
    private val dao: SessionDao,
) : SessionRepository {

    override fun observeSessions(): Flow<Result<List<SessionRecord>>> {
        return dao.observeAll()
            .map { entities -> Result.success(entities.mapNotNull(::toDomainSafely)) }
            .catch { throwable -> emit(Result.failure(throwable)) }
    }

    override suspend fun recordSession(record: SessionRecord): Result<Unit> = try {
        val safeDuration = record.durationMs.coerceAtLeast(0L)
        val safeConfidence = if (record.averageConfidence.isNaN() || record.averageConfidence.isInfinite()) {
            0f
        } else {
            record.averageConfidence.coerceIn(0f, 1f)
        }
        dao.insert(
            SessionEntity(
                startedAtEpochMs = record.startedAtEpochMs,
                endedAtEpochMs = record.endedAtEpochMs.coerceAtLeast(record.startedAtEpochMs),
                durationMs = safeDuration,
                outcome = record.outcome.name,
                controlMode = record.controlMode.name,
                verifiedScore = record.verifiedScore?.takeIf { it >= 0 },
                averageConfidence = safeConfidence,
                framesAnalyzed = record.framesAnalyzed.coerceAtLeast(0),
                gesturesSent = record.gesturesSent.coerceAtLeast(0),
                errorCode = record.errorCode?.take(24),
            ),
        )
        Result.success(Unit)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    override suspend fun clearAllSessions(): Result<Unit> = try {
        dao.deleteAll()
        Result.success(Unit)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private fun toDomainSafely(entity: SessionEntity): SessionRecord? {
        if (entity.startedAtEpochMs <= 0L) return null
        val outcome = SessionOutcome.entries.firstOrNull { it.name == entity.outcome }
            ?: SessionOutcome.ERROR
        val mode = ControlMode.entries.firstOrNull { it.name == entity.controlMode }
            ?: ControlMode.MANUAL_ASSIST
        val safeConfidence = if (entity.averageConfidence.isNaN() || entity.averageConfidence.isInfinite()) {
            0f
        } else {
            entity.averageConfidence.coerceIn(0f, 1f)
        }
        return SessionRecord(
            id = entity.id,
            startedAtEpochMs = entity.startedAtEpochMs,
            endedAtEpochMs = entity.endedAtEpochMs.coerceAtLeast(entity.startedAtEpochMs),
            durationMs = entity.durationMs.coerceAtLeast(0L),
            outcome = outcome,
            controlMode = mode,
            verifiedScore = entity.verifiedScore?.takeIf { it >= 0 },
            averageConfidence = safeConfidence,
            framesAnalyzed = entity.framesAnalyzed.coerceAtLeast(0),
            gesturesSent = entity.gesturesSent.coerceAtLeast(0),
            errorCode = entity.errorCode,
        )
    }
}
