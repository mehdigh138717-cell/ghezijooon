package ir.ghezijoon.app.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import ir.ghezijoon.app.GheziJoonApp
import ir.ghezijoon.app.alarm.AlarmDiagnostics
import ir.ghezijoon.app.alarm.NotificationHelper
import ir.ghezijoon.app.alarm.ReminderScheduler
import ir.ghezijoon.app.service.AlarmAudioService
import kotlinx.coroutines.launch

class ReminderActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); show() }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); setIntent(intent); show() }

    private fun show() {
        val key = intent.getStringExtra(ReminderScheduler.EXTRA_KEY)
        if (key == null) { finish(); return }
        val name = intent.getStringExtra(ReminderScheduler.EXTRA_NAME) ?: "دارو"
        setContent {
            MaterialTheme(typography = AppDesign.typography) {
                var snooze by remember { mutableStateOf(false) }
                Surface(color = Color(0xFFFFF9F0), modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text("🌷", fontSize = 54.sp)
                            Text("مامان جان، وقت داروهاته", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = Color(0xFF554437))
                            Spacer(Modifier.height(12.dp))
                            Text(name, fontSize = 23.sp, color = Color(0xFF9A7047))
                            Spacer(Modifier.height(32.dp))
                            Button(onClick = { act(key, "TAKEN") }, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(22.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9C7654))) { Text("مصرف کردم ❤️", fontSize = 20.sp) }
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(onClick = { act(key, "DECLINED") }, modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(22.dp)) { Text("مصرف نکردم", fontSize = 19.sp) }
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(onClick = { snooze = true }, modifier = Modifier.fillMaxWidth().height(60.dp), shape = RoundedCornerShape(22.dp)) { Text("بعداً یادم بنداز", fontSize = 19.sp) }
                        }
                    }
                }
                if (snooze) AlertDialog(
                    onDismissRequest = { snooze = false },
                    title = { Text("یادآوری دوباره") },
                    text = { Column { Text("مامان جان، دوست داری چند دقیقه دیگه بهت یادآوری کنم؟"); listOf(5, 10, 15, 30).forEach { mins -> TextButton(onClick = { postpone(key, name, mins); snooze = false }) { Text("$mins دقیقه") } } } },
                    confirmButton = { TextButton(onClick = { snooze = false }) { Text("بستن") } }
                )
            }
        }
    }

    private fun act(key: String, status: String) {
        lifecycleScope.launch {
            val app = application as GheziJoonApp
            if (app.scheduler.isTestKey(key)) {
                app.scheduler.clearTest(key)
                AlarmDiagnostics.record(this@ReminderActivity, "test_alarm_action", key, "status=$status")
            } else {
                val changed = app.repository.mark(key, status)
                AlarmDiagnostics.record(this@ReminderActivity, "reminder_screen_action", key, "status=$status changed=$changed")
                app.scheduler.cancel(key)
                if (changed && status == "TAKEN") Toast.makeText(this@ReminderActivity, "آفرین مامان قشنگم! مراقب سلامتی خودتی ❤️", Toast.LENGTH_LONG).show()
            }
            AlarmAudioService.stop(this@ReminderActivity)
            NotificationHelper.clear(this@ReminderActivity, key)
            finish()
        }
    }

    private fun postpone(key: String, name: String, mins: Int) {
        lifecycleScope.launch {
            val app = application as GheziJoonApp
            if (app.scheduler.isTestKey(key)) {
                app.scheduler.clearTest(key)
                AlarmDiagnostics.record(this@ReminderActivity, "test_alarm_snooze_selected", key, "minutes=$mins")
            } else {
                app.scheduler.scheduleSnooze(key, name, mins)
                AlarmDiagnostics.record(this@ReminderActivity, "reminder_screen_snooze_selected", key, "minutes=$mins")
            }
            AlarmAudioService.stop(this@ReminderActivity)
            NotificationHelper.clear(this@ReminderActivity, key)
            finish()
        }
    }
}
