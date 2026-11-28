package ir.ghezijoon.app.data

import kotlinx.coroutines.flow.Flow
import ir.ghezijoon.app.domain.DoseStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MedicationRepository(private val meds: MedicationDao, private val doses: DoseDao) {
    fun observeMedications() = meds.observeAll()
    suspend fun getMedication(id: Long) = meds.get(id)
    suspend fun enabledMedications() = meds.enabled()
    suspend fun save(m: Medication): Long { if (m.id == 0L) return meds.insert(m); meds.update(m); return m.id }
    suspend fun delete(m: Medication) = meds.delete(m)
    fun observeLogs(from: Long, until: Long): Flow<List<DoseLog>> = doses.observeRange(from, until)
    fun observeMedicationLogs(id: Long) = doses.observeMedication(id)
    suspend fun ensurePending(m: Medication, at: Long): String {
        val key = "${m.id}_${at}"
        doses.insert(DoseLog(medicationId=m.id, medicationName=m.name, occurrenceKey=key, scheduledAt=at, status="PENDING"))
        doses.restorePending(key)
        // Keep upcoming doses in sync when the medication is renamed (INSERT IGNORE would keep the old name).
        doses.renamePending(key, m.name)
        return key
    }
    suspend fun logFor(key: String) = doses.byKey(key)
    suspend fun recordSnooze(key: String, minutes: Int): Boolean = doses.appendNote(key, "SNOOZE:${System.currentTimeMillis()}:$minutes") > 0
    suspend fun mark(key: String, status: String): Boolean {
        val current = doses.byKey(key)?.status ?: return false
        if (!DoseStatus.canTransition(current, status)) return false
        return doses.transition(key, status, System.currentTimeMillis()) > 0
    }
    suspend fun pendingFrom(at: Long) = doses.pendingFrom(at)
    suspend fun pendingBetween(from: Long, until: Long) = doses.pendingBetween(from, until)
    suspend fun cancelFutureForMedication(id: Long, at: Long) {
        doses.pendingForMedication(id, at).forEach { doses.transition(it.occurrenceKey, "CANCELLED", System.currentTimeMillis()) }
    }
    fun startOfToday(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
