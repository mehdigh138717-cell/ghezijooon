package ir.ghezijoon.app.data

import androidx.room.*

@Entity(tableName = "medications")
data class Medication(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val dosage: String = "",
    val amount: String = "",
    val times: String,
    val weekdays: Int = 127,
    val startDate: String,
    val endDate: String = "",
    val notes: String = "",
    val emoji: String = "💊",
    val enabled: Boolean = true
) {
    fun timeList(): List<String> = times.split(',').map { it.trim() }.filter { it.matches(Regex("\\d{2}:\\d{2}")) }.sorted()
    // Bit order follows the Persian week displayed in the UI: Saturday, Sunday, Monday ... Friday.
    fun activeOn(day: java.time.DayOfWeek): Boolean = (weekdays and (1 shl ((day.value + 1) % 7))) != 0
}

@Entity(tableName = "dose_logs", indices = [Index(value = ["occurrenceKey"], unique = true)])
data class DoseLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val medicationId: Long,
    val medicationName: String,
    val occurrenceKey: String,
    val scheduledAt: Long,
    val status: String,
    val actedAt: Long? = null,
    val note: String = ""
)

@Dao interface MedicationDao {
    @Query("SELECT * FROM medications ORDER BY enabled DESC, name COLLATE NOCASE") fun observeAll(): kotlinx.coroutines.flow.Flow<List<Medication>>
    @Query("SELECT * FROM medications WHERE id=:id LIMIT 1") suspend fun get(id: Long): Medication?
    @Query("SELECT * FROM medications WHERE enabled=1") suspend fun enabled(): List<Medication>
    @Insert suspend fun insert(m: Medication): Long
    @Update suspend fun update(m: Medication)
    @Delete suspend fun delete(m: Medication)
}

@Dao interface DoseDao {
    @Query("SELECT * FROM dose_logs WHERE scheduledAt >= :from AND scheduledAt < :until ORDER BY scheduledAt") fun observeRange(from: Long, until: Long): kotlinx.coroutines.flow.Flow<List<DoseLog>>
    @Query("SELECT * FROM dose_logs WHERE occurrenceKey=:key LIMIT 1") suspend fun byKey(key: String): DoseLog?
    @Query("SELECT * FROM dose_logs WHERE medicationId=:id ORDER BY scheduledAt DESC") fun observeMedication(id: Long): kotlinx.coroutines.flow.Flow<List<DoseLog>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(log: DoseLog): Long
    @Query("UPDATE dose_logs SET status=:status, actedAt=:at WHERE occurrenceKey=:key AND status='PENDING'") suspend fun transition(key: String, status: String, at: Long): Int
    @Query("SELECT * FROM dose_logs WHERE status='PENDING' AND scheduledAt >= :from ORDER BY scheduledAt") suspend fun pendingFrom(from: Long): List<DoseLog>
    @Query("SELECT * FROM dose_logs WHERE medicationId=:medicationId AND status='PENDING' AND scheduledAt >= :from") suspend fun pendingForMedication(medicationId: Long, from: Long): List<DoseLog>
    @Query("UPDATE dose_logs SET status='PENDING', actedAt=NULL WHERE occurrenceKey=:key AND status='CANCELLED'") suspend fun restorePending(key: String)
    @Query("UPDATE dose_logs SET medicationName=:name WHERE occurrenceKey=:key AND status='PENDING'") suspend fun renamePending(key: String, name: String): Int
    @Query("SELECT * FROM dose_logs WHERE status='PENDING' AND scheduledAt >= :from AND scheduledAt <= :until ORDER BY scheduledAt") suspend fun pendingBetween(from: Long, until: Long): List<DoseLog>
    @Query("UPDATE dose_logs SET note = CASE WHEN note='' THEN :entry ELSE note || '|' || :entry END WHERE occurrenceKey=:key AND status='PENDING'") suspend fun appendNote(key: String, entry: String): Int
}

@Database(entities = [Medication::class, DoseLog::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medicationDao(): MedicationDao
    abstract fun doseDao(): DoseDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun get(context: android.content.Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "ghezi-joon.db").build().also { INSTANCE = it }
        }
    }
}
