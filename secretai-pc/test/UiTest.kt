package com.example.secretai

import java.awt.*
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.system.exitProcess

/** 진짜 창을 켜서 사람이 누르듯 눌러 보는 시험. 앱에는 안 들어감. 인자: AI 파일, 사진 폴더, real(진짜 AI) */
object UiTest {
    private val bad = ArrayList<String>(); private lateinit var w: Window; private lateinit var shots: File; private var k = 0
    private fun ok(n: String, c: Boolean, more: Any? = "") { println((if (c) "통과 " else "실패 ") + n + " " + more.toString().take(160).replace('\n', ' ')); System.out.flush(); if (!c) bad.add(n) }
    private fun <T> ui(f: () -> T): T { var r: Result<T>? = null; SwingUtilities.invokeAndWait { r = runCatching(f) }; return r!!.getOrThrow() }
    private fun all(c: Component): List<Component> = listOf(c) + if (c is Container) c.components.flatMap { all(it) } else emptyList()
    private fun seen() = all(if (w.glassPane.isVisible) w.glassPane else w.rootPane).filter { it.isShowing }   // 위에 뜬 창이 있으면 그것만
    private fun words() = ui { seen().mapNotNull { when (it) { is JTextPane -> it.text; is JLabel -> it.text; is AbstractButton -> it.accessibleContext.accessibleName; else -> null } }.joinToString("\n") }
    private fun tap(n: String) { Thread.sleep(250); val b = ui { seen().filterIsInstance<AbstractButton>().lastOrNull { it.accessibleContext.accessibleName == n } }; if (b == null) { ok("단추 있음: $n", false); shot("없음") } else ui { b.doClick(0) }; Thread.sleep(250) }
    private fun shot(n: String) { Thread.sleep(300); ui { val r = w.rootPane; val i = BufferedImage(r.width, r.height, BufferedImage.TYPE_INT_RGB); val g = i.createGraphics(); r.paint(g); g.dispose(); ImageIO.write(i, "png", File(shots, "%02d-%s.png".format(++k, n))) } }
    private fun wait(sec: Int, f: () -> Boolean): Double? { val t = System.nanoTime(); while (System.nanoTime() - t < sec * 1e9) { if (ui(f)) return Math.round((System.nanoTime() - t) / 1e8) / 10.0; Thread.sleep(50) }; return null }
    private fun say(s: String) { ui { val a = seen().filterIsInstance<JTextArea>().first { it.name == "say" }; a.text = s; a.actionMap["send"].actionPerformed(null) }; Thread.sleep(300) }
    private fun last() = ui { Brain.store.chat.log.last { !it.me } }

    @JvmStatic fun main(a: Array<String>) {
        val model = File(a[0]); shots = File(a[1]).apply { mkdirs() }; val real = a.size > 2; val idle = { Brain.busy == null && Brain.state == Brain.State.READY }
        com.example.secretai.main(); Thread.sleep(2500); w = Frame.getFrames().filterIsInstance<Window>().first(); shot("첫화면"); ok("첫 화면", "AI 파일을 넣어 주세요" in words())
        val junk = File(shots, "memo.txt").apply { writeText("hello") }; ui { w.put(junk) }; ok("엉뚱한 파일 거절", "AI 파일이 아니에요" in words()); shot("거절"); junk.delete()
        ui { w.put(model) }; Thread.sleep(200); shot("깨우는중"); val s = wait(180) { Brain.state == Brain.State.READY }; ok("AI가 깨어남", s != null, "$s 초, 빠른 CPU 명령 ${Native.quick}"); if (s == null) { println(words()); exitProcess(1) }; shot("새대화")
        tap("물은 몇 도에 끓어?"); Thread.sleep(400); shot("쓰는중"); var t = wait(180, idle); ok("답함", t != null && last().t.isNotEmpty(), "$t 초: ${last().t}"); if (real) ok("맞는 답", "100" in last().t); shot("답")
        tap("더하기"); ok("바로 배움", ui { Brain.store.scorer.plus } == 1 && "쪽으로" in words()); shot("배움"); val x = last().t
        tap("다른 답 쓰기"); Thread.sleep(300); t = wait(120, idle); if (real) ok("다른 답을 씀", last().t != x && last().o == x, last().t); if (last().o != null) { tap("다른 답 보기"); ok("답 바꿔 보기", last().t == x) }
        if (real) { say("안녕! 내 이름은 민수야."); wait(120, idle); say("내 이름이 뭐라고 했지?"); t = wait(120, idle); ok("앞말 기억", "민수" in last().t, "$t 초: ${last().t}") }
        say("오늘 날씨 어때?"); ok("모르는 건 모른다고", "몰라" in last().t); tap("최대 답변 시간"); shot("시간"); tap("10초"); ok("시간 바뀜", ui { Brain.limit } == 10)
        if (real) { tap("새 대화"); say("파이썬 코드로 구구단, 계산기, 숫자 맞히기 게임, 할 일 목록 프로그램을 차례로 자세히 짜 줘"); val q = wait(60) { Brain.asking }; ok("10초 넘으면 물어봄", q != null && "그래도 계속?" in words(), q); shot("물어봄"); tap("계속"); ok("계속하면 사라짐", "그래도 계속?" !in words() && Brain.busy != null); Thread.sleep(3000); shot("코드쓰는중"); if (Brain.busy != null) tap("멈추기"); val h = wait(30, idle); ok("멈추면 쓴 데까지", h != null && last().t.length > 30, "$h 초"); shot("코드"); ok("코드로 답함", "```" in last().t || "print" in last().t) }
        ui { Brain.store.chat.log.add(Line(true, "이모지 잘 보여? 😊")); Brain.store.chat.log.add(Line(false, "잘 보여! 😊 🔥 ☀️ 👍 −5도 • ① ♥")); w.repaint() }; tap("최대 답변 시간"); tap("10초"); shot("이모지")
        tap("배운 것"); shot("배운것"); tap("뒤로"); tap("AI 모델"); shot("모델"); tap("새 AI 파일 넣기"); ok("새 파일 넣기 화면", "새 AI 파일 넣기" in words()); shot("새파일")
        val two = File(shots, "second.gguf"); model.copyTo(two, true); ui { w.put(two) }; ok("둘째 모델", wait(120) { idle() && Brain.active.endsWith("second.gguf") } != null); tap("AI 모델"); shot("모델둘"); tap("모델 " + Brain.label(model.path)); ok("바꿔 쓰기", wait(120) { idle() && Brain.active == model.absolutePath } != null)
        File(shots, "broken.gguf").let { b -> b.writeBytes("GGUF".toByteArray() + ByteArray(5000)); ui { w.put(b) }; ok("못 읽는 파일이면 되돌림", wait(60) { Brain.state == Brain.State.BAD } != null && "되돌렸어요" in words() && Brain.active == model.absolutePath); shot("되돌림"); tap("다시 깨우기"); ok("다시 깨어남", wait(120, idle) != null) }
        Thread.sleep(500); val saved = Store.of(File(Brain.dir, "talk.json").readText()); ok("저장됨", saved.chats.size == ui { Brain.store.chats.size } && saved.scorer.plus == 1, saved.chats.size)
        ui { w.size = Dimension(780, 580) }; Thread.sleep(300); shot("작은창"); tap("전부 지우기"); shot("지우기"); tap("전부 지우기"); Thread.sleep(600); ok("전부 지우면 글이 안 남음", "끓" !in File(Brain.dir, "talk.json").readText()); shot("지운뒤")
        two.delete(); println("실패: $bad"); Runtime.getRuntime().halt(bad.size)
    }
}
