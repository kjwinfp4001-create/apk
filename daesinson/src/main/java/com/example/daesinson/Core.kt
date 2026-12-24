package com.example.daesinson

import android.content.Context
import android.os.Handler
import android.os.Looper

/** 상태 하나로 모든 흐름을 관리 (메인 스레드) */
object Core {
    private const val IDLE_MS = 180_000L // 3분
    private class Cancel : Exception()

    @Volatile var state = S.OFF; private set
    @Volatile private var gen = 0
    @Volatile private var paused = false   // 더 월드 중
    @Volatile private var answer: Boolean? = null
    private val h = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    var note: (String) -> Unit = {}
    var speak: (String) -> Unit = {}
    @Volatile var status = ""; private set

    private fun onStatus(s: String) { status = s; note(s) }
    fun start(c: Context) { prefs = Prefs(c); if (state == S.OFF) state = S.WAIT; onStatus("“스타플레티나”라고 부르면 나와요") }
    fun off() { cancel(); state = S.OFF; HandService.inst?.hide() }
    fun lost() { if (state != S.OFF) { cancel(); state = S.WAIT; onStatus("접근성이 꺼졌어요") } }
    fun busy() = state == S.RUN || state == S.ASK

    /** 처리했으면 true (이번에 들은 말은 버리고 새로 듣기) */
    fun heard(all: List<String>, final: Boolean): Boolean {
        if (paused) return false
        when (val c = Words.pick(all, state, final)) {
            Cmd.None -> return false
            Cmd.World -> world()
            Cmd.Stop -> stop()
            Cmd.Yes -> { answer = true }
            Cmd.No -> { answer = false }
            is Cmd.Wake -> {
                wake()
                if (!final) return false // 이어지는 말까지 듣기
                if (c.tail.length >= 2) run(c.tail)
            }
            is Cmd.Do -> run(c.text)
        }
        return true
    }

    private val sleep = Runnable { if (state == S.READY) { state = S.WAIT; HandService.inst?.hide(); onStatus("“스타플레티나”라고 부르면 나와요") } }
    private fun ready(msg: String) {
        state = S.READY; HandService.inst?.ask(false); onStatus(msg)
        h.removeCallbacks(sleep); h.postDelayed(sleep, IDLE_MS)
    }
    private fun wake() {
        val s = HandService.inst ?: return onStatus("접근성을 껐다가 다시 켜 주세요")
        s.show(); if (!busy()) ready("할 일을 말해 주세요")
    }
    private fun cancel() { gen++; Gemini.abort(); h.removeCallbacks(sleep) }

    fun stop() { if (state == S.OFF || state == S.WAIT) return; cancel(); ready("멈췄어요. 다음 할 일을 말해 주세요") }

    private fun world() {
        if (paused) return
        val s = HandService.inst ?: return
        val wait = if (state == S.WAIT) { wake(); 600L } else 0L
        paused = true
        h.postDelayed({ s.world { paused = false } }, wait)
        h.postDelayed({ paused = false }, 12_000) // 혹시 끝나는 신호가 안 와도 풀림
    }

    private fun run(goal: String) {
        val s = HandService.inst ?: return onStatus("접근성을 켜 주세요")
        cancel(); val g = gen
        state = S.RUN; s.show(); onStatus(goal)
        Thread {
            val end: Pair<String, Boolean>? = try { loop(goal, g) to false } catch (e: Cancel) { null }
                catch (e: Fail) { (e.message ?: "오류") to true } catch (e: Exception) { "오류: ${e.javaClass.simpleName}" to true }
            if (end != null) h.post { if (g == gen) { prefs.last = end.first; ready(end.first); if (end.second || prefs.talk) speak(end.first) } }
        }.start()
    }

    private fun gate(g: Int, ms: Long = 0) {
        val until = System.currentTimeMillis() + ms
        while (true) {
            if (g != gen) throw Cancel()
            if (!paused && System.currentTimeMillis() >= until) return
            Thread.sleep(40)
        }
    }

    private fun loop(goal: String, g: Int): String {
        val key = prefs.key; if (key.isEmpty()) throw Fail("설정에서 제미나이 키를 넣어 주세요")
        val hist = ArrayList<String>()
        for (n in 1..prefs.max) {
            gate(g)
            val s = HandService.inst ?: throw Fail("접근성이 꺼졌어요")
            if (prefs.guard && s.secret()) throw Fail("비밀번호나 카드 입력 화면이라 멈췄어요")
            val shot = s.capture() ?: throw Fail("이 화면은 찍을 수 없게 막혀 있어요")
            gate(g)
            val a = try { Gemini.next(key, goal, hist, shot) } catch (e: Fail) { gate(g); throw e }
            gate(g)
            h.post { if (g == gen) onStatus(a.say) }
            if (a.action == "done") return a.say.ifBlank { "끝났어요" }
            if (a.action == "fail") throw Fail(a.say.ifBlank { "할 수 없는 일이에요" })
            var risky = a.risky && a.action !in listOf("open", "back", "home", "wait")
            var label = ""
            if (a.points) {
                val (x, y) = s.px(a.x, a.y)
                label = if (a.action == "swipe") "" else s.labelAt(x, y)
                if (prefs.guard && Risk.pay(label)) throw Fail("결제나 송금 버튼이라 멈췄어요. 직접 눌러 주세요")
                risky = risky || Risk.ask(label)
                s.point(x, y); gate(g)
            } else if (a.action == "type" && a.enter && s.hasSend()) risky = true
            if (risky && prefs.confirm) {
                if (!ask(g, a.say)) return "안 했어요"
                gate(g)
                if (a.points) { val (x, y) = s.px(a.x, a.y); if (s.labelAt(x, y) != label) { hist.add("$n. ${a.desc()} → 화면이 바뀌어서 안 누름"); continue } }
            }
            gate(g)
            hist.add("$n. ${a.desc()} → ${s.act(a)}")
            gate(g, 1000)
        }
        throw Fail("${prefs.max}번 안에 못 끝냈어요")
    }

    /** 물음표를 띄우고 "응"/"아니"를 기다림 */
    private fun ask(g: Int, say: String): Boolean {
        answer = null
        h.post { if (g == gen) { state = S.ASK; HandService.inst?.ask(true); onStatus("해도 돼요? $say") } }
        val until = System.currentTimeMillis() + IDLE_MS
        while (answer == null) { if (System.currentTimeMillis() > until) answer = false; gate(g, 50) }
        val r = answer == true
        h.post { if (g == gen) { state = S.RUN; HandService.inst?.ask(false) } }
        return r
    }
}
