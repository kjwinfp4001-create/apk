package com.example.fishmacro

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** 앱 첫 화면 (흰색 · 검정 · 노랑, 줄로 구분하는 메모 느낌) */
class MainActivity : Activity() {
    private val REQ_CAP = 7
    private val BG = Color.WHITE
    private val INK = Color.rgb(17, 17, 17)
    private val SUB = Color.rgb(85, 85, 85)
    private val YEL = Color.rgb(255, 212, 0)
    private val MONO = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun label(t: String, size: Float, color: Int, bold: Boolean = false, mono: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (mono) typeface = MONO else if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun line(th: Int = 1) = View(this).apply { setBackgroundColor(INK); layoutParams = LinearLayout.LayoutParams(-1, dp(th)) }

    private lateinit var steps: LinearLayout
    private lateinit var stats: LinearLayout
    private lateinit var settings: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.statusBarColor = BG; window.navigationBarColor = BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(BG)
            setPadding(dp(24), dp(40), dp(24), dp(28))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(0, 0, 0, dp(10)) }
        head.addView(label("낚시 매크로", 24f, INK, true))
        head.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        head.addView(label("KING LEGACY", 12f, SUB, mono = true))
        root.addView(head); root.addView(line(2))

        root.addView(label("준비 3단계", 12f, SUB, true).apply { setPadding(0, dp(22), 0, dp(6)) })
        steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(steps)
        root.addView(label("범위는 게임 화면 패널에서 지정", 12f, SUB).apply { setPadding(0, dp(14), 0, 0) })

