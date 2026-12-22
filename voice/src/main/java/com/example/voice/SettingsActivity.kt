package com.example.voice

import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var name: EditText
    private lateinit var wake: Switch
    private lateinit var wakeWord: EditText
    private lateinit var shake: Switch
    private lateinit var shakeLv: SeekBar
    private lateinit var noti: Switch
    private lateinit var home: Switch
    private lateinit var auto: Switch
    private lateinit var voice: Switch
    private lateinit var rate: SeekBar
    private lateinit var a11yBtn: TextView
    private lateinit var overlayBtn: TextView

    private fun dp(v: Number) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }

        val scroll = ScrollView(this).apply { setBackgroundColor(C.BG) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(24)) }
        scroll.addView(col)
        scroll.setOnApplyWindowInsetsListener { v, ins ->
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
            v.setPadding(0, top, 0, bottom)
            ins
        }

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setColorFilter(C.CYAN)
            background = Ui.ripple(Ui.round(this@SettingsActivity, C.a(C.CYAN, .08f), 6, 1f, C.a(C.CYAN, .45f)))
            contentDescription = "뒤로"
            setOnClickListener { finish() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(Ui.text(this, "설정", 26f, C.TEXT, true),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(14) })
        col.addView(header)

        section(col, "비서")
        name = field(prefs.name)
        row(col, "비서 이름", null, name, wide = true)

        section(col, "부르기 방법 (여러 개 같이 켜도 돼)")
        row(col, "화면 버튼", "앱에서 가운데 원 누르기 · 항상 켜짐", Ui.text(this, "켜짐", 14f, C.CYAN))
        wake = sw(prefs.wake)
        row(col, "호출어", "화면이 꺼져 있어도 이름을 부르면 들어 · 배터리를 더 써", wake)
        wakeWord = field(prefs.wakeWord)
        row(col, "호출어 말", "예: 헤이 비서, 자비스야", wakeWord, wide = true)
        shake = sw(prefs.shake)
        row(col, "흔들기", "폰을 두 번 흔들면 듣기 시작", shake)
        shakeLv = SeekBar(this).apply { max = 2; progress = prefs.shakeLv - 1; tint(this) }
        row(col, "흔들기 세기", "왼쪽 살살 · 가운데 보통 · 오른쪽 세게", shakeLv, wide = true)
        noti = sw(prefs.noti)
        row(col, "알림창 버튼", "알림에 말하기 버튼 + 빠른 설정에 \"비서\" 버튼", noti)
        home = sw(prefs.home)
        row(col, "홈 버튼 길게", "기본 비서 앱으로 고르면 돼 · 폰에 따라 안 될 수 있어", home)
        auto = sw(prefs.autoListen)
        row(col, "앱 열면 바로 듣기", null, auto)

        section(col, "목소리")
        voice = sw(prefs.voice)
        row(col, "소리로 대답", null, voice)
        rate = SeekBar(this).apply { max = 8; progress = ((prefs.rate - 0.7f) * 10).toInt().coerceIn(0, 8); tint(this) }
        row(col, "말하기 속도", "왼쪽 느리게 · 오른쪽 빠르게", rate, wide = true)

        section(col, "권한")
        a11yBtn = button(col, "") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        overlayBtn = button(col, "") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        button(col, "기본 비서 앱 고르기 (홈 버튼 길게)") {
            try { startActivity(Intent("android.settings.MANAGE_DEFAULT_APPS_SETTINGS")) }
            catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
        button(col, "마이크·연락처·카메라 권한") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        val save = Ui.primary(this, "저장").apply { setOnClickListener { save() } }
        col.addView(save, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(24) })

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        a11yBtn.text = "클로드 자동 보내기 (접근성): " + if (ClaudeService.enabled(this)) "켜짐" else "꺼짐 → 켜기"
        overlayBtn.text = "호출어·흔들기로 화면 띄우기 (다른 앱 위에 표시): " + if (Settings.canDrawOverlays(this)) "켜짐" else "꺼짐 → 켜기"
    }

    private fun save() {
        prefs.name = name.text.toString().trim().ifEmpty { "비서" }
        prefs.wake = wake.isChecked
        prefs.wakeWord = wakeWord.text.toString().trim().ifEmpty { "헤이 비서" }
        prefs.shake = shake.isChecked
        prefs.shakeLv = shakeLv.progress + 1
        prefs.noti = noti.isChecked
        prefs.home = home.isChecked
        prefs.autoListen = auto.isChecked
        prefs.voice = voice.isChecked
        prefs.rate = 0.7f + rate.progress / 10f

        val need = mutableListOf<String>()
        if ((prefs.wake || prefs.shake || prefs.noti) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && (prefs.wake || prefs.shake || prefs.noti) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) { requestPermissions(need.toTypedArray(), 9); return }
        finishSave()
    }

    private fun finishSave() {
        ListenService.sync(this)
        if (prefs.noti && Build.VERSION.SDK_INT >= 33) {
            try {
                getSystemService(StatusBarManager::class.java).requestAddTileService(
                    ComponentName(this, AssistTile::class.java), prefs.name,
                    Icon.createWithResource(this, R.drawable.ic_mic), mainExecutor) { }
            } catch (e: Exception) {}
        }
        if (prefs.home) {
            Toast.makeText(this, "기본 비서 앱 고르기에서 \"비서\"를 골라 줘", Toast.LENGTH_LONG).show()
        }
        Toast.makeText(this, "저장했어", Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 9) finishSave()
    }

    // ---- 작은 조각들 ----
    private fun section(col: LinearLayout, t: String) {
        col.addView(Ui.text(this, t, 13f, C.YELLOW),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(22) })
    }

    private fun row(col: LinearLayout, title: String, sub: String?, control: View, wide: Boolean = false) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(Ui.text(this, title, 16f, C.TEXT))
        if (sub != null) left.addView(Ui.text(this, sub, 12f, C.MUTE))
        r.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val w = if (wide) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        w.marginStart = dp(12)
        r.addView(control, w)
        col.addView(r)
        col.addView(View(this).apply { setBackgroundColor(C.a(C.CYAN, .15f)) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
    }

    private fun sw(on: Boolean) = Switch(this).apply {
        isChecked = on
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(C.CYAN, 0xFF8EA3C4.toInt()))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(C.a(C.CYAN, .5f), 0xFF2A3E55.toInt()))
    }

    private fun field(v: String) = EditText(this).apply {
        setText(v); setTextColor(C.TEXT); textSize = 16f; isSingleLine = true
        background = Bracket(this@SettingsActivity); setPadding(dp(12), dp(10), dp(12), dp(10))
    }

    private fun tint(s: SeekBar) {
        s.progressTintList = ColorStateList.valueOf(C.CYAN)
        s.thumbTintList = ColorStateList.valueOf(C.CYAN)
    }

    private fun button(col: LinearLayout, t: String, click: () -> Unit): TextView {
        val b = Ui.chip(this, t).apply { setOnClickListener { click() }; minHeight = dp(48); setPadding(dp(14), dp(10), dp(14), dp(10)) }
        col.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        return b
    }
}
