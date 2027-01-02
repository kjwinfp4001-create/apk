package com.example.ttalkkak

import kotlin.math.hypot

/** 저장한 손동작 하나. wait = 앞 동작이 끝나고 쉬는 시간, hold = 끝에서 꾹 누르는 시간, pts = (x, y, 시간ms) */
data class Act(val wait: Long, val ms: Long, val hold: Long, val pts: List<FloatArray>) {
    fun encode() = "$wait,$ms,$hold," + pts.joinToString("/") { "${it[0].toInt()}:${it[1].toInt()}:${it[2].toInt()}" }
    companion object {
        fun decode(s: String): Act? = try {
            val p = s.split(",")
            val pts = p[3].split("/").map { q -> q.split(":").let { floatArrayOf(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) } }
            Act(p[0].toLong(), p[1].toLong(), p[2].toLong(), pts)
        } catch (e: Exception) { null }
    }
}

object Logic {
    /** 이어폰이 보내는 신호 → 몇 번 누른 것인지 (1은 한 번 누른 신호라 모아서 셈). 이어폰은 두 번=다음 곡, 세 번=이전 곡으로 보내는 게 많음 */
    fun presses(keyCode: Int) = when (keyCode) {
        79, 85, 86, 126, 127 -> 1   // HEADSETHOOK, PLAY_PAUSE, STOP, PLAY, PAUSE
        87 -> 2                     // NEXT
        88 -> 3                     // PREVIOUS
        else -> 0
    }

    /** 화면 어디쯤인지 말로 */
    fun zone(x: Float, y: Float, w: Int, h: Int): String {
        val col = if (x < w / 3f) "왼쪽" else if (x > w * 2 / 3f) "오른쪽" else ""
        val row = if (y < h / 3f) "위" else if (y > h * 2 / 3f) "아래" else ""
        return when {
            col.isEmpty() && row.isEmpty() -> "화면 가운데"
            col.isEmpty() -> "가운데 $row"
            row.isEmpty() -> "$col 가운데"
            else -> "$col $row"
        }
    }

    /** 이어폰 버튼 앱이 소리 낸 다른 앱보다 먼저 버튼을 받게 다시 나서야 하는 때 */
    enum class Claim { NOW, LATER, CANCEL, NONE }
    fun claim(newSound: Boolean, anySound: Boolean, hadSound: Boolean, duringVideo: Boolean) = when {
        duringVideo -> if (newSound) Claim.NOW else Claim.NONE
        newSound -> Claim.CANCEL
        hadSound && !anySound -> Claim.LATER
        else -> Claim.NONE
    }

    /** 손가락 기록을 동작으로. moveTh 안에서 끝나면 터치, 끌다가 0.5초 넘게 멈추면 드래그+꾹 */
    fun classify(pts: List<FloatArray>, upT: Float, wait: Long, moveTh: Float, stillR: Float, holdMs: Long = 500): Act {
        val s = pts.first(); val e = pts.last()
        if (pts.maxOf { hypot(it[0] - s[0], it[1] - s[1]) } <= moveTh)
            return Act(wait, upT.toLong().coerceAtLeast(60), 0, listOf(floatArrayOf(s[0], s[1], 0f)))
        var i = pts.size - 1
        while (i > 0 && hypot(pts[i - 1][0] - e[0], pts[i - 1][1] - e[1]) <= stillR) i--
        val hold = (upT - pts[i][2]).toLong()
        return if (hold >= holdMs) Act(wait, pts[i][2].toLong().coerceAtLeast(50), hold, thin(pts.subList(0, i + 1)))
        else Act(wait, upT.toLong().coerceAtLeast(100), 0, thin(pts))
    }

    fun thin(p: List<FloatArray>, max: Int = 60): List<FloatArray> =
        if (p.size <= max) p else List(max) { k -> p[(k.toLong() * (p.size - 1) / (max - 1)).toInt()] }

    /** 드래그 길을 시간 조각으로 나눔 (이어 붙이면 원래 속도) */
    fun segments(a: Act, chunkMs: Long = 150): List<Pair<List<FloatArray>, Long>> {
        val k = a.ms / a.pts.last()[2].coerceAtLeast(1f)
        val chunk = maxOf(chunkMs, a.ms / 20)
        val out = ArrayList<Pair<List<FloatArray>, Long>>()
        var cur = arrayListOf(a.pts[0])
        for (j in 1 until a.pts.size) {
            cur += a.pts[j]
            val dur = ((a.pts[j][2] - cur[0][2]) * k).toLong()
            if (dur >= chunk || j == a.pts.size - 1) { out += cur.toList() to dur.coerceAtLeast(1); cur = arrayListOf(a.pts[j]) }
        }
        return out
    }
}

/** 한 번·두 번·세 번 누르기 세기. 여러 신호가 window 안에 오면 모아서 한 번에 알림 */
class PressCounter(private val window: Long = 450) {
    var count = 0; private set
    var due = 0L; private set
    /** 바로 정해졌으면 그 번호, 더 기다려야 하면 0 */
    fun key(p: Int, now: Long): Int {
        if (p == 0) return 0
        if (p > 1) { reset(); return p }
        count = if (count > 0 && now < due) count + 1 else 1
        due = now + window
        return if (count >= 3) { reset(); 3 } else 0
    }
    fun tick(now: Long): Int = if (count > 0 && now >= due) { val c = count; reset(); c } else 0
    private fun reset() { count = 0; due = 0 }
}
