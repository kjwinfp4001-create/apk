package com.example.fishmacro

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast

/** 알림을 눌렀을 때: 앱 화면 없이(투명) 바로 매크로 켜기 */
class RelaunchActivity : Activity() {
    private val REQ = 9

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        // 패널이 떠 있으면 허락 창 없이 낚시만 다시 시작
        if (FishService.alive) {
            startService(Intent(this, FishService::class.java).setAction("resume"))
            finish(); return
        }
        if (!Settings.canDrawOverlays(this) || TouchService.inst == null) {
            Toast.makeText(this, "앱에서 준비 단계를 먼저 끝내세요", Toast.LENGTH_SHORT).show()
            finish(); return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ && res == RESULT_OK && data != null)
            startForegroundService(Intent(this, FishService::class.java)
                .putExtra("code", res).putExtra("data", data).putExtra("autoRun", true))
        finish()
    }
}
