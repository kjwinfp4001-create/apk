package com.example.fishmacro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/** 접근성 제스처로 탭/길게누르기/떼기 */
class TouchService : AccessibilityService() {
    companion object {
        @Volatile var inst: TouchService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var down = false
    private var downAt = 0L

    override fun onServiceConnected() { inst = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { inst = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() { down = false }

    private fun stroke(x: Float, y: Float, ms: Long) {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, ms))
            .build()
        dispatchGesture(g, null, null)
    }

    /** 지금 이 스레드에서 바로 탭 (예약 탭용: 메인 스레드를 거치지 않아 더 정확) */
    fun pressNow(x: Float, y: Float, ms: Long) { down = false; stroke(x, y, ms) }

    /** 짧게 누르기 */
    fun press(x: Float, y: Float, ms: Long) = main.post { down = false; stroke(x, y, ms) }

    /** 계속 누르기 (30초 제스처, 25초마다 갱신) */
    fun hold(x: Float, y: Float) = main.post {
        val now = System.currentTimeMillis()
        if (down && now - downAt < 25_000) return@post
        down = true; downAt = now
        stroke(x, y, 30_000)
    }

    /** 떼기: 새 제스처를 보내 이전 길게누르기를 취소 */
    fun release() = main.post {
        if (!down) return@post
        down = false
        stroke(1f, 1f, 1)
    }
}
