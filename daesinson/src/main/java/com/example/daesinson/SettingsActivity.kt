package com.example.daesinson

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class SettingsActivity : Activity() {
    private val dp by lazy { resources.displayMetrics.density }
    private fun d(v: Int) = (v * dp).toInt()
    private val ink = 0xFFF6F0FF.toInt(); private val sub = 0xFFB3A6C4.toInt(); private val gold = 0xFFE2B84A.toInt()
    private lateinit var col: LinearLayout
    private var typed = ""
    private var note = ""
    private var denied = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (!BuildConfig.HOOK) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) // 키가 화면 사진에 안 찍히게
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sv = ScrollView(this).apply { addView(col) }
        sv.setOnApplyWindowInsetsListener { v, w -> val i = w.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime()); v.setPadding(d(20), i.top + d(16), d(20), i.bottom + d(24)); w }
        sv.clipToPadding = false
        setContentView(sv)
    }
    override fun onResume() { super.onResume(); draw() }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(c, p, r); denied = r.firstOrNull() == PackageManager.PERMISSION_DENIED && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO); draw() }

    private fun tv(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply { text = t; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun head(t: String) = col.addView(tv(t, 17f, gold, true).apply { setPadding(0, d(26), 0, d(6)) })
    private fun info(t: String) = col.addView(tv(t, 14f, sub).apply { setPadding(0, d(4), 0, d(8)) })
    private fun row(l: String, r: String, on: Boolean?, f: () -> Unit) {
        val v = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = d(56); setPadding(0, d(6), 0, d(6)); isClickable = true; setOnClickListener { f() }
            addView(tv(l, 16f, ink), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tv(r, 15f, if (on == false) 0xFFFF9A8A.toInt() else if (on == true) gold else sub, true).apply { setPadding(d(12), 0, 0, 0) })
        }
        col.addView(v); col.addView(View(this).apply { setBackgroundColor(0xFF5B4C70.toInt()) }, LinearLayout.LayoutParams(-1, 1))
    }
    private fun btn(t: String, main: Boolean, f: () -> Unit) = tv(t, 16f, if (main) 0xFF15111C.toInt() else ink, true).apply {
        gravity = Gravity.CENTER; minHeight = d(52); setOnClickListener { f() }
        background = GradientDrawable().apply { if (main) setColor(gold) else setStroke(d(2), 0xFF5B4C70.toInt()) }
    }

    private fun draw() {
        val p = Prefs(this); col.removeAllViews()
        col.addView(tv("설정", 28f, ink, true))

        head("1. 제미나이 무료 키")
        val e = EditText(this).apply {
            hint = if (p.key.isEmpty()) "키 붙여넣기" else "저장됨 · 바꾸려면 새 키 붙여넣기"; setHintTextColor(sub); setTextColor(ink); textSize = 16f; setText(typed)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setPadding(d(12), d(14), d(12), d(14))
            background = GradientDrawable().apply { setStroke(d(2), 0xFF5B4C70.toInt()) }
        }
        col.addView(e, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(10) })
        val two = LinearLayout(this)
        two.addView(btn("키 받기", false) { typed = e.text.toString(); startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = d(10) })
        two.addView(btn("저장하고 시험", true) {
            val k = e.text.toString().trim(); if (k.isNotEmpty()) p.key = k
            typed = ""; note = if (p.key.isEmpty()) "키를 먼저 넣어 주세요" else "시험하는 중…"; draw()
            if (p.key.isNotEmpty()) Thread { val r = Gemini.test(p.key); runOnUiThread { note = r; draw() } }.start()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(two)
        if (note.isNotEmpty()) col.addView(tv(note, 16f, gold, true).apply { setPadding(0, d(10), 0, 0) })
        info("키는 폰 안에 암호화해서 저장돼요. 일을 시킨 동안 화면 사진이 구글로 가고, 무료 키로 보낸 내용은 구글 제품 개선에 쓰일 수 있어요.")

        head("2. 권한")
        val acc = HandService.enabled(this)
        row("접근성 (화면 보기·누르기)", if (acc) "켜짐" else "켜기", acc) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        row("마이크", if (mic) "켜짐" else "켜기", mic) {
            val l = arrayListOf(Manifest.permission.RECORD_AUDIO); if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
            if (mic || denied) appInfo() else requestPermissions(l.toTypedArray(), 1)
        }
        if (!acc) { info("접근성에서 “설치된 앱 → 대신손”을 켜요. “제한된 설정”이라고 막히면 아래 앱 정보에서 오른쪽 위 ⋮ → “제한된 설정 허용”을 누르고 다시 켜요."); row("앱 정보 열기", "열기", null) { appInfo() } }

        head("3. 안전")
        row("보내기·삭제 전에 물음표로 묻기", if (p.confirm) "켜짐" else "꺼짐", p.confirm) { p.confirm = !p.confirm; draw() }
        row("비밀번호·결제 화면에서 멈추기", if (p.guard) "켜짐" else "꺼짐", p.guard) { p.guard = !p.guard; draw() }
        row("끝나면 말로 알려주기", if (p.talk) "켜짐" else "꺼짐", if (p.talk) true else null) { p.talk = !p.talk; draw() }
        row("한 번에 최대 동작 수", "${p.max}번", null) { p.max = if (p.max >= 60) 10 else p.max + 10; draw() }

        head("말하는 법")
        info("“스타플레티나” 손 부르기\n“내일 7시 알람 맞춰줘” 일 시키기\n“멈춰” 하던 일 멈추기 (볼륨 아래 키도 돼요)\n물음표가 뜨면 “응” 또는 “아니”\n“스타플레티나 더 월드” 5초 시간 정지\n3분 동안 말이 없으면 손이 사라져요")
    }
    private fun appInfo() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
}
