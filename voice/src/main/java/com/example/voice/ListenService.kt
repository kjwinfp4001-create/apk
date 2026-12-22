package com.example.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlin.math.sqrt

/** 호출어·흔들기·알림창 버튼으로 부르기 (알림 띄우고 대기) */
class ListenService : Service(), SensorEventListener {
    companion object {
        const val ACT_LISTEN = "listen"
        const val ACT_PAUSE = "pause"
        const val ACT_RESUME = "resume"
        @Volatile var running = false

        fun sync(ctx: Context) {
            val p = Prefs(ctx)
            val i = Intent(ctx, ListenService::class.java)
            val need = p.wake || p.shake || p.noti
            val mic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (need && mic) {
                try { ctx.startForegroundService(i) } catch (e: Exception) {}
            } else ctx.stopService(i)
        }

        fun send(ctx: Context, action: String) {
            if (!running) return
            try { ctx.startService(Intent(ctx, ListenService::class.java).setAction(action)) } catch (e: Exception) {}
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var speaker: Speaker
    private lateinit var asst: Assistant
    private var sr: SpeechRecognizer? = null
    private var mode = 0 // 0 쉼, 1 호출어 기다림, 2 명령 듣기
    private var paused = false
    private var sm: SensorManager? = null
    private var shakeHits = 0
    private var lastHit = 0L
    private var lastShake = 0L

    private val sink = object : Sink {
        override fun reply(text: String, card: Card?) { speaker.speak(text) }
        override fun openCamera() { launch(Intent(this@ListenService, CameraActivity::class.java)) }
        override fun claude(msg: String, newChat: Boolean) {
            val s = ClaudeService.instance
            if (s == null) { speaker.speak("클로드 자동 보내기는 접근성 권한을 켜야 돼."); return }
            speaker.speak("클로드에 $msg 보낼게.")
            s.send(msg, newChat, object : ClaudeService.Progress {
                override fun step(s: Int, ok: Boolean) {}
                override fun done(ok: Boolean, msg: String) { speaker.speak(msg) }
            })
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        speaker = Speaker(this)
        asst = Assistant(this, sink)
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!startFg()) { stopSelf(); return START_NOT_STICKY }
        when (intent?.action) {
            ACT_PAUSE -> { paused = true; stopRec(); mode = 0 }
            ACT_RESUME -> { paused = false; apply() }
            ACT_LISTEN -> { apply(); listenCommand() }
            else -> apply()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        h.removeCallbacksAndMessages(null)
        sm?.unregisterListener(this)
        stopRec(); sr?.destroy(); sr = null
        speaker.shutdown()
        super.onDestroy()
    }

    private fun startFg(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("listen", "비서 대기", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val talk = PendingIntent.getActivity(this, 2,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_LISTEN, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val ways = mutableListOf<String>()
        if (prefs.wake) ways.add("\"${prefs.wakeWord}\"라고 부르기")
        if (prefs.shake) ways.add("두 번 흔들기")
        val text = if (ways.isEmpty()) "아래 말하기 버튼을 눌러 줘" else ways.joinToString(" · ")
        val n = Notification.Builder(this, "listen")
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("${prefs.name} 대기 중")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_mic), "말하기", talk).build())
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(7, n)
            true
        } catch (e: Exception) { false }
    }

    private fun apply() {
        val s = sm ?: getSystemService(SensorManager::class.java).also { sm = it }
        s.unregisterListener(this)
        if (prefs.shake) s.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { s.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        if (prefs.wake && !paused && mode == 0) { mode = 1; startRec() }
        if (!prefs.wake && mode == 1) { stopRec(); mode = 0 }
    }

    // ---- 흔들기 ----
    override fun onSensorChanged(e: SensorEvent) {
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) - SensorManager.GRAVITY_EARTH
        val thr = when (prefs.shakeLv) { 1 -> 8f; 3 -> 17f; else -> 12f }
        val now = System.currentTimeMillis()
        if (g < thr || now - lastHit < 250) return
        shakeHits = if (now - lastHit < 1000) shakeHits + 1 else 1
        lastHit = now
        if (shakeHits >= 2 && now - lastShake > 2500) {
            shakeHits = 0; lastShake = now
            if (canShowUi()) launch(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_LISTEN, true))
            else listenCommand()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---- 음성 ----
    private fun recIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onError(error: Int) {
            if (mode == 2) mode = if (prefs.wake) 1 else 0
            val wait = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) 1500L else 400L
            resume(wait)
        }
        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            heard(text)
        }
    }

    private fun startRec() {
        if (paused || MainActivity.visible) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        val r = sr ?: SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(listener); sr = it }
        try { r.startListening(recIntent()) } catch (e: Exception) { resume(1500) }
    }

    private fun stopRec() { try { sr?.cancel() } catch (e: Exception) {} }

    private val restart = Runnable {
        if (paused || MainActivity.visible) { mode = 0; return@Runnable }
        if (mode == 0 && prefs.wake) mode = 1
        if (mode != 0) startRec()
    }

    private fun resume(ms: Long) { h.removeCallbacks(restart); h.postDelayed(restart, ms) }

    private fun listenCommand() {
        if (paused || MainActivity.visible) return
        h.removeCallbacks(restart)
        stopRec()
        mode = 2
        try { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80).startTone(ToneGenerator.TONE_PROP_BEEP, 150) } catch (e: Exception) {}
        h.postDelayed({ startRec() }, 250)
    }

    private fun heard(text: String) {
        if (mode == 2) {
            mode = if (prefs.wake) 1 else 0
            command(text)
            resume(3500)
            return
        }
        val ww = prefs.wakeWord.replace(" ", "")
        val rx = Regex(ww.map { Regex.escape(it.toString()) }.joinToString("\\s*"))
        val m = if (ww.isEmpty()) null else rx.find(text)
        if (m == null) { resume(200); return }
        val rest = text.substring(m.range.last + 1).trim().trimStart(',', '.', '!', '?').trim()
        if (rest.isEmpty()) listenCommand() else { command(rest); resume(3500) }
    }

    private fun command(text: String) {
        if (text.isBlank()) return
        if (canShowUi()) launch(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_COMMAND, text))
        else asst.handle(text)
    }

    /** 다른 화면 위에 띄울 수 있는지 (다른 앱 위에 표시 권한 또는 접근성 켜짐) */
    private fun canShowUi() = Settings.canDrawOverlays(this) || ClaudeService.instance != null

    private fun launch(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
    }
}
