package ir.ghezijoon.app

import android.app.Application
import ir.ghezijoon.app.alarm.ReminderScheduler
import ir.ghezijoon.app.data.AppDatabase
import ir.ghezijoon.app.data.MedicationRepository
import ir.ghezijoon.app.alarm.NotificationHelper

class GheziJoonApp : Application() {
    val database by lazy { AppDatabase.get(this) }
    val repository by lazy { MedicationRepository(database.medicationDao(), database.doseDao()) }
    val scheduler by lazy { ReminderScheduler(this, repository) }
    override fun onCreate() { super.onCreate(); NotificationHelper.createChannels(this) }
}
