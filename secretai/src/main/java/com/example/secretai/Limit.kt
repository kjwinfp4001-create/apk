package com.example.secretai

/** 최대 답변 시간. 넘었거나 넘을 게 뻔하면 계속할지 한 번 물어봄 (0 = 제한 없음) */
class Limit(val sec: Int) {
    private var asked = false
    /** wait = 읽기 시작 전에 기다린 초, now = 처음부터 지난 초. 읽는 중엔 남은 읽기 시간을 미리 어림함 */
    fun over(now: Double, wait: Double, read: Int, total: Int, writing: Boolean): Boolean {
        if (sec == 0 || asked) return false
        val guess = if (!writing && read > 0) wait + (now - wait) * total / read else now
        return (now >= sec || guess > sec).also { if (it) asked = true }
    }
    companion object {
        val CHOICES = listOf(10 to "10초", 20 to "20초", 30 to "30초", 60 to "1분", 0 to "제한 없음")
        fun name(s: Int) = CHOICES.firstOrNull { it.first == s }?.second ?: "${s}초"
    }
}
