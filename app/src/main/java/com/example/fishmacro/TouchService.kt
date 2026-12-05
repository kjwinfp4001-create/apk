package com.example.fishmacro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/**
 * 접근성 제스처로 화면 누르기.
 * - pressFor: "몇 ms 동안 누르고 떼기"를 제스처 하나로 보냄 → 누르는 시간이 정확함 (던지기용)
 * - hold / release: 이어지는 제스처로 누르고 있다가 진짜로 뗌 (낚기용)
 */
class TouchService : AccessibilityService() {
    companion object {
        @Volatile var inst: TouchService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var stroke: GestureDescription.StrokeDescription? = null   // 이어지는 중인 누름
    private var hx = 0f; private var hy = 0f
    private var wantHold = false        // 앱이 누르고 있길 원함
    private var gen = 0                  // 누름 묶음 번호 (오래된 신호 무시용)

    override fun onServiceConnected() { inst = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { inst = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() { stroke = null }

    private fun point(x: Float, y: Float) = Path().apply { moveTo(x, y) }

    private fun send(s: GestureDescription.StrokeDescription, g: Int = -1) {
        val cb = if (g < 0) null else object : GestureResultCallback() {
            // 시스템이 누름을 취소함 → 손이 떨어진 상태 → 아직 누르고 있어야 하면 바로 다시 누르기
            override fun onCancelled(d: GestureDescription?) {
                if (g != gen) return
                stroke = null; main.removeCallbacks(keepAlive)
                if (wantHold) startHold()
            }
        }
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(s).build(), cb, if (cb != null) main else null)
        if (!ok && g >= 0 && g == gen) { stroke = null; if (wantHold) main.postDelayed({ if (wantHold && stroke == null) startHold() }, 30) }
    }

    /** ms 동안 누르고 떼기 (제스처 하나) */
    fun pressFor(x: Float, y: Float, ms: Long) = main.post {
        stroke = null; wantHold = false; gen++; main.removeCallbacks(keepAlive)
        send(GestureDescription.StrokeDescription(point(x, y), 0, ms.coerceIn(1, 59_000)))
    }

    /** 누르고 있기 (이미 누르고 있으면 그대로) */
    fun hold(x: Float, y: Float) = main.post {
        hx = x; hy = y; wantHold = true
        if (stroke == null) startHold()
    }

    private fun startHold() {
        gen++
        val s = GestureDescription.StrokeDescription(point(hx, hy), 0, 50, true)
        stroke = s; send(s, gen)
        main.removeCallbacks(keepAlive); main.postDelayed(keepAlive, 200)
    }

    /** 누르고 있는 동안 계속 이어 줌 */
    private val keepAlive = object : Runnable {
        override fun run() {
            val s = stroke ?: run { if (wantHold) startHold(); return }
            val n = try { s.continueStroke(point(hx, hy), 0, 50, true) } catch (e: Exception) { null }
            if (n == null) { stroke = null; if (wantHold) startHold(); return }
            stroke = n; send(n, gen)
            main.postDelayed(this, 200)
        }
    }

    /** 진짜로 떼기 */
    fun release() = main.post {
        wantHold = false
        main.removeCallbacks(keepAlive)
        val s = stroke ?: return@post
        stroke = null; gen++
        val end = try { s.continueStroke(point(hx, hy), 0, 1, false) } catch (e: Exception) { null }
        if (end != null) send(end)
    }
}
