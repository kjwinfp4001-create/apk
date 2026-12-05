package com.example.fishmacro

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val REQ_CAP = 7

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 96, 48, 48) }
        fun btn(t: String, f: () -> Unit) = root.addView(Button(this).apply { text = t; setOnClickListener { f() } })
        root.addView(TextView(this).apply {
            text = "1) 다른 앱 위에 표시 허용\n2) 접근성 서비스 켜기\n3) 화면 캡처 시작\n게임에서: 패널의 [누를곳]·[영역] 지정 후 [시작]"
            textSize = 16f
        })
        btn("1. 오버레이 권한") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        btn("2. 접근성 설정 열기") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("3. 화면 캡처 시작") {
            if (!Settings.canDrawOverlays(this)) { toast("오버레이 권한 먼저"); return@btn }
            if (TouchService.inst == null) { toast("접근성 서비스 먼저"); return@btn }
            val mpm = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAP)
        }
        setContentView(root)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != REQ_CAP || res != RESULT_OK || data == null) return
        val i = Intent(this, FishService::class.java)
            .putExtra("code", res).putExtra("data", data)
        startForegroundService(i)
        moveTaskToBack(true)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
