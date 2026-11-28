package ir.ghezijoon.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import ir.ghezijoon.app.MainActivity
import ir.ghezijoon.app.data.Medication
import ir.ghezijoon.app.data.MedicationRepository
import ir.ghezijoon.app.domain.ScheduleCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** All medication, snooze, follow-up and diagnostic alarms go through AlarmManager here. */
class ReminderScheduler(private val context: Context, private val repo: MedicationRepository) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(AlarmManager::class.java)
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    suspend fun scheduleMedication(m: Medication, days: Int = HORIZON_DAYS) = withContext(Dispatchers.IO) {
        val from = System.currentTimeMillis()
        if (!m.enabled) {
            // Disable/delete must remove even a snooze attached to an already-due occurrence.
            repo.pendingFrom(Long.MIN_VALUE).filter { it.medicationId == m.id }.forEach { cancel(it.occurrenceKey) }
            repo.cancelFutureForMedication(m.id, from)
            return@withContext
        }
        repo.pendingFrom(from).filter { it.medicationId == m.id }.forEach { cancelDoseAlarm(it.occurrenceKey) }
        repo.cancelFutureForMedication(m.id, from)
        scheduleWindow(m, days)
    }

    suspend fun extendWindow(medicationId: Long) = withContext(Dispatchers.IO) {
        val medication = repo.getMedication(medicationId) ?: return@withContext
        if (medication.enabled) scheduleWindow(medication, HORIZON_DAYS)
    }

    private suspend fun scheduleWindow(m: Medication, days: Int) {
        val now = System.currentTimeMillis()
        ScheduleCalculator.occurrences(m, LocalDate.now(), days, ZoneId.systemDefault(), now).forEach { at ->
            val key = repo.ensurePending(m, at)
            scheduleDose(at, key, m.name)
        }
    }

    suspend fun scheduleAll() = withContext(Dispatchers.IO) {
        // Idempotently reapply upcoming base alarms; do not erase persisted snoozes on app launch.
        repo.enabledMedications().forEach { scheduleWindow(it, HORIZON_DAYS) }
        restoreAuxiliaryAlarms()
    }

    /** Cancel every alarm associated with a dose without changing its medication schedule. */
    fun cancel(key: String) {
        cancelPending(TYPE_DOSE, key)
        cancelPending(TYPE_SNOOZE, key)
        cancelPending(TYPE_FOLLOW_UP, key)
        prefs.edit().remove(snoozeAtKey(key)).remove(snoozeNameKey(key))
            .remove(followUpAtKey(key)).remove(followUpNameKey(key)).remove(followUpCountKey(key)).commit()
        AlarmDiagnostics.record(appContext, "alarm_canceled", key)
    }

    suspend fun scheduleSnooze(key: String, name: String, minutes: Int = 10): Long? = withContext(Dispatchers.IO) {
        if (minutes !in ALLOWED_SNOOZE_MINUTES) {
            AlarmDiagnostics.record(appContext, "snooze_rejected", key, "minutes=$minutes")
            return@withContext null
        }
        val dose = repo.logFor(key)
        if (dose?.status != "PENDING") {
            AlarmDiagnostics.record(appContext, "snooze_rejected_dose_not_pending", key, "status=${dose?.status ?: "missing"}")
            return@withContext null
        }
        val at = System.currentTimeMillis() + minutes * 60_000L
        // The snoozed alert replaces the normal follow-up window; the next follow-up is set only if this alert is unanswered.
        val historySaved = repo.recordSnooze(key, minutes)
        if (!historySaved) {
            AlarmDiagnostics.record(appContext, "snooze_rejected_dose_not_pending", key, "status_changed_before_write=true")
            return@withContext null
        }
        clearFollowUp(key)
        prefs.edit().remove(followUpCountKey(key)).commit() // a fresh snooze starts a fresh re-alert budget
        val saved = prefs.edit().putLong(snoozeAtKey(key), at).putString(snoozeNameKey(key), name).commit()
        if (!saved) AlarmDiagnostics.record(appContext, "snooze_persist_failed", key)
        scheduleAlarm(TYPE_SNOOZE, at, key, name)
        AlarmDiagnostics.record(appContext, "snooze_scheduled", key, "at=$at minutes=$minutes historySaved=true")
        at
    }

    fun clearSnooze(key: String) {
        cancelPending(TYPE_SNOOZE, key)
        prefs.edit().remove(snoozeAtKey(key)).remove(snoozeNameKey(key)).commit()
    }

    /**
     * Re-alert every 15 minutes while the dose remains unanswered, at most [MAX_FOLLOW_UPS] times;
     * the dose stays PENDING afterwards. Returns false when the limit was reached.
     */
    fun scheduleFollowUp(key: String, name: String, delayMinutes: Int = FOLLOW_UP_MINUTES): Boolean {
        val used = prefs.getInt(followUpCountKey(key), 0)
        if (used >= MAX_FOLLOW_UPS) {
            clearFollowUp(key)
            AlarmDiagnostics.record(appContext, "follow_up_limit_reached", key, "max=$MAX_FOLLOW_UPS dose_remains_pending=true")
            return false
        }
        val at = System.currentTimeMillis() + delayMinutes * 60_000L
        prefs.edit().putLong(followUpAtKey(key), at).putString(followUpNameKey(key), name).putInt(followUpCountKey(key), used + 1).commit()
        scheduleAlarm(TYPE_FOLLOW_UP, at, key, name)
        AlarmDiagnostics.record(appContext, "follow_up_scheduled", key, "at=$at minutes=$delayMinutes n=${used + 1}/$MAX_FOLLOW_UPS")
        return true
    }

    /**
     * After reboot/app update: doses that came due while the phone was off and are still unanswered
     * (and have no snooze/follow-up of their own) ring again shortly, instead of silently staying "بی‌پاسخ".
     */
    suspend fun recoverMissedDoses() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        repo.pendingBetween(now - MISSED_WINDOW_MINUTES * 60_000L, now).forEach { log ->
            val key = log.occurrenceKey
            if (prefs.contains(snoozeAtKey(key)) || prefs.contains(followUpAtKey(key))) return@forEach
            if (repo.getMedication(log.medicationId)?.enabled != true) return@forEach
            scheduleAlarm(TYPE_DOSE, now + 10_000L, key, log.medicationName)
            AlarmDiagnostics.record(appContext, "missed_dose_recovered", key, "scheduledAt=${log.scheduledAt}")
        }
    }

    fun clearFollowUp(key: String) {
        cancelPending(TYPE_FOLLOW_UP, key)
        prefs.edit().remove(followUpAtKey(key)).remove(followUpNameKey(key)).commit()
    }

    /** A real 60-second AlarmManager alarm using the same receiver/service path as medication alarms. */
    fun scheduleTestAlarm(): String {
        val key = "TEST_${System.currentTimeMillis()}"
        val at = System.currentTimeMillis() + 60_000L
        prefs.edit().putLong(testAtKey(key), at).commit()
        scheduleAlarm(TYPE_TEST, at, key, "تست یادآوری قزی جون")
        AlarmDiagnostics.record(appContext, "test_alarm_scheduled", key, "at=$at delay_seconds=60")
        return key
    }

    fun isTestKey(key: String): Boolean = key.startsWith("TEST_")

    fun clearTest(key: String) {
        cancelPending(TYPE_TEST, key)
        prefs.edit().remove(testAtKey(key)).commit()
    }

    fun exactAlarmPermissionGranted(): Boolean = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    /** Reapply persistent snooze/follow-up alarms after reboot and system time/zone changes. */
    fun restoreAuxiliaryAlarms() {
        val all = prefs.all
        all.keys.filter { it.startsWith(SNOOZE_AT_PREFIX) }.forEach { nameKey ->
            val key = nameKey.removePrefix(SNOOZE_AT_PREFIX)
            val at = prefs.getLong(nameKey, 0L)
            val name = prefs.getString(snoozeNameKey(key), "دارو") ?: "دارو"
            if (at > 0L) scheduleAlarm(TYPE_SNOOZE, at, key, name)
        }
        all.keys.filter { it.startsWith(FOLLOW_UP_AT_PREFIX) }.forEach { nameKey ->
            val key = nameKey.removePrefix(FOLLOW_UP_AT_PREFIX)
            val at = prefs.getLong(nameKey, 0L)
            val name = prefs.getString(followUpNameKey(key), "دارو") ?: "دارو"
            if (at > 0L) scheduleAlarm(TYPE_FOLLOW_UP, at, key, name)
        }
        all.keys.filter { it.startsWith(TEST_AT_PREFIX) }.forEach { nameKey ->
            val key = nameKey.removePrefix(TEST_AT_PREFIX)
            val at = prefs.getLong(nameKey, 0L)
            if (at > 0L) scheduleAlarm(TYPE_TEST, at, key, "تست یادآوری قزی جون")
        }
    }

    private suspend fun scheduleDose(at: Long, key: String, name: String) {
        cancelLegacyDoseAlarm(key)
        scheduleAlarm(TYPE_DOSE, at, key, name)
    }

    /** Remove the pre-refactor PendingIntent identity after upgrade so it cannot duplicate the new alarm. */
    private fun cancelLegacyDoseAlarm(key: String) {
        val old = PendingIntent.getBroadcast(
            appContext, key.hashCode(),
            Intent(appContext, AlarmReceiver::class.java).setAction("DOSE:$key"),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        try {
            manager.cancel(old)
            old.cancel()
            AlarmDiagnostics.record(appContext, "legacy_alarm_identity_canceled", key)
        } catch (e: Exception) { AlarmDiagnostics.error(appContext, "legacy_alarm_cancel_failed", key, e) }
    }

    private fun scheduleAlarm(type: String, requestedAt: Long, key: String, name: String) {
        val at = if (requestedAt <= System.currentTimeMillis()) System.currentTimeMillis() + 1_000L else requestedAt
        val operation = alarmPendingIntent(type, key, PendingIntent.FLAG_UPDATE_CURRENT, name) ?: return
        try {
            if (exactAlarmPermissionGranted()) {
                val show = PendingIntent.getActivity(
                    appContext, SHOW_ALARM_REQUEST,
                    Intent(appContext, MainActivity::class.java).setAction("ir.ghezijoon.app.OPEN_ALARMS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), operation)
                AlarmDiagnostics.record(appContext, "alarm_scheduled", key, "type=$type at=$at exact=true method=setAlarmClock name=$name")
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                AlarmDiagnostics.record(appContext, "alarm_scheduled_inexact_fallback", key, "type=$type at=$at exact_permission=false")
            }
        } catch (e: SecurityException) {
            AlarmDiagnostics.error(appContext, "exact_alarm_unavailable", key, e)
            try {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                AlarmDiagnostics.record(appContext, "alarm_scheduled_inexact_fallback", key, "type=$type at=$at after_security_exception")
            } catch (fallback: Exception) {
                AlarmDiagnostics.error(appContext, "alarm_fallback_failed", key, fallback)
            }
        } catch (e: Exception) {
            AlarmDiagnostics.error(appContext, "alarm_schedule_failed", key, e)
        }
    }

    private fun cancelDoseAlarm(key: String) {
        cancelPending(TYPE_DOSE, key)
        AlarmDiagnostics.record(appContext, "base_dose_alarm_replaced", key)
    }

    private fun cancelPending(type: String, key: String) {
        val pi = alarmPendingIntent(type, key, PendingIntent.FLAG_NO_CREATE) ?: return
        try { manager.cancel(pi); pi.cancel(); AlarmDiagnostics.record(appContext, "pending_intent_canceled", key, "type=$type") }
        catch (e: Exception) { AlarmDiagnostics.error(appContext, "pending_intent_cancel_failed", key, e) }
    }

    private fun alarmPendingIntent(type: String, key: String, flag: Int, name: String = "دارو"): PendingIntent? {
        val intent = Intent(appContext, AlarmReceiver::class.java)
            .setAction("$type:$key")
            .setData(Uri.parse("ghezijoon://alarm/$type/${Uri.encode(key)}"))
            .putExtra(EXTRA_KEY, key)
            .putExtra(EXTRA_NAME, name)
            .putExtra(EXTRA_TYPE, type)
        val flags = if (flag == PendingIntent.FLAG_NO_CREATE) flag or PendingIntent.FLAG_IMMUTABLE else flag or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(appContext, requestCode(type, key), intent, flags)
    }

    private fun requestCode(type: String, key: String) = 31 * type.hashCode() + key.hashCode()
    private fun snoozeAtKey(key: String) = "$SNOOZE_AT_PREFIX$key"
    private fun snoozeNameKey(key: String) = "$SNOOZE_NAME_PREFIX$key"
    private fun followUpAtKey(key: String) = "$FOLLOW_UP_AT_PREFIX$key"
    private fun followUpNameKey(key: String) = "$FOLLOW_UP_NAME_PREFIX$key"
    private fun followUpCountKey(key: String) = "$FOLLOW_UP_COUNT_PREFIX$key"
    private fun testAtKey(key: String) = "$TEST_AT_PREFIX$key"

    companion object {
        const val TYPE_DOSE = "DOSE"
        const val TYPE_SNOOZE = "SNOOZE"
        const val TYPE_FOLLOW_UP = "FOLLOW_UP"
        const val TYPE_TEST = "TEST"
        const val EXTRA_KEY = "key"
        const val EXTRA_NAME = "name"
        const val EXTRA_TYPE = "alarm_type"
        const val FOLLOW_UP_MINUTES = 15
        /** After this many unanswered re-alerts the dose stays PENDING ("بی‌پاسخ") but stops ringing. */
        const val MAX_FOLLOW_UPS = 4
        /** After a reboot/update, still-pending doses younger than this are alerted again. */
        const val MISSED_WINDOW_MINUTES = 120
        const val DEFAULT_SNOOZE_MINUTES = 10
        val ALLOWED_SNOOZE_MINUTES = setOf(5, 10, 15, 30)
        private const val PREFS = "ghezi_alarms"
        private const val HORIZON_DAYS = 7
        private const val SHOW_ALARM_REQUEST = 6001
        private const val SNOOZE_AT_PREFIX = "snooze_at:"
        private const val SNOOZE_NAME_PREFIX = "snooze_name:"
        private const val FOLLOW_UP_AT_PREFIX = "follow_up_at:"
        private const val FOLLOW_UP_NAME_PREFIX = "follow_up_name:"
        private const val FOLLOW_UP_COUNT_PREFIX = "follow_up_count:"
        private const val TEST_AT_PREFIX = "test_at:"
    }
}
