package com.example.daesinson

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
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
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** 계속 듣기 */
class VoiceService : Service() {
    companion object {
        @Volatile var on = false
        @Volatile var heard = ""    // 방금 들은 말 (앱 화면에만 보여 주고 저장 안 함)
        @Volatile var trouble = ""
    }

    private val h = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private var local = false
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
        on = true; heard = ""; trouble = ""
        Core.note = { nm.notify(1, note(it)) }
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
        Core.off(); Core.note = {}; Core.speak = {}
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
    private val dog = Runnable { if (++fails >= 2) nextEngine("듣기가 멎었어요") else kill(); listen(100) } // 멎으면 다시
    private fun listen(ms: Long) { h.removeCallbacks(go); h.postDelayed(go, ms) }
    private fun kill() { h.removeCallbacks(dog); try { sr?.destroy() } catch (e: Exception) {}; sr = null }

    /** 음성 인식기 목록: 구글 → 기본 → 나머지 → 폰 안 인식. 하나가 안 되면 다음 것으로 */
    private val engines: List<ComponentName?> by lazy {
        val all = packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        val google = all.filter { it.packageName == "com.google.android.googlequicksearchbox" }
        (google + listOf<ComponentName?>(null) + (all - google.toSet()).filter { it.packageName.startsWith("com.google") } + if (localOk()) listOf(LOCAL) else emptyList())
    }
    private val LOCAL = ComponentName("local", "local")
    private fun localOk() = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
    private var eng = 0
    private var fails = 0
    private var spoke = false

    private fun nextEngine(why: String) {
        fails = 0; eng = (eng + 1) % engines.size; kill()
        trouble = why
    }

    private fun begin() {
        if (!on || talking) return
        val c = engines[eng]; local = c == LOCAL
        val r = sr ?: try {
            (if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else if (c == null) SpeechRecognizer.createSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this, c))
                .also { it.setRecognitionListener(ear); sr = it }
        } catch (e: Exception) { nextEngine("음성 인식을 못 켰어요"); return listen(1500) }
        used = false; spoke = false; mute()
        try {
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR").putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            if (Build.VERSION.SDK_INT >= 33) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, arrayListOf("스타플레티나", "스타플레티나 더 월드", "멈춰"))
            r.startListening(i)
        } catch (e: Exception) { nextEngine("음성 인식을 못 켰어요"); return listen(1500) }
        h.removeCallbacks(dog); h.postDelayed(dog, 20_000)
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

    private fun words(b: Bundle?): List<String> {
        val l = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
        if (l.isNotEmpty()) { heard = l[0]; trouble = ""; fails = 0 }
        return l
    }
    private val ear = object : RecognitionListener {
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() { spoke = true }
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(t: Int, p: Bundle?) {}
        override fun onPartialResults(b: Bundle?) {
            if (!used && Core.heard(words(b), false)) { used = true; try { sr?.cancel() } catch (e: Exception) {}; listen(250) }
        }
        override fun onResults(b: Bundle?) { if (!used) Core.heard(words(b), true); if (!talking) listen(120) }
        override fun onError(e: Int) {
            if (talking || used) return
            when (e) {
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listen(120)
                // 말소리는 났는데 계속 못 알아들으면 다른 인식기로
                SpeechRecognizer.ERROR_NO_MATCH -> { if (spoke && ++fails >= 5) nextEngine("말소리를 글로 못 바꿔요"); listen(120) }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> { trouble = "인터넷 연결이 약해요"; if (++fails >= 3) nextEngine(trouble); listen(1500) }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { nextEngine("구글 앱의 마이크 권한을 켜 주세요"); listen(800) }
                12, 13 -> { nextEngine("이 인식기는 한국어가 안 돼요"); listen(300) }
                10 -> { kill(); trouble = "잠깐 쉬었다 들을게요"; listen(5000) }
                else -> { kill(); trouble = "듣기 오류 $e"; if (++fails >= 2) nextEngine(trouble); listen(900) }
            }
        }
    }

    // ---- 가상 폰 시험용 빌드에만 있음 ----
    private fun hook() {
        hook = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { Core.heard(listOf(i.getStringExtra("t").orEmpty()), true); android.util.Log.i("HANDTEST", "state=" + Core.state) }
        }
        val f = IntentFilter("daesinson.SAY")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(hook, f, Context.RECEIVER_EXPORTED) else registerReceiver(hook, f)
    }
}
