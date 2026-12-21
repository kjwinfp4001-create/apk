package com.example.applock

/** 빈 곳을 [windowMs] 안에 [need]번 누르면 true */
class TapCounter(private val need: Int = 5, private val windowMs: Long = 2000) {
    private var first = 0L
    private var count = 0

    fun tap(now: Long): Boolean {
        if (count == 0 || now - first > windowMs) {
            first = now
            count = 1
        } else {
            count++
        }
        if (count >= need) {
            count = 0
            return true
        }
        return false
    }

    fun reset() { count = 0 }
}
