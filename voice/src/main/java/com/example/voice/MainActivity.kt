package com.example.voice

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.min

class MainActivity : Activity(), Sink {
    companion object {
        @Volatile var visible = false
        const val EXTRA_LISTEN = "listen"
        const val EXTRA_COMMAND = "command"
        private const val REQ_MIC = 1
        private const val REQ_FIRST = 2
        private const val REQ_CAM = 3
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var speaker: Speaker
    private lateinit var asst: Assistant

    private lateinit var root: LinearLayout
    private lateinit var titleTv: TextView
    private lateinit var subTv: TextView
    private lateinit var hud: HudView
    private lateinit var timeTv: TextView
    private lateinit var volTv: TextView
    private lateinit var micTv: TextView
    private lateinit var status: TextView
    private lateinit var partial: TextView
    private lateinit var scroll: ScrollView
    private lateinit var chat: LinearLayout
    private lateinit var input: EditText

    private var sr: SpeechRecognizer? = null
    private var listening = false
    private var blink = false

    private val CHIPS = listOf("지금 몇 시야?", "3분 타이머", "손전등 켜", "카메라 켜 줘", "메모 보여 줘", "클로드 켜서 새 창에 안녕이라고 보내", "뭐 할 수 있어?")

    private fun dp(v: Number) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        speaker = Speaker(this)
        asst = Assistant(this, this)
        edgeToEdge()
        build()
        setContentView(root)
        add(false, "안녕! 나는 ${prefs.name}${if (Parser.hasBatchim(prefs.name)) "이야" else "야"}. 가운데 원을 누르고 말하거나 아래 버튼을 눌러 봐.")
        val first = getSharedPreferences("voice", MODE_PRIVATE)
        if (!first.getBoolean("asked", false)) {
            first.edit().putBoolean("asked", true).apply()
            val need = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(need.toTypedArray(), REQ_FIRST)
        }
        if (!handleIntent(intent) && prefs.autoListen && savedInstanceState == null) h.postDelayed({ startListening() }, 500)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** 알림창 버튼·흔들기·호출어로 열렸을 때 */
    private fun handleIntent(i: Intent?): Boolean {
        if (i == null) return false
        val cmd = i.getStringExtra(EXTRA_COMMAND)
        val listen = i.getBooleanExtra(EXTRA_LISTEN, false) ||
            i.action == Intent.ACTION_ASSIST || i.action == "android.intent.action.VOICE_COMMAND"
        i.removeExtra(EXTRA_COMMAND); i.removeExtra(EXTRA_LISTEN); i.action = Intent.ACTION_MAIN
        if (!cmd.isNullOrBlank()) { h.postDelayed({ submit(cmd) }, 300); return true }
        if (listen) { h.postDelayed({ startListening() }, 400); return true }
        return false
    }

    override fun onResume() {
        super.onResume()
        visible = true
        ListenService.send(this, ListenService.ACT_PAUSE)
        titleTv.text = prefs.name
        subTv.text = prefs.callSummary()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        visible = false
        h.removeCallbacks(tick)
        if (listening) { try { sr?.cancel() } catch (e: Exception) {}; setListening(false) }
        ListenService.send(this, ListenService.ACT_RESUME)
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        sr?.destroy(); sr = null
        speaker.shutdown()
        super.onDestroy()
    }

    private fun edgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    // ---------------- 화면 ----------------
    private fun build() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        // 상태 바·내비게이션 바·키보드에 안 가리게 여백
        root.setOnApplyWindowInsetsListener { v, ins ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                top = b.top; bottom = b.bottom
            } else {
                @Suppress("DEPRECATION")
                top = ins.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = ins.systemWindowInsetBottom
            }
            v.setPadding(dp(20), dp(14) + top, dp(20), dp(14) + bottom)
            ins
        }

