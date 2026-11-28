package ir.ghezijoon.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import ir.ghezijoon.app.GheziJoonApp
import ir.ghezijoon.app.service.AlarmAudioService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(ReminderScheduler.EXTRA_KEY) ?: return
        val type = intent.getStringExtra(ReminderScheduler.EXTRA_TYPE)
            ?: intent.action?.substringBefore(':')
            ?: ReminderScheduler.TYPE_DOSE
        val nameFromIntent = intent.getStringExtra(ReminderScheduler.EXTRA_NAME) ?: "دارو"
        AlarmDiagnostics.record(context, "receiver_activated", key, "type=$type action=${intent.action}")
        val pending = goAsync()
        val wakeLock = takeWakeLock(context, "AlarmReceiver:$type:$key", 120_000L)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as GheziJoonApp
                if (type == ReminderScheduler.TYPE_TEST || app.scheduler.isTestKey(key)) {
                    app.scheduler.clearTest(key)
                    startAudioService(context, key, nameFromIntent, isTest = true)
                    AlarmDiagnostics.record(context, "test_alarm_delivered", key)
                    return@launch
                }

                val log = app.repository.logFor(key)
                if (log == null || log.status != "PENDING") {
                    app.scheduler.cancel(key)
                    NotificationHelper.clear(context, key)
                    AlarmDiagnostics.record(context, "alarm_ignored_not_pending", key, "status=${log?.status ?: "missing"}")
                    return@launch
                }

                val name = log.medicationName.ifBlank { nameFromIntent }
                if (type == ReminderScheduler.TYPE_SNOOZE) app.scheduler.clearSnooze(key)
                AlarmDiagnostics.record(context, "dose_alarm_due", key, "scheduledAt=${log.scheduledAt} name=$name")
                app.scheduler.scheduleFollowUp(key, name)
                startAudioService(context, key, name)
                // Rolling window: every time a dose fires, top up this medication's upcoming alarms.
                runCatching { app.scheduler.extendWindow(log.medicationId) }
                    .onFailure { AlarmDiagnostics.error(context, "extend_window_failed", key, it) }
            } catch (e: Exception) {
                AlarmDiagnostics.error(context, "receiver_processing_failed", key, e)
                runCatching { NotificationHelper.show(context, key, nameFromIntent, followUp = true) }
                    .onFailure { AlarmDiagnostics.error(context, "fallback_notification_failed", key, it) }
            } finally {
                releaseWakeLock(wakeLock, context, key)
                pending.finish()
            }
        }
    }

    private fun startAudioService(context: Context, key: String, name: String, isTest: Boolean = false) {
        val service = Intent(context, AlarmAudioService::class.java)
            .putExtra(ReminderScheduler.EXTRA_KEY, key)
            .putExtra(ReminderScheduler.EXTRA_NAME, name)
            .putExtra(AlarmAudioService.EXTRA_TEST, isTest)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
            AlarmDiagnostics.record(context, "audio_service_start_requested", key, "test=$isTest")
        } catch (e: Exception) {
            AlarmDiagnostics.error(context, "audio_service_start_failed", key, e)
            NotificationHelper.show(context, key, name, followUp = true, isTest = isTest)
        }
    }

    companion object {
        internal fun takeWakeLock(context: Context, label: String, timeout: Long): PowerManager.WakeLock? = try {
            val pm = context.applicationContext.getSystemService(PowerManager::class.java)
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GHEZI_JOON_ALARM:$label").apply {
                setReferenceCounted(false)
                acquire(timeout)
            }.also { AlarmDiagnostics.record(context, "wakelock_acquired", detail = "$label timeoutMs=$timeout") }
        } catch (e: Exception) {
            AlarmDiagnostics.error(context, "wakelock_acquire_failed", label, e)
            null
        }

        internal fun releaseWakeLock(lock: PowerManager.WakeLock?, context: Context, key: String?) {
            if (lock == null) return
            try {
                if (lock.isHeld) lock.release()
                AlarmDiagnostics.record(context, "wakelock_released", key)
            } catch (e: Exception) {
                AlarmDiagnostics.error(context, "wakelock_release_failed", key, e)
            }
        }
    }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(ReminderScheduler.EXTRA_KEY) ?: return
        val status = intent.getStringExtra("status") ?: return
        val name = intent.getStringExtra(ReminderScheduler.EXTRA_NAME) ?: "دارو"
        AlarmDiagnostics.record(context, "notification_action_received", key, "action=$status")
        val pending = goAsync()
        val wakeLock = AlarmReceiver.takeWakeLock(context, "ActionReceiver:$status:$key", 60_000L)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as GheziJoonApp
                if (app.scheduler.isTestKey(key)) {
                    app.scheduler.clearTest(key)
                } else if (status == "SNOOZE") {
                    val at = app.scheduler.scheduleSnooze(key, name, ReminderScheduler.DEFAULT_SNOOZE_MINUTES)
                    AlarmDiagnostics.record(context, "dose_snoozed", key, "at=$at")
                } else {
                    val changed = app.repository.mark(key, status)
                    AlarmDiagnostics.record(context, "dose_action_saved", key, "status=$status changed=$changed at=${System.currentTimeMillis()}")
                    app.scheduler.cancel(key)
                }
                AlarmAudioService.stop(context)
                NotificationHelper.clear(context, key)
            } catch (e: Exception) {
                AlarmDiagnostics.error(context, "notification_action_failed", key, e)
            } finally {
                AlarmReceiver.releaseWakeLock(wakeLock, context, key)
                pending.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AlarmDiagnostics.record(context, "schedule_restore_received", detail = "action=${intent.action}")
        val pending = goAsync()
        val wakeLock = AlarmReceiver.takeWakeLock(context, "BootReceiver", 120_000L)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val scheduler = (context.applicationContext as GheziJoonApp).scheduler
                scheduler.scheduleAll()
                if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    scheduler.recoverMissedDoses()
                }
                AlarmDiagnostics.record(context, "schedule_restore_complete", detail = "action=${intent.action}")
            } catch (e: Exception) {
                AlarmDiagnostics.error(context, "schedule_restore_failed", intent.action, e)
            } finally {
                AlarmReceiver.releaseWakeLock(wakeLock, context, null)
                pending.finish()
            }
        }
    }
}
