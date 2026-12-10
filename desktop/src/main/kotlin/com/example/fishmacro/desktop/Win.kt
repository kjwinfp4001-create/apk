package com.example.fishmacro.desktop

import com.example.fishmacro.BarState
import com.example.fishmacro.Detector
import com.example.fishmacro.UDetector
import com.sun.jna.Memory
import com.sun.jna.platform.win32.GDI32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinGDI
import com.sun.jna.platform.win32.WinUser
import java.io.File
import java.time.LocalDateTime
import kotlin.math.sqrt

/** 빠른 화면 캡처 (윈도우 GDI 직접 사용, 참고 프로그램의 mss와 같은 방식). 좌표는 실제 화면 픽셀 */
object Gdi {
    @Volatile var ok = true
    fun grab(x: Int, y: Int, w: Int, h: Int): IntArray? {
        if (!ok || w <= 0 || h <= 0) return null
        return try {
            val u = User32.INSTANCE; val g = GDI32.INSTANCE
            val screenDc = u.GetDC(null)
            val memDc = g.CreateCompatibleDC(screenDc)
            val bmp = g.CreateCompatibleBitmap(screenDc, w, h)
            val old = g.SelectObject(memDc, bmp)
            g.BitBlt(memDc, 0, 0, w, h, screenDc, x, y, GDI32.SRCCOPY)
            val bmi = WinGDI.BITMAPINFO()
            bmi.bmiHeader.biWidth = w; bmi.bmiHeader.biHeight = -h   // 위에서 아래로
            bmi.bmiHeader.biPlanes = 1; bmi.bmiHeader.biBitCount = 32; bmi.bmiHeader.biCompression = WinGDI.BI_RGB
            val mem = Memory(w.toLong() * h * 4)
            g.GetDIBits(memDc, bmp, 0, h, mem, bmi, WinGDI.DIB_RGB_COLORS)
            val px = mem.getIntArray(0, w * h)
            for (i in px.indices) px[i] = px[i] and 0xFFFFFF
            g.SelectObject(memDc, old); g.DeleteObject(bmp); g.DeleteDC(memDc); u.ReleaseDC(null, screenDc)
            px
        } catch (e: Throwable) { ok = false; Log.e("GDI 캡처 실패 → 기본 캡처로: ${e.message}"); null }
    }
}

/** 로블록스 창을 앞으로 */
object Roblox {
    fun toFront(): Boolean = try {
        val u = User32.INSTANCE
        var found: WinDef.HWND? = null
        u.EnumWindows({ hwnd, _ ->
            val buf = CharArray(256); u.GetWindowText(hwnd, buf, 256)
            val t = String(buf).trimEnd('\u0000')
            if (found == null && u.IsWindowVisible(hwnd) && t.contains("Roblox")) found = hwnd
            true
        }, null)
        val h = found
        if (h != null) {
            val wp = WinUser.WINDOWPLACEMENT(); u.GetWindowPlacement(h, wp)
            if (wp.showCmd == WinUser.SW_SHOWMINIMIZED) u.ShowWindow(h, WinUser.SW_RESTORE)   // 최소화돼 있을 때만 되살리기
            u.SetForegroundWindow(h)
        } else false
    } catch (e: Throwable) { Log.e("로블록스 창 앞으로 실패: ${e.message}"); false }
}

/** 모바일과 같은 크기로 보기: 모바일은 절반 해상도로 캡처하므로 PC 화면도 절반으로 줄여서 인식 */
fun half(px: IntArray, w: Int, h: Int): Triple<IntArray, Int, Int> {
    val w2 = w / 2; val h2 = h / 2
    if (w2 < 4 || h2 < 4) return Triple(px, w, h)
    val o = IntArray(w2 * h2)
    for (y in 0 until h2) for (x in 0 until w2) o[y * w2 + x] = px[(y * 2) * w + x * 2]
    return Triple(o, w2, h2)
}

/** 매크로 창을 강제로 맨 앞(키 입력 받는 창)으로: 로블록스가 앞에 있어도 */
object FrontWin {
    fun force(w: java.awt.Window) {
        try {
            val u = User32.INSTANCE
            val h = WinDef.HWND(com.sun.jna.Native.getWindowPointer(w))
            val fg = u.GetForegroundWindow()
            val fgT = u.GetWindowThreadProcessId(fg, null)
            val myT = u.GetWindowThreadProcessId(h, null)
            if (fgT != myT) u.AttachThreadInput(WinDef.DWORD(fgT.toLong()), WinDef.DWORD(myT.toLong()), true)
            u.ShowWindow(h, WinUser.SW_SHOW); u.BringWindowToTop(h); u.SetForegroundWindow(h); u.SetFocus(h)
            if (fgT != myT) u.AttachThreadInput(WinDef.DWORD(fgT.toLong()), WinDef.DWORD(myT.toLong()), false)
        } catch (e: Throwable) { Log.e("매크로 창 앞으로 실패: ${e.message}") }
    }
}

/** 오류 기록: %APPDATA%\FishMacro\log.txt */
object Log {
    @Volatile var has = false
    private val file = File(File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "FishMacro").apply { mkdirs() }, "log.txt")
    @Synchronized fun e(msg: String) {
        has = true
        try { if (file.length() > 512_000) file.delete(); file.appendText("${LocalDateTime.now()}  $msg\n") } catch (_: Exception) {}
    }
}

