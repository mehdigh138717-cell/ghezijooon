package ir.ghezijoon.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import ir.ghezijoon.app.GheziJoonApp
import ir.ghezijoon.app.R
import ir.ghezijoon.app.alarm.AlarmDiagnostics
import ir.ghezijoon.app.alarm.NotificationHelper
import ir.ghezijoon.app.alarm.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Alarm sound is owned by this foreground service, never by an Activity or Compose lifecycle. */
class AlarmAudioService : Service(), TextToSpeech.OnInitListener {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var voiceRequested = false
    private var activeKey: String? = null
    private var activeName: String = "دارو"
    private var testMode = false
    private var diagnosticMode: String? = null
    private var fallbackAttempted = false
    private var focusRequest: AudioFocusRequest? = null
    private lateinit var audioManager: AudioManager
    private val stopTask = Runnable {
        AlarmDiagnostics.record(this, "audio_safety_timeout", activeKey, "duration_seconds=$ALARM_SAFETY_SECONDS dose_remains_pending=true")
        stopSelfSafely()
    }
    private val diagnosticStopTask = Runnable {
        AlarmDiagnostics.record(this, "diagnostic_audio_test_finished", activeKey, "mode=$diagnosticMode testAlarm=$testMode")
        if (testMode) activeKey?.let { NotificationHelper.clear(this, it) }
        stopSelfSafely()
    }

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannels(this)
        audioManager = getSystemService(AudioManager::class.java)
        tts = try { TextToSpeech(applicationContext, this) }
        catch (e: Exception) { AlarmDiagnostics.error(this, "tts_initialize_failed", error = e); null }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val key = intent?.getStringExtra(ReminderScheduler.EXTRA_KEY) ?: "UNKNOWN"
        val name = intent?.getStringExtra(ReminderScheduler.EXTRA_NAME) ?: "دارو"
        testMode = intent?.getBooleanExtra(EXTRA_TEST, false) ?: false
        diagnosticMode = intent?.getStringExtra(EXTRA_DIAGNOSTIC_MODE)
        activeName = name

        // Foreground promotion must happen before database, TTS or player work.
        try {
            startForeground(NotificationHelper.FOREGROUND_ID, NotificationHelper.foreground(this, key, name))
            AlarmDiagnostics.record(this, "foreground_service_started", key, "type=mediaPlayback test=$testMode diagnostic=$diagnosticMode")
        } catch (e: Exception) {
            AlarmDiagnostics.error(this, "start_foreground_failed", key, e)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (activeKey == key && player != null) return START_NOT_STICKY
        mainHandler.removeCallbacks(stopTask)
        mainHandler.removeCallbacks(diagnosticStopTask)
        releaseAudio()
        activeKey = key
        fallbackAttempted = false
        voiceRequested = diagnosticMode == "voice" || diagnosticMode == null

        if (diagnosticMode != null) {
            AlarmDiagnostics.record(this, "diagnostic_audio_service_started", key, "mode=$diagnosticMode")
            requestAudioFocus()
            when (diagnosticMode) {
                "sound" -> startAlarmPlayer()
                "voice" -> speakWhenReady()
                else -> {
                    AlarmDiagnostics.record(this, "diagnostic_mode_invalid", key, "mode=$diagnosticMode")
                    stopSelfSafely()
                    return START_NOT_STICKY
                }
            }
            mainHandler.postDelayed(diagnosticStopTask, DIAGNOSTIC_DURATION_MS)
            return START_NOT_STICKY
        }

        if (testMode) {
            try { NotificationHelper.show(this, key, name, isTest = true) }
            catch (e: Exception) { AlarmDiagnostics.error(this, "test_alarm_notification_failed_audio_continues", key, e) }
            requestAudioFocus()
            startAlarmPlayer()
            speakWhenReady()
            mainHandler.postDelayed(diagnosticStopTask, TEST_ALARM_AUDIO_MS)
            AlarmDiagnostics.record(this, "test_alarm_audio_started", key)
            return START_NOT_STICKY
        }

        serviceScope.launch {
            try {
                val log = withContext(Dispatchers.IO) { (application as GheziJoonApp).repository.logFor(key) }
                if (log == null || log.status != "PENDING") {
                    AlarmDiagnostics.record(this@AlarmAudioService, "audio_skipped_not_pending", key, "status=${log?.status ?: "missing"}")
                    stopSelfSafely()
                    return@launch
                }
                activeName = log.medicationName.ifBlank { name }
                try { NotificationHelper.show(this@AlarmAudioService, key, activeName) }
                catch (e: Exception) { AlarmDiagnostics.error(this@AlarmAudioService, "alarm_notification_failed_audio_continues", key, e) }
                requestAudioFocus()
                startAlarmPlayer()
                speakWhenReady()
                mainHandler.postDelayed(stopTask, ALARM_SAFETY_SECONDS * 1_000L)
                AlarmDiagnostics.record(this@AlarmAudioService, "alarm_session_started", key, "pending=true safetySeconds=$ALARM_SAFETY_SECONDS")
            } catch (e: Exception) {
                AlarmDiagnostics.error(this@AlarmAudioService, "audio_service_setup_failed", key, e)
                stopSelfSafely()
            }
        }
        return START_NOT_STICKY
    }