        root.addView(label("설정", 12f, SUB, true).apply { setPadding(0, dp(22), 0, dp(6)) })
        root.addView(line())
        settings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(settings)

        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })
        root.addView(label("지난 기록", 12f, SUB, true).apply { setPadding(0, dp(16), 0, dp(6)) })
        root.addView(line())
        stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(stats)
        root.addView(line())
        root.addView(label("화면 캡처 시작", 17f, INK, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(YEL); cornerRadius = dp(4).toFloat(); setStroke(dp(2), INK) }
            layoutParams = LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) }
            setOnClickListener { startCapture() }
        })
        setContentView(ScrollView(this).apply { isFillViewport = true; setBackgroundColor(BG); addView(root) })
        handleAuto(intent)
    }

    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); setIntent(i); handleAuto(i) }

    // 알림을 눌러 들어온 경우: 매크로가 꺼져 있으면 바로 화면 캡처 시작
    private var autoRun = false
    private fun handleAuto(i: Intent?) {
        if (i?.getBooleanExtra("autoStart", false) != true) return
        i.removeExtra("autoStart")
        if (FishService.alive) { toast("매크로가 이미 켜져 있어요"); return }
        autoRun = true; startCapture()
    }

    // 앱에 들어오면 "눌러서 매크로 켜기" 알림을 띄움 (설정에서 끄면 지움)
    private fun updateRelaunchNoti() {
        val nm = getSystemService(NotificationManager::class.java)
        if (!getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("relaunchNoti", true)) { nm.cancel(2); return }
        nm.createNotificationChannel(NotificationChannel("relaunch", "매크로 다시 켜기", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 2,
            Intent(this, RelaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(2, Notification.Builder(this, "relaunch")
            .setContentTitle("눌러서 매크로 켜기").setContentText("매크로가 꺼졌을 때 누르면 바로 다시 시작")
            .setSmallIcon(android.R.drawable.ic_menu_compass).setContentIntent(pi).setOngoing(true).build())
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val overlay = Settings.canDrawOverlays(this)
        val a11y = TouchService.inst != null
        steps.removeAllViews()
        steps.addView(step(1, "다른 앱 위에 표시", null, overlay) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        steps.addView(step(2, "접근성 서비스", if (a11y) null else "제한된 설정 허용 필요", a11y) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        steps.addView(step(3, "화면 캡처", "\"전체 화면\" 선택", false) { startCapture() })

        val p = getSharedPreferences("cfg", MODE_PRIVATE)
        updateRelaunchNoti()
        settings.removeAllViews()
        fun toggle(key: String, title: String, sub: String, def: Boolean = false) {
            val on = p.getBoolean(key, def)
            settings.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    addView(label(title, 15f, INK, true))
                    addView(label(sub, 12f, SUB))
                })
                addView(label(if (on) " 켜짐 " else " 꺼짐 ", 13f, INK, true).apply {
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = GradientDrawable().apply { setColor(if (on) YEL else BG); cornerRadius = dp(3).toFloat(); setStroke(dp(if (on) 2 else 1), INK) }
                })
                setOnClickListener { p.edit().putBoolean(key, !on).apply(); refresh() }
            })
            settings.addView(line())
        }
        toggle("uMode", "U버전 (새 낚시 화면)", "켜면 업데이트된 새 낚시 화면(갈색 틀 물고기 바, 세로 노란 게이지)으로 인식. 끄면 지금 매크로. U버전에선 물고기 구분 꺼짐")
        toggle("jumpOn", "점프 후 던지기", "차징 전에 점프 버튼을 0.2초 누름 (패널에서 점프 위치 지정)")
        toggle("legendOnly", "물고기 구분", "작은 칸이 기준보다 크면(낮은 등급) 낚싯대 칸 2번 탭으로 건너뜀 (패널에서 낚싯대 칸 지정)")
        // 물고기 구분 기준: [−] 40% [+]
        val pct = p.getInt("legendPct", 40)
        settings.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                addView(label("작은 칸 크기 기준", 15f, INK, true))
                addView(label("에픽 40% · 전설 38%", 12f, SUB))
            })
            fun btn(t: String, d: Int) = label(t, 18f, INK, true).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
                background = GradientDrawable().apply { setColor(BG); cornerRadius = dp(3).toFloat(); setStroke(dp(1), INK) }
                setOnClickListener { p.edit().putInt("legendPct", (pct + d).coerceIn(30, 50)).apply(); refresh() }
            }
            addView(btn("−", -1))
            addView(label("$pct%", 17f, INK, mono = true).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(64), -2) })
            addView(btn("+", 1))
        })
        settings.addView(line())
        // 가운데 맞추기: [약] [중] [강]
        val cm = p.getInt("centerMode", 2)
        settings.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                addView(label("가운데 맞추기", 15f, INK, true))
                addView(label("물고기를 작은 칸 1/2 지점에 두는 세기", 12f, SUB))
            })
            for ((i, t) in listOf("약", "중", "강").withIndex()) addView(label(t, 15f, INK, true).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(40)).apply { setMargins(dp(4), 0, 0, 0) }
                background = GradientDrawable().apply { setColor(if (i == cm) YEL else BG); cornerRadius = dp(3).toFloat(); setStroke(dp(if (i == cm) 2 else 1), INK) }
                setOnClickListener { p.edit().putInt("centerMode", i).apply(); refresh() }
            })
        })
        settings.addView(line())
        toggle("relaunchNoti", "다시 켜기 알림", "앱에 들어오면 알림이 생김, 매크로가 꺼졌을 때 누르면 바로 다시 시작", true)
        toggle("lowLag", "렉 줄이기", "화면 분석을 초당 20번만 (폰이 뜨거울 때 켜기, 반응이 조금 느려질 수 있음)")
        stats.removeAllViews()
        fun stat(name: String, v: String, mark: Boolean, first: Boolean) {
            if (!first) stats.addView(View(this).apply { setBackgroundColor(INK); layoutParams = LinearLayout.LayoutParams(dp(1), -1) })
            stats.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(if (first) 0 else dp(12), dp(10), 0, dp(10))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                addView(label(name, 11f, SUB))
                addView(label(if (mark) " $v " else v, 20f, INK, mono = true).apply { if (mark) setBackgroundColor(YEL) })
            })
        }
        val avg = p.getFloat("avgPow5", -1f)
        stat("평균 파워", if (avg >= 0) "${(avg * 100).toInt()}%" else "-", avg >= 0, true)
        stat("잡은 수", "${p.getInt("catches", 0)}", false, false)
        stat("지연", if (p.getFloat("gper5", -1f) > 0) "${p.getFloat("lat5", 80f).toInt()}ms" else "-", false, false)
    }

    private fun step(n: Int, title: String, sub: String?, done: Boolean, f: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))
            addView(label("$n.", 14f, INK, mono = true).apply { layoutParams = LinearLayout.LayoutParams(dp(26), -2) })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                addView(label(title, 15f, INK, true))
                if (sub != null) addView(label(sub, 12f, SUB))
            })
            addView(label(if (done) "완료" else "남음", 12f, if (done) SUB else INK, !done))
        })
        addView(line())
        setOnClickListener { f() }
    }

    private fun startCapture() {
        if (!Settings.canDrawOverlays(this)) { toast("1단계: 다른 앱 위에 표시를 먼저 허용하세요"); return }
        if (TouchService.inst == null) { toast("2단계: 접근성 서비스를 먼저 켜세요"); return }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAP)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != REQ_CAP) return
        if (res != RESULT_OK || data == null) { autoRun = false; return }
        startForegroundService(Intent(this, FishService::class.java).putExtra("code", res).putExtra("data", data).putExtra("autoRun", autoRun))
        autoRun = false
        moveTaskToBack(true)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
