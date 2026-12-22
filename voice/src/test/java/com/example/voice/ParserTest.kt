package com.example.voice

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class ParserTest {
    private val now = LocalDateTime.of(2026, 12, 22, 15, 30)
    private fun r(s: String) = Parser.route(s, now)

    @Test fun numbers() {
        assertEquals(5, Parser.num("5"))
        assertEquals(5, Parser.num("다섯"))
        assertEquals(11, Parser.num("열한"))
        assertEquals(25, Parser.num("이십오"))
        assertEquals(15, Parser.num("십오"))
    }

    @Test fun durations() {
        assertEquals(180, Parser.dur("3분 타이머 맞춰 줘"))
        assertEquals(5400, Parser.dur("1시간 반 타이머"))
        assertEquals(900, Parser.dur("십오분 타이머"))
    }

    @Test fun claude() {
        assertEquals(Cmd.Claude("안녕", true), r("클로드 켜서 새창에 들어가서 거기에 안녕이라고 보네"))
        assertEquals(Cmd.Claude("안녕", true), r("클로드 켜서 새 창에 안녕이라고 보내"))
        assertEquals(Cmd.Claude("오늘 날씨 어때", false), r("클로드한테 오늘 날씨 어때라고 물어봐"))
        assertEquals(Cmd.ClaudeOpen, r("클로드 켜 줘"))
        assertEquals(Cmd.ClaudeAsk, r("클로드에 보내 줘"))
    }

    @Test fun others() {
        assertEquals(Cmd.Time, r("지금 몇 시야?"))
        assertEquals(Cmd.Timer(180), r("3분 타이머 맞춰 줘"))
        assertEquals(Cmd.Alarm(7, 30, true), r("내일 아침 7시 반에 깨워 줘"))
        assertEquals(Cmd.Alarm(15, 45, false), r("오후 세시 사십오분 알람"))
        assertEquals(Cmd.Alarm(23, 0, false), r("열한시 알람"))
        assertEquals(Cmd.Torch(true), r("손전등 켜"))
        assertEquals(Cmd.Torch(false), r("플래시 꺼 줘"))
        assertEquals(Cmd.MemoAdd("우유 사기"), r("우유 사기 메모해 줘"))
        assertEquals(Cmd.MemoList, r("메모 보여 줘"))
        assertEquals(Cmd.Camera, r("카메라 켜 줘"))
        assertEquals(Cmd.OpenApp("유튜브"), r("유튜브 켜 줘"))
        assertEquals(Cmd.OpenApp("카카오톡"), r("카카오톡 앱 열어 줘"))
        assertEquals(Cmd.Call("엄마"), r("엄마한테 전화해 줘"))
        assertEquals(Cmd.Search("고양이 사료"), r("고양이 사료 검색해 줘"))
        assertEquals(Cmd.Search("오늘 날씨"), r("날씨 알려 줘"))
        assertEquals(Cmd.Help, r("뭐 할 수 있어?"))
    }
}