/**
 * 참고 프로그램 방식 인식 (1920×1080 기준):
 *  - 작은 칸: 노랑·주황·초록(HSV H 0~60, S·V 70 이상) 또는 아주 밝은 흰색 픽셀 → 가로 위치 평균
 *  - 물고기: 물고기 선 그림(10×26)과 맞추기 (일치도 0.7 이상)
 * 못 찾으면 모바일과 같은 인식(Detector)으로
 */
object RefDetect {
    private const val TW = 10; private const val TH = 26
    /** 참고 프로그램의 Fish1.png (밝기 평활화 후): 양옆 2칸 검정, 가운데 6칸 흰색 */
    private val tpl = DoubleArray(TW * TH) { if (it % TW in 2..7) 255.0 else 0.0 }
    private val tplZ: DoubleArray; private val tplNorm: Double
    init {
        val m = tpl.average()
        tplZ = DoubleArray(tpl.size) { tpl[it] - m }
        tplNorm = sqrt(tplZ.sumOf { it * it })
    }

    private fun isCursor(p: Int): Boolean {
        val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
        if (mx >= 254) return true                      // 흰색 (V >= 254)
        if (mx < 70) return false                       // V >= 70
        val s = if (mx == 0) 0 else (mx - mn) * 255 / mx
        if (s < 70) return false                        // S >= 70
        if (mx == mn) return false
        // OpenCV H (0~180): 0~60 = 빨강~초록 (0~120도), 파랑 쪽(B가 최대)은 아님
        val hDeg = when (mx) {
            r -> 60.0 * (g - b) / (mx - mn)
            g -> 120.0 + 60.0 * (b - r) / (mx - mn)
            else -> 240.0 + 60.0 * (r - g) / (mx - mn)
        }.let { if (it < 0) it + 360 else it }
        return hDeg <= 120.0
    }

    fun fishX(px: IntArray, w: Int, h: Int): Int? {
        if (h < TH || w < TW) return null
        val gray = DoubleArray(w * h) { val p = px[it]; (((p shr 16) and 255) * 0.299 + ((p shr 8) and 255) * 0.587 + (p and 255) * 0.114) }
        var best = 0.7; var bx: Int? = null
        for (y in 0..h - TH) for (x in 0..w - TW) {
            var sum = 0.0; var sq = 0.0
            for (ty in 0 until TH) { val o = (y + ty) * w + x; for (tx in 0 until TW) { val v = gray[o + tx]; sum += v; sq += v * v } }
            val n = (TW * TH).toDouble(); val mean = sum / n
            val iNorm = sqrt(maxOf(sq - n * mean * mean, 1e-9))
            var dot = 0.0
            for (ty in 0 until TH) { val o = (y + ty) * w + x; for (tx in 0 until TW) dot += tplZ[ty * TW + tx] * (gray[o + tx] - mean) }
            val score = dot / (tplNorm * iNorm)
            if (score > best) { best = score; bx = x + TW / 2 }
        }
        return bx
    }

    fun detect(px: IntArray, w: Int, h: Int): BarState? {
        val col = IntArray(w); var sumX = 0L; var n = 0
        for (y in 0 until h) for (x in 0 until w) if (isCursor(px[y * w + x])) { col[x]++; sumX += x; n++ }
        if (n == 0) return null
        val cx = (sumX / n).toInt()
        // 작은 칸 양 끝: 평균 위치에서 양옆으로 색 있는 열이 이어지는 곳까지 (3칸까지 끊겨도 이어짐)
        val need = maxOf(2, h * 3 / 10)
        fun edge(dir: Int): Int { var x = cx; var last = cx; var gap = 0; while (x in 0 until w) { if (col[x] >= need) { last = x; gap = 0 } else if (++gap > 3) break; x += dir }; return last }
        val l = edge(-1); val r = edge(1)
        if (r - l < maxOf(8, w / 25)) return null
        val f = fishX(px, w, h) ?: return null
        return BarState(f, l, r, h / 2)
    }

    /** 참고 방식 먼저, 안 되면 모바일 방식 */
    // 크기 판단(작은 칸·큰 칸 폭)은 모바일 인식으로 잼 (색으로 재면 주변까지 잡혀 작은 칸이 크게 나옴)
    fun bar(px: IntArray, w: Int, h: Int): BarState? {
        // U버전: 새 화면 인식만 (절반 크기로 보고 좌표는 2배)
        if (Detector.uMode) return half(px, w, h).let { (b, w2, h2) -> UDetector.detect(b, w2, h2) }
            ?.let { it.copy(fishX = it.fishX * 2, pillL = it.pillL * 2, pillR = it.pillR * 2, cy = it.cy * 2, trackW = it.trackW * 2) }
        val m = half(px, w, h).let { (b, w2, h2) -> Detector.detect(b, w2, h2) }?.let { it.copy(fishX = it.fishX * 2, pillL = it.pillL * 2, pillR = it.pillR * 2, cy = it.cy * 2, trackW = it.trackW * 2) }
        val ref = detect(px, w, h) ?: return m
        return if (m != null && m.trackW > 0) ref.copy(trackW = m.trackW, judgeW = m.pillW) else ref.copy(judgeW = -1)
    }
}
