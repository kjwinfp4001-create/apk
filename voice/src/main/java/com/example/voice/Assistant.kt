package com.example.voice

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import java.time.LocalDate
import java.time.LocalTime

/** 대답을 보여 주는 쪽 (화면 또는 백그라운드) */
interface Sink {
    fun reply(text: String, card: Card? = null)
    fun openCamera()
    fun claude(msg: String, newChat: Boolean)
}

sealed class Card {
    data class Timer(val endAt: Long, val total: Int, val inApp: Boolean) : Card()
    data class Alarm(val clock: String, val label: String) : Card()
    data class Torch(val on: Boolean) : Card()
    data class Lines(val lines: List<String>) : Card()
    data class Note(val text: String) : Card()
}

class Assistant(private val ctx: Context, private val sink: Sink) {
    private val prefs = Prefs(ctx)
    private enum class Pending { CLAUDE, MEMO }
    private var pending: Pending? = null

    fun handle(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val cmd = when (pending) {
            Pending.CLAUDE -> {
                pending = null
                val m = Parser.strip(t.replace(Regex("\\s*(이?라고)?\\s*(보내|보네|써)\\s*(줘)?[.!]?$"), "").trim())
                if (m.isBlank()) Cmd.ClaudeAsk else Cmd.Claude(m, true)
            }
            Pending.MEMO -> { pending = null; Cmd.MemoAdd(t) }
            null -> Parser.route(t)
        }
        exec(cmd)
    }