    private fun requestAudioFocus() {
        try {
            val attributes = alarmAudioAttributes()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change ->
                    when (change) {
                        AudioManager.AUDIOFOCUS_GAIN -> {
                            AlarmDiagnostics.record(this, "audio_focus_gained", activeKey)
                            try { player?.start() } catch (e: Exception) { AlarmDiagnostics.error(this, "audio_resume_failed", activeKey, e) }
                        }
                        AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                            AlarmDiagnostics.record(this, "audio_focus_lost", activeKey, "change=$change")
                            try { if (player?.isPlaying == true) player?.pause() } catch (e: Exception) { AlarmDiagnostics.error(this, "audio_pause_failed", activeKey, e) }
                        }
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                            try { player?.setVolume(.18f, .18f) } catch (e: Exception) { AlarmDiagnostics.error(this, "audio_duck_failed", activeKey, e) }
                        }
                    }
                }
                .build()
            focusRequest = request
            val result = audioManager.requestAudioFocus(request)
            AlarmDiagnostics.record(this, "audio_focus_requested", activeKey, "result=$result")
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) AlarmDiagnostics.record(this, "audio_focus_not_granted_attempting_playback", activeKey)
        } catch (e: Exception) { AlarmDiagnostics.error(this, "audio_focus_request_failed_attempting_playback", activeKey, e) }
    }

    private fun startAlarmPlayer() {
        val attrs = alarmAudioAttributes()
        try {
            val uri: Uri? = Settings.System.DEFAULT_ALARM_ALERT_URI
            if (uri != null) {
                val candidate = MediaPlayer()
                candidate.setAudioAttributes(attrs)
                candidate.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
                candidate.isLooping = true
                candidate.setVolume(.9f, .9f)
                candidate.setOnPreparedListener { mp ->
                    try {
                        mp.start()
                        AlarmDiagnostics.record(this, "sound_playback_started", activeKey, "source=system_alarm_uri")
                    } catch (e: Exception) { AlarmDiagnostics.error(this, "system_alarm_play_failed", activeKey, e); startFallbackPlayer() }
                }
                candidate.setOnErrorListener { _, what, extra ->
                    AlarmDiagnostics.record(this, "system_alarm_media_error", activeKey, "what=$what extra=$extra")
                    if (!fallbackAttempted) startFallbackPlayer()
                    true
                }
                candidate.setDataSource(this, uri)
                player = candidate
                candidate.prepareAsync()
                AlarmDiagnostics.record(this, "media_player_initialized", activeKey, "source=system_alarm_uri async=true")
                return
            }
            AlarmDiagnostics.record(this, "system_alarm_uri_missing", activeKey)
        } catch (e: Exception) {
            AlarmDiagnostics.error(this, "system_alarm_player_init_failed", activeKey, e)
        }
        startFallbackPlayer()
    }

    private fun startFallbackPlayer() {
        if (fallbackAttempted) return
        fallbackAttempted = true
        releasePlayerOnly()
        try {
            val fallback = MediaPlayer.create(this, R.raw.alarm_fallback, alarmAudioAttributes(), 0)
            if (fallback == null) {
                AlarmDiagnostics.record(this, "fallback_media_player_unavailable", activeKey)
                return
            }
            fallback.isLooping = true
            fallback.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            fallback.setVolume(.9f, .9f)
            fallback.setOnErrorListener { _, what, extra ->
                AlarmDiagnostics.record(this, "fallback_media_error", activeKey, "what=$what extra=$extra")
                true
            }
            player = fallback
            fallback.start()
            AlarmDiagnostics.record(this, "sound_playback_started", activeKey, "source=bundled_fallback")
        } catch (e: Exception) { AlarmDiagnostics.error(this, "fallback_sound_failed", activeKey, e) }
    }

    private fun alarmAudioAttributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            AlarmDiagnostics.record(this, "tts_initialization_failed", activeKey, "status=$status")
            return
        }
        val engine = tts ?: return
        val result = try { engine.setLanguage(Locale("fa", "IR")) }
        catch (e: Exception) { AlarmDiagnostics.error(this, "tts_set_language_failed", activeKey, e); TextToSpeech.LANG_NOT_SUPPORTED }
        ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
        AlarmDiagnostics.record(this, "tts_initialized", activeKey, "language=fa-IR result=$result ready=$ttsReady")
        if (!ttsReady) return
        try {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        } catch (e: Exception) { AlarmDiagnostics.error(this, "tts_audio_attributes_failed", activeKey, e) }
        engine.setSpeechRate(.92f)
        if (voiceRequested) speakWhenReady()
    }

    private fun speakWhenReady() {
        voiceRequested = true
        if (!ttsReady) {
            AlarmDiagnostics.record(this, "tts_voice_pending_or_unavailable", activeKey)
            return
        }
        try {
            val result = tts?.speak("مامان جان، وقت مصرف داروهاته. مراقب سلامتی خودت باش.", TextToSpeech.QUEUE_FLUSH, null, "ghezi-reminder-${activeKey ?: "unknown"}")
            AlarmDiagnostics.record(this, "persian_tts_speak_requested", activeKey, "result=$result")
        } catch (e: Exception) { AlarmDiagnostics.error(this, "persian_tts_speak_failed_sound_continues", activeKey, e) }
    }

    private fun releasePlayerOnly() {
        val old = player ?: return
        player = null
        try { if (old.isPlaying) old.stop() } catch (e: Exception) { AlarmDiagnostics.error(this, "media_player_stop_failed", activeKey, e) }
        try { old.release(); AlarmDiagnostics.record(this, "media_player_released", activeKey) }
        catch (e: Exception) { AlarmDiagnostics.error(this, "media_player_release_failed", activeKey, e) }
    }

    private fun releaseAudio() {
        releasePlayerOnly()
        try { tts?.stop() } catch (e: Exception) { AlarmDiagnostics.error(this, "tts_stop_failed", activeKey, e) }
        try {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } catch (e: Exception) { AlarmDiagnostics.error(this, "audio_focus_abandon_failed", activeKey, e) }
    }

    private fun stopSelfSafely() {
        mainHandler.removeCallbacks(stopTask)
        mainHandler.removeCallbacks(diagnosticStopTask)
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(stopTask)
        mainHandler.removeCallbacks(diagnosticStopTask)
        releaseAudio()
        try { tts?.shutdown() } catch (e: Exception) { AlarmDiagnostics.error(this, "tts_shutdown_failed", activeKey, e) }
        tts = null
        serviceScope.cancel()
        AlarmDiagnostics.record(this, "audio_service_destroyed", activeKey)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_TEST = "alarm_test"
        const val EXTRA_DIAGNOSTIC_MODE = "diagnostic_mode"
        private const val ALARM_SAFETY_SECONDS = 120L // matches README: the ringing stops by itself after 2 minutes
        private const val DIAGNOSTIC_DURATION_MS = 20_000L
        private const val TEST_ALARM_AUDIO_MS = 60_000L

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, AlarmAudioService::class.java))
                AlarmDiagnostics.record(context, "audio_service_stop_requested")
            } catch (e: Exception) { AlarmDiagnostics.error(context, "audio_service_stop_failed", error = e) }
        }

        fun startDiagnostic(context: Context, mode: String) {
            val intent = Intent(context, AlarmAudioService::class.java)
                .putExtra(ReminderScheduler.EXTRA_KEY, "TEST_DIAG_$mode")
                .putExtra(ReminderScheduler.EXTRA_NAME, "آزمون $mode")
                .putExtra(EXTRA_DIAGNOSTIC_MODE, mode)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
                AlarmDiagnostics.record(context, "diagnostic_requested", "TEST_DIAG_$mode", "mode=$mode")
            } catch (e: Exception) { AlarmDiagnostics.error(context, "diagnostic_start_failed", "TEST_DIAG_$mode", e) }
        }
    }
}
