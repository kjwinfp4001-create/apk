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

    override fun onServiceConnected() { inst = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { inst = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() { stroke = null }

    private fun point(x: Float, y: Float) = Path().apply { moveTo(x, y) }

    private fun send(s: GestureDescription.StrokeDescription) {
        dispatchGesture(GestureDescription.Builder().addStroke(s).build(), null, null)
    }

    /** 마지막 탭(눌렀다 떼기)을 시스템이 어떻게 처리했나: 상태창 표시용 */
    @Volatile var lastResult = "-"; private set

    /** ms 동안 누르고 떼기 (제스처 하나). 결과(완료/취소/거부)를 기록 */
    fun pressFor(x: Float, y: Float, ms: Long) = main.post {
        stroke = null; main.removeCallbacks(keepAlive)
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(point(x, y), 0, ms.coerceIn(1, 59_000))).build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { lastResult = "정상" }
            override fun onCancelled(d: GestureDescription?) { lastResult = "취소됨" }
        }, main)
        if (!ok) lastResult = "거부됨"
    }

    /**
     * 자체 리셋: 터치 쪽을 앱을 막 켰을 때처럼 되돌림.
     * 예약된 이어 붙이기·대기 중인 터치를 전부 지우고, 걸려 있는 누름이 있으면 확실히 끝냄.
     */
    fun resetAll() {
        main.removeCallbacksAndMessages(null)
        main.post {
            val s = stroke
            stroke = null
            if (s != null) try { send(s.continueStroke(point(hx, hy), 0, 1, false)) } catch (e: Exception) {}
            try { serviceInfo = serviceInfo } catch (e: Exception) {}   // 접근성 설정 다시 적용
            lastResult = "리셋함"
        }
    }

    /** 누르고 있기 (이미 누르고 있으면 그대로) */
    fun hold(x: Float, y: Float) = main.post {
        if (stroke != null) return@post
        hx = x; hy = y
        val s = GestureDescription.StrokeDescription(point(x, y), 0, 50, true)
        stroke = s; send(s)
        main.postDelayed(keepAlive, 300)
    }

    /** 누르고 있는 동안 계속 이어 줌 */
    private val keepAlive = object : Runnable {
        override fun run() {
            val s = stroke ?: return
            val n = s.continueStroke(point(hx, hy), 0, 50, true)
            stroke = n; send(n)
            main.postDelayed(this, 300)
        }
    }

    /** 누름이 끊긴 것 같을 때: 이어 붙이기를 버리고 새로 꾹 누르기 */
    fun reHold(x: Float, y: Float) = main.post {
        main.removeCallbacks(keepAlive)
        hx = x; hy = y
        val s = GestureDescription.StrokeDescription(point(x, y), 0, 50, true)
        stroke = s; send(s)
        main.postDelayed(keepAlive, 300)
    }

    /** 뗌이 안 들어간 것 같을 때: 아주 짧은 제스처로 기존 누름을 끝냄 */
    fun forceRelease(x: Float, y: Float) = main.post {
        main.removeCallbacks(keepAlive)
        stroke = null
        send(GestureDescription.StrokeDescription(point(x, y), 0, 1))
    }

    /** 진짜로 떼기 */
    fun release() = main.post {
        val s = stroke ?: return@post
        main.removeCallbacks(keepAlive)
        stroke = null
        send(s.continueStroke(point(hx, hy), 0, 1, false))
    }
}