        // 위: 이름 + 설정
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleTv = Ui.text(this, prefs.name, 28f, C.TEXT, true)
        subTv = Ui.text(this, prefs.callSummary(), 13f, C.MUTE).apply { maxLines = 1 }
        col.addView(titleTv); col.addView(subTv)
        header.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val gear = ImageButton(this).apply {
            setImageResource(R.drawable.ic_gear); setColorFilter(C.CYAN)
            background = Ui.ripple(Ui.round(this@MainActivity, C.a(C.CYAN, .08f), 6, 1f, C.a(C.CYAN, .45f)))
            contentDescription = "설정"
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        header.addView(gear, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header)

        // HUD 원 + 둘레 정보
        val size = min(dp(290), (resources.displayMetrics.heightPixels * 0.36f).toInt())
        val box = FrameLayout(this)
        hud = HudView(this).apply { setOnClickListener { toggleListen() } }
        box.addView(hud, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        timeTv = Ui.text(this, "", 13f, C.CYAN).apply { typeface = Typeface.MONOSPACE }
        volTv = Ui.text(this, "음량 --", 12f, C.MUTE)
        micTv = Ui.text(this, "● 마이크 꺼짐", 12f, C.MUTE)
        val lang = Ui.text(this, "한국어 인식", 12f, C.MUTE)
        fun corner(v: View, g: Int) = box.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, g))
        corner(timeTv, Gravity.TOP or Gravity.START)
        corner(volTv, Gravity.TOP or Gravity.END)
        corner(micTv, Gravity.BOTTOM or Gravity.START)
        corner(lang, Gravity.BOTTOM or Gravity.END)
        root.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, size).apply { topMargin = dp(8) })

        status = Ui.text(this, "눌러서 말하기", 19f, C.CYAN_L, true).apply { gravity = Gravity.CENTER }
        partial = Ui.text(this, "", 15f, C.MUTE).apply { gravity = Gravity.CENTER; maxLines = 2 }
        root.addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        root.addView(partial, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 대화
        scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        chat = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM; setPadding(0, dp(4), 0, dp(8)) }
        scroll.addView(chat, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(4) })

        // 빠른 버튼 (가운데 정렬, 넘치면 옆으로 밀기)
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        CHIPS.forEach { c ->
            val b = Ui.chip(this, c).apply { setOnClickListener { submit(c) } }
            row.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginStart = dp(4); marginEnd = dp(4) })
        }
        hs.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        root.addView(hs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // 입력칸
        val inRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        input = EditText(this).apply {
            hint = "말 대신 여기에 써도 돼"; setTextColor(C.TEXT); setHintTextColor(0xFF6B7F99.toInt()); textSize = 16f
            background = Bracket(this@MainActivity); setPadding(dp(16), 0, dp(16), 0)
            isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { sendTyped(); true } else false }
        }
        inRow.addView(input, LinearLayout.LayoutParams(0, dp(50), 1f))
        val send = Ui.primary(this, "보내기").apply { setOnClickListener { sendTyped() } }
        inRow.addView(send, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(50)).apply { marginStart = dp(8) })
        root.addView(inRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    private val tick = object : Runnable {
        override fun run() {
            timeTv.text = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            if (listening) { blink = !blink; micTv.alpha = if (blink) 1f else .35f } else micTv.alpha = 1f
            h.postDelayed(this, 500)
        }
    }

    private fun sendTyped() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        submit(t)
    }

    private fun submit(t: String) {
        speaker.stop()
        add(true, t)
        h.postDelayed({ asst.handle(t) }, 200)
    }

    // ---------------- 말풍선 ----------------
    private fun add(me: Boolean, text: String, card: View? = null): View {
        val maxW = (resources.displayMetrics.widthPixels * 0.8f).toInt()
        val v: View = if (me) {
            Ui.text(this, text, 16f, C.TEXT).apply {
                maxWidth = maxW
                background = Ui.round(this@MainActivity, C.a(C.SKY, .2f), 4, 1f, C.a(C.CYAN, .6f))
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
        } else {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Bracket(this@MainActivity)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                addView(Ui.text(this@MainActivity, text, 16f, C.TEXT).apply { maxWidth = maxW - dp(32) })
                if (card != null) addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            }
        }
        chat.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = if (me) Gravity.END else Gravity.START; topMargin = dp(10)
        })
        while (chat.childCount > 60) chat.removeViewAt(0)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        return v
    }

    private fun cardView(card: Card): View = when (card) {
        is Card.Timer -> {
            val tv = Ui.text(this, fmt(card.total), 40f, C.TEXT).apply { typeface = Typeface.MONOSPACE }
            val r = object : Runnable {
                override fun run() {
                    val left = ((card.endAt - System.currentTimeMillis()) / 1000L).toInt()
                    if (left <= 0) {
                        tv.text = "끝!"; tv.setTextColor(C.YELLOW)
                        if (card.inApp) { beep(); speaker.speak("타이머 끝!") }
                    } else { tv.text = fmt(left); h.postDelayed(this, 250) }
                }
            }
            h.post(r); tv
        }
        is Card.Alarm -> LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.text(this@MainActivity, card.clock, 40f, C.TEXT).apply { typeface = Typeface.MONOSPACE })
            addView(Ui.text(this@MainActivity, card.label, 13f, C.MUTE))
        }
        is Card.Torch -> LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            val bulb = View(this@MainActivity).apply { background = Ui.oval(this@MainActivity, if (card.on) 0xFFFFF6C8.toInt() else 0xFF2A3E55.toInt()) }
            addView(bulb, LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(Ui.text(this@MainActivity, if (card.on) "손전등 켜짐" else "손전등 꺼짐", 15f, if (card.on) C.YELLOW else C.MUTE),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
        }
        is Card.Lines -> LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            card.lines.forEach { addView(Ui.text(this@MainActivity, it, 15f, C.CYAN_L).apply { setPadding(0, dp(2), 0, dp(2)) }) }
        }
        is Card.Note -> Ui.text(this, card.text, 13f, C.MUTE)
    }

    private fun fmt(s: Int): String {
        val hh = s / 3600; val m = s % 3600 / 60; val x = s % 60
        return if (hh > 0) "%d:%02d:%02d".format(hh, m, x) else "%d:%02d".format(m, x)
    }

    private fun beep() {
        try { ToneGenerator(AudioManager.STREAM_ALARM, 90).startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1200) } catch (e: Exception) {}
    }

    // ---------------- Sink ----------------
    override fun reply(text: String, card: Card?) {
        runOnUiThread {
            add(false, text, card?.let { cardView(it) })
            speaker.speak(text)
        }
    }

    override fun openCamera() {
        h.postDelayed({ startActivity(Intent(this, CameraActivity::class.java)) }, 600)
    }

    override fun claude(msg: String, newChat: Boolean) {
        val svc = ClaudeService.instance
        if (svc == null) {
            reply("클로드 자동 보내기는 접근성 권한이 필요해. 설정 화면을 열게. 목록에서 \"비서 - 클로드 자동 보내기\"를 켜 줘.")
            h.postDelayed({ try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (e: Exception) {} }, 2500)
            return
        }
        val keys = mutableListOf(ClaudeService.S_OPEN)
        val labels = mutableListOf("클로드 앱 열기")
        if (newChat) { keys.add(ClaudeService.S_NEW); labels.add("새 채팅 누르기") }
        keys.add(ClaudeService.S_TYPE); labels.add("입력칸에 \"$msg\" 쓰기")
        keys.add(ClaudeService.S_SEND); labels.add("보내기 누르기")
        val steps = Steps(labels)
        add(false, "클로드에 \"$msg\" 보낼게.", steps.view)
        speaker.speak("클로드에 $msg 보낼게.")
        h.postDelayed({
            svc.send(msg, newChat, object : ClaudeService.Progress {
                override fun step(s: Int, ok: Boolean) { val i = keys.indexOf(s); if (i >= 0) steps.mark(i, ok) }
                override fun done(ok: Boolean, msg: String) { steps.note(msg, ok); speaker.speak(msg) }
            })
        }, 1200)
    }

    private inner class Steps(labels: List<String>) {
        val view = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        private val boxes = ArrayList<TextView>()
        private val texts = ArrayList<TextView>()

        init {
            labels.forEach { l ->
                val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val box = TextView(this@MainActivity).apply {
                    gravity = Gravity.CENTER; textSize = 11f; setTextColor(C.BG)
                    background = Ui.round(this@MainActivity, 0, 3, 1.5f, C.DIM)
                }
                val tv = Ui.text(this@MainActivity, l, 15f, C.MUTE)
                row.addView(box, LinearLayout.LayoutParams(dp(18), dp(18)))
                row.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
                view.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                boxes.add(box); texts.add(tv)
            }
        }

        fun mark(i: Int, ok: Boolean) {
            boxes[i].background = Ui.round(this@MainActivity, if (ok) C.CYAN else C.RED, 3)
            boxes[i].text = if (ok) "✓" else "✕"
            texts[i].setTextColor(C.TEXT)
        }

        fun note(msg: String, ok: Boolean) {
            view.addView(Ui.text(this@MainActivity, msg, 13f, if (ok) C.CYAN_L else C.RED).apply { setPadding(0, dp(8), 0, 0) })
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    // ---------------- 음성인식 ----------------
    private fun toggleListen() { if (listening) { try { sr?.stopListening() } catch (e: Exception) {} } else startListening() }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            reply("이 폰에서 음성인식을 못 찾았어. 구글 앱(음성 입력)을 켜 줘. 그동안 글자로 써도 돼."); return
        }
        speaker.stop()
        val r = sr ?: SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(listener); sr = it }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try { r.startListening(i); setListening(true) } catch (e: Exception) { setListening(false); status.text = "음성인식을 시작 못 했어" }
    }

    private fun setListening(on: Boolean) {
        listening = on
        hud.listening = on
        status.text = if (on) "듣는 중…" else "눌러서 말하기"
        micTv.text = if (on) "● 마이크 켜짐" else "● 마이크 꺼짐"
        micTv.setTextColor(if (on) C.CYAN else C.MUTE)
        if (!on) { hud.level = 0f; volTv.text = "음량 --" }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { partial.text = "" }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {
            val lv = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            hud.level = lv
            volTv.text = "음량 ${(lv * 100).toInt()}%"
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { status.text = "알아듣는 중…" }
        override fun onPartialResults(b: Bundle?) {
            b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { partial.text = it }
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onError(error: Int) {
            setListening(false)
            status.text = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "못 알아들었어. 다시 눌러 줘"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷 연결을 확인해 줘"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요해"
                else -> "음성인식 오류 ($error). 다시 눌러 줘"
            }
        }
        override fun onResults(results: Bundle?) {
            setListening(false)
            partial.text = ""
            val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (t.isBlank()) { status.text = "못 알아들었어. 다시 눌러 줘"; return }
            var cmd = t
            val ww = prefs.wakeWord.replace(" ", "")
            if (ww.isNotEmpty() && cmd.replace(" ", "").startsWith(ww)) {
                val rx = Regex("^" + ww.map { Regex.escape(it.toString()) }.joinToString("\\s*"))
                cmd = cmd.replace(rx, "").trim().trimStart(',', '.', '!').trim()
                if (cmd.isEmpty()) { startListening(); return }
            }
            submit(cmd)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startListening()
        if (requestCode == REQ_FIRST) ListenService.sync(this)
    }
}