    private fun exec(cmd: Cmd) {
        when (cmd) {
            Cmd.Time -> {
                val n = LocalTime.now()
                sink.reply("지금 ${ampm(n.hour)} ${h12(n.hour)}시 ${n.minute}분이야.")
            }
            Cmd.Date -> {
                val d = LocalDate.now()
                val dow = listOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]
                sink.reply("오늘은 ${d.monthValue}월 ${d.dayOfMonth}일 ${dow}요일이야.")
            }
            is Cmd.Timer -> {
                val ok = start(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, cmd.seconds)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "비서 타이머")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                sink.reply("${Parser.durText(cmd.seconds)} 타이머 시작!",
                    Card.Timer(System.currentTimeMillis() + cmd.seconds * 1000L, cmd.seconds, !ok))
            }
            Cmd.TimerAsk -> sink.reply("몇 분 맞출까? 예: \"3분 타이머\"")
            is Cmd.Alarm -> {
                val ok = start(Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, cmd.hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, cmd.minute)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "비서 알람")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                val day = if (cmd.tomorrow) "내일" else "오늘"
                val mm = if (cmd.minute > 0) " ${cmd.minute}분" else ""
                if (ok) sink.reply("$day ${ampm(cmd.hour)} ${h12(cmd.hour)}시${mm}에 알람 맞췄어.",
                    Card.Alarm("%d:%02d".format(h12(cmd.hour), cmd.minute), "$day ${ampm(cmd.hour)} · 시계 앱에 등록됨"))
                else sink.reply("시계 앱을 못 찾아서 알람을 못 맞췄어.")
            }
            Cmd.AlarmAsk -> sink.reply("몇 시에 맞출까? 예: \"아침 7시 반에 깨워 줘\"")
            is Cmd.Torch -> {
                if (torch(cmd.on)) sink.reply(if (cmd.on) "손전등 켰어." else "손전등 껐어.", Card.Torch(cmd.on))
                else sink.reply("손전등을 못 켰어. 다른 앱이 카메라를 쓰고 있을 수 있어.")
            }
            is Cmd.MemoAdd -> {
                val l = prefs.memos(); l.add(cmd.text); prefs.setMemos(l)
                sink.reply("\"${cmd.text}\" 메모했어.")
            }
            Cmd.MemoAsk -> { pending = Pending.MEMO; sink.reply("뭐라고 메모할까?") }
            Cmd.MemoList -> {
                val l = prefs.memos()
                if (l.isEmpty()) sink.reply("메모가 없어.")
                else sink.reply("메모 ${l.size}개 있어. " + l.joinToString(", "), Card.Lines(l.mapIndexed { i, s -> "${i + 1}. $s" }))
            }
            Cmd.MemoClear -> { prefs.setMemos(emptyList()); sink.reply("메모 다 지웠어.") }
            is Cmd.Call -> {
                val num = phone(cmd.who)
                if (num != null) {
                    start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(num))))
                    sink.reply("${cmd.who}한테 전화 걸게. 통화 버튼은 직접 눌러 줘.")
                } else {
                    start(Intent(Intent.ACTION_DIAL))
                    sink.reply(if (contactsAllowed()) "연락처에서 \"${cmd.who}\"${josa(cmd.who, "을", "를")} 못 찾았어. 전화 화면 열게."
                    else "연락처 권한이 없어서 전화 화면만 열게. 설정에서 연락처 권한을 켜 줘.")
                }
            }
            is Cmd.Sms -> {
                val num = phone(cmd.who)
                val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num ?: "")))
                if (cmd.body.isNotBlank()) i.putExtra("sms_body", cmd.body)
                start(i)
                sink.reply(if (num != null) "${cmd.who}한테 문자 쓸게. 보내기는 직접 눌러 줘."
                else "\"${cmd.who}\" 번호를 못 찾아서 문자 화면만 열게.")
            }
            is Cmd.Search -> {
                sink.reply("\"${cmd.q}\" 검색할게.")
                val ok = start(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, cmd.q))
                if (!ok) start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(cmd.q))))
            }
            is Cmd.OpenApp -> openApp(cmd.name)
            is Cmd.Claude -> sink.claude(cmd.msg, cmd.newChat)
            Cmd.ClaudeAsk -> { pending = Pending.CLAUDE; sink.reply("클로드에 뭐라고 보낼까?") }
            Cmd.ClaudeOpen -> openApp("클로드")
            Cmd.Camera -> { sink.reply("카메라 켤게. 보여 주고 싶은 걸 비춰 줘."); sink.openCamera() }
            Cmd.Help -> sink.reply("이런 거 할 수 있어.", Card.Lines(listOf(
                "시간·날짜: \"지금 몇 시야?\"", "타이머: \"3분 타이머\"", "알람: \"아침 7시에 깨워 줘\"",
                "앱 켜기: \"유튜브 켜 줘\"", "손전등: \"손전등 켜\"", "검색: \"고양이 사료 검색해 줘\"",
                "메모: \"우유 사기 메모해 줘\"", "전화·문자: \"엄마한테 전화해 줘\"", "카메라: \"카메라 켜 줘\"",
                "클로드: \"클로드 켜서 새 창에 안녕이라고 보내\"")))
            Cmd.Name -> sink.reply("나는 ${prefs.name}${josa(prefs.name, "이야", "야")}.")
            Cmd.Thanks -> sink.reply("천만에!")
            Cmd.Hello -> sink.reply("안녕! 뭐 도와줄까?")
            Cmd.Unknown -> sink.reply("잘 모르겠어. \"뭐 할 수 있어?\"라고 물어봐.")
        }
    }

    private fun ampm(h: Int) = if (h < 12) "오전" else "오후"
    private fun h12(h: Int) = if (h % 12 == 0) 12 else h % 12
    private fun josa(w: String, withB: String, noB: String) = if (Parser.hasBatchim(w)) withB else noB

    private fun start(i: Intent): Boolean = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: Exception) { false }

    private fun torch(on: Boolean): Boolean = try {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (id == null) false else { cm.setTorchMode(id, on); true }
    } catch (e: Exception) { false }

    private fun contactsAllowed() =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun phone(who: String): String? {
        if (!contactsAllowed() || who.isBlank()) return null
        return try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$who%"), null
            )?.use { c -> if (c.moveToFirst()) c.getString(1) else null }
        } catch (e: Exception) { null }
    }

    private val ALIAS = mapOf(
        "유튜브" to listOf("YouTube", "유튜브"), "유투브" to listOf("YouTube", "유튜브"),
        "유튜브뮤직" to listOf("YouTube Music", "유튜브 뮤직"),
        "카톡" to listOf("카카오톡", "KakaoTalk"), "카카오톡" to listOf("카카오톡", "KakaoTalk"),
        "인스타" to listOf("Instagram", "인스타그램"), "인스타그램" to listOf("Instagram", "인스타그램"),
        "크롬" to listOf("Chrome", "크롬"), "인터넷" to listOf("Chrome", "인터넷", "삼성 인터넷", "Samsung Internet"),
        "네이버" to listOf("NAVER", "네이버"), "설정" to listOf("설정", "Settings"),
        "계산기" to listOf("계산기", "Calculator"), "갤러리" to listOf("갤러리", "Gallery", "사진", "Photos"),
        "사진첩" to listOf("갤러리", "Gallery", "사진", "Photos"), "시계" to listOf("시계", "Clock"),
        "지도" to listOf("지도", "Maps", "네이버 지도", "카카오맵"), "플레이스토어" to listOf("Play 스토어", "Play Store"),
        "로블록스" to listOf("Roblox", "로블록스"), "로블" to listOf("Roblox", "로블록스"),
        "디스코드" to listOf("Discord", "디스코드"), "넷플릭스" to listOf("Netflix", "넷플릭스"),
        "틱톡" to listOf("TikTok", "틱톡"), "멜론" to listOf("Melon", "멜론"),
        "클로드" to listOf("Claude", "클로드"), "메시지" to listOf("메시지", "Messages"),
        "전화" to listOf("전화", "Phone"), "캘린더" to listOf("캘린더", "Calendar"), "달력" to listOf("캘린더", "Calendar")
    )

    private fun norm(s: String) = s.lowercase().replace(" ", "")

    private fun openApp(name: String) {
        val key = norm(name)
        val wants = (ALIAS[key] ?: emptyList()) + name
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it to it.loadLabel(pm).toString() }
        val hit = wants.firstNotNullOfOrNull { w -> apps.firstOrNull { norm(it.second) == norm(w) } }
            ?: wants.firstNotNullOfOrNull { w -> apps.firstOrNull { norm(it.second).contains(norm(w)) } }
        if (hit == null) { sink.reply("\"$name\" 앱을 못 찾았어."); return }
        val ai = hit.first.activityInfo
        sink.reply("${hit.second} 켤게.")
        start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(ai.packageName, ai.name))
    }
}
