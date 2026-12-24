package com.example.daesinson

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.animation.AnticipateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** 화살 하나 */
class MainActivity : Activity() {
    private lateinit var arrow: ImageView
    private lateinit var msg: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (BuildConfig.HOOK) intent.getStringExtra("key")?.let { Prefs(this).key = it }
        val d = resources.displayMetrics
        arrow = ImageView(this).apply {
            setImageResource(R.drawable.arrow); scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "시작"
            setOnClickListener { tap() }
            setOnLongClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)); true }
        }
        msg = TextView(this).apply { textSize = 16f; setTextColor(0xFFB3A6C4.toInt()); gravity = Gravity.CENTER; setPadding(48, 40, 48, 0) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; clipChildren = false
            val hh = (minOf(d.heightPixels * .7f, d.widthPixels * 1.75f)).toInt()
            addView(arrow, LinearLayout.LayoutParams((hh * .42f).toInt(), hh)); addView(msg)
        }
        setContentView(FrameLayout(this).apply { clipChildren = false; addView(col, FrameLayout.LayoutParams(-1, -1)) })
    }

    private val live = object : Runnable { override fun run() { look(); msg.postDelayed(this, 400) } }
    override fun onResume() { super.onResume(); arrow.animate().cancel(); arrow.translationY = 0f; msg.removeCallbacks(live); live.run() }
    override fun onPause() { super.onPause(); msg.removeCallbacks(live) }

    private fun look() {
        val last = Prefs(this).last
        val t = if (VoiceService.on) "켜짐 · 누르면 꺼짐\n${Core.status}\n방금 들은 말: ${VoiceService.heard.ifEmpty { "아직 없음" }}" + (if (VoiceService.trouble.isNotEmpty()) "\n${VoiceService.trouble}" else "")
            else "누르면 시작" + if (last.isNotEmpty()) "\n마지막: $last" else ""
        if (msg.text.toString() != t) msg.text = t
        arrow.contentDescription = if (VoiceService.on) "끄기" else "시작"
        arrow.alpha = if (VoiceService.on) 1f else .85f
    }

    private fun tap() {
        if (VoiceService.on) { stopService(Intent(this, VoiceService::class.java)); arrow.postDelayed({ look() }, 200); return }
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (Prefs(this).key.isEmpty() || !HandService.enabled(this) || !mic) { startActivity(Intent(this, SettingsActivity::class.java)); return }
        if (HandService.inst == null) { Toast.makeText(this, "접근성에서 이 앱을 껐다가 다시 켜 주세요", Toast.LENGTH_LONG).show(); startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)); return }
        startForegroundService(Intent(this, VoiceService::class.java))
        arrow.animate().translationY(-resources.displayMetrics.heightPixels * 1.2f).setDuration(480).setInterpolator(AnticipateInterpolator())
            .withEndAction { moveTaskToBack(true) }.start()
    }
}
