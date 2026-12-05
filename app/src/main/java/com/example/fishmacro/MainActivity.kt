package com.example.fishmacro

import android.app.Activity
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

/** 앱 첫 화면 (디자인 A · 다크 글래스) */
class MainActivity : Activity() {
    private val REQ_CAP = 7
    private val BG = Color.rgb(11, 18, 32)
    private val CARD = Color.rgb(17, 26, 44)
    private val LINE = Color.rgb(30, 42, 64)
    private val TEXT = Color.rgb(230, 237, 247)
    private val SUB = Color.rgb(139, 155, 180)
    private val MINT = Color.rgb(94, 234, 212)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(c: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(c); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke)
    }
    private fun label(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private lateinit var steps: LinearLayout
    private lateinit var stats: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.statusBarColor = BG; window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(BG)
            setPadding(dp(24), dp(40), dp(24), dp(28))
        }
        // 머리: 아이콘 + 제목
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("≋", 24f, MINT, true).apply {
            gravity = Gravity.CENTER; background = round(Color.rgb(18, 49, 47), 14)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(12) }
        })
        head.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("낚시 매크로", 22f, TEXT, true))
            addView(label("King Legacy 자동 낚시", 13f, SUB))
        })
        root.addView(head)
        root.addView(label("아래 3단계를 한 번만 하면 돼요. 끝나면 게임으로 넘어가서 패널에서 범위를 지정하세요.", 14f, Color.rgb(169, 182, 202)).apply {
            setPadding(0, dp(18), 0, dp(14)); setLineSpacing(0f, 1.4f)
        })
        steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(steps)
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })
        stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = round(CARD, 18)
            setPadding(dp(8), dp(14), dp(8), dp(14))
        }
        root.addView(stats)
        root.addView(label("▶  화면 캡처 시작", 18f, BG, true).apply {
            gravity = Gravity.CENTER; background = round(MINT, 18)
            layoutParams = LinearLayout.LayoutParams(-1, dp(60)).apply { topMargin = dp(12) }
            setOnClickListener { startCapture() }
        })
        setContentView(ScrollView(this).apply {
            isFillViewport = true; setBackgroundColor(BG); addView(root)
        })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val overlay = Settings.canDrawOverlays(this)
        val a11y = TouchService.inst != null
        steps.removeAllViews()
        steps.addView(stepCard(1, "다른 앱 위에 표시", if (overlay) "허용됨" else "눌러서 허용하기", overlay) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        steps.addView(stepCard(2, "접근성 서비스", if (a11y) "켜짐 · 자동 터치에 사용" else "눌러서 켜기 (제한된 설정 허용 필요)", a11y) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        steps.addView(stepCard(3, "화면 캡처", "\"전체 화면\"을 골라 주세요", false, current = overlay && a11y) { startCapture() })

        val p = getSharedPreferences("cfg", MODE_PRIVATE)
        stats.removeAllViews()
        fun stat(v: String, n: String, c: Int) = stats.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            addView(label(v, 20f, c, true).apply { gravity = Gravity.CENTER })
            addView(label(n, 11f, SUB).apply { gravity = Gravity.CENTER })
        })
        val avg = p.getFloat("avgPow4", -1f)
        stat(if (avg >= 0) "${(avg * 100).toInt()}%" else "-", "최근 평균 파워", MINT)
        stat("${p.getInt("catches", 0)}", "잡은 수", TEXT)
        stat(if (p.getFloat("hold4", -1f) > 0) "${p.getFloat("hold4", 0f).toInt()}ms" else "-", "누르는 시간", TEXT)
    }

    private fun stepCard(n: Int, title: String, sub: String, done: Boolean, current: Boolean = false, f: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = round(CARD, 18, if (current) MINT else LINE)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            addView(label(if (done) "✓" else "$n", 16f, if (done) BG else MINT, true).apply {
                gravity = Gravity.CENTER
                background = if (done) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(MINT) }
                else GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(dp(2), MINT) }
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(14) }
            })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(title, 15f, TEXT, true))
                addView(label(sub, 12f, SUB).apply { setPadding(0, dp(2), 0, 0) })
            })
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
        if (req != REQ_CAP || res != RESULT_OK || data == null) return
        startForegroundService(Intent(this, FishService::class.java).putExtra("code", res).putExtra("data", data))
        moveTaskToBack(true)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
