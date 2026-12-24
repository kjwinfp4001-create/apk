package com.example.daesinson

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** 계속 듣기 */
class VoiceService : Service() {
    companion object { @Volatile var on = false }

    private val h = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private var local = false
    private var localBad = false
    private var talking = false
    private var used = false
    private var tts: TextToSpeech? = null
    private var ttsOk = false
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private var hook: BroadcastReceiver? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "off") { stopSelf(); return START_NOT_STICKY }
        nm.createNotificationChannel(NotificationChannel("on", "켜짐 표시", NotificationManager.IMPORTANCE_LOW))
        try { startForeground(1, note("듣는 중"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        if (on) return START_NOT_STICKY
        on = true
        Core.onStatus = { nm.notify(1, note(it)) }
        Core.speak = { say(it) }
        tts = TextToSpeech(applicationContext) { ttsOk = it == TextToSpeech.SUCCESS; if (ttsOk) tts?.language = Locale.KOREAN }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(u: String?) {}
            override fun onDone(u: String?) { h.post { quiet() } }
            @Deprecated("") override fun onError(u: String?) { h.post { quiet() } }
        })
        Core.start(this)
        if (BuildConfig.HOOK) hook()
        listen(0)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        on = false; h.removeCallbacksAndMessages(null)
        Core.off(); Core.onStatus = {}; Core.speak = {}
        unmute(); kill(); tts?.shutdown(); hook?.let { unregisterReceiver(it) }
        super.onDestroy()
    }

    private fun note(t: String): Notification {
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return Notification.Builder(this, "on").setSmallIcon(R.drawable.ic_noti).setContentTitle("내폰 안에 스탠드 켜짐").setContentText(t).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), fl))
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_noti), "끄기",
                PendingIntent.getService(this, 2, Intent(this, VoiceService::class.java).setAction("off"), fl)).build()).build()
    }

    // ---- 말하기 (자기 목소리를 명령으로 듣지 않게 듣기를 잠깐 멈춤) ----
    private fun say(t: String) {
        if (!ttsOk) return
        talking = true; kill(); unmute()
        tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "u")
        h.removeCallbacks(quietLate); h.postDelayed(quietLate, 15_000)
    }
    private val quietLate = Runnable { quiet() }
    private fun quiet() { if (!talking) return; talking = false; h.removeCallbacks(quietLate); listen(300) }

    // ---- 듣기 ----
    private val go = Runnable { begin() }
    private val dog = Runnable { kill(); listen(100) } // 멎으면 다시
    private fun listen(ms: Long) { h.removeCallbacks(go); h.postDelayed(go, ms) }
    private fun kill() { h.removeCallbacks(dog); try { sr?.destroy() } catch (e: Exception) {}; sr = null }

    private fun begin() {
        if (!on || talking) return
        val r = sr ?: try {
            local = !localBad && Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            if (!local && !SpeechRecognizer.isRecognitionAvailable(this)) { Core.onStatus("이 폰에 음성 인식이 없어요. 구글 앱을 켜 주세요"); return listen(10_000) }
            (if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)).also { it.setRecognitionListener(ear); sr = it }
        } catch (e: Exception) { localBad = true; return listen(2000) }
        used = false; mute()
        try {
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR").putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName))
        } catch (e: Exception) { kill(); return listen(1500) }
        h.removeCallbacks(dog); h.postDelayed(dog, 25_000)
    }

    // 듣기 시작할 때마다 나는 "띵" 소리 줄이기 (노래 듣는 중에는 안 건드림)
    private var muted = false
    private val un = Runnable { unmute() }
    private fun mute() {
        if (local || audio.isMusicActive || muted) return
        try { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0); muted = true } catch (e: Exception) {}
        h.removeCallbacks(un); h.postDelayed(un, 700)
    }
    private fun unmute() { if (muted) { muted = false; try { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) } catch (e: Exception) {} } }

    private fun top(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
    private val ear = object : RecognitionListener {
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(t: Int, p: Bundle?) {}
        override fun onPartialResults(b: Bundle?) {
            if (!used && Core.heard(top(b), false)) { used = true; try { sr?.cancel() } catch (e: Exception) {}; listen(250) }
        }
        override fun onResults(b: Bundle?) { if (!used) Core.heard(top(b), true); if (!talking) listen(120) }
        override fun onError(e: Int) {
            if (talking) return
            when (e) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listen(150)
                12, 13 -> { localBad = true; kill(); listen(300) } // 폰 안에 한국어가 없으면 인터넷 인식으로
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> listen(3000)
                10 -> { kill(); listen(5000) }
                else -> { kill(); listen(1200) }
            }
        }
    }

    // ---- 가상 폰 시험용 빌드에만 있음 ----
    private fun hook() {
        hook = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { Core.heard(i.getStringExtra("t").orEmpty(), true); android.util.Log.i("HANDTEST", "state=" + Core.state) }
        }
        val f = IntentFilter("daesinson.SAY")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(hook, f, Context.RECEIVER_EXPORTED) else registerReceiver(hook, f)
    }
}
