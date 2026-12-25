package com.example.mockloc

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var root: FrameLayout; private lateinit var map: TileMap
    private lateinit var top: LinearLayout; private lateinit var side: LinearLayout; private lateinit var sheet: LinearLayout
    private lateinit var pinBox: LinearLayout; private lateinit var pin: ImageView; private lateinit var tag: TextView
    private lateinit var title: TextView; private lateinit var coord: TextView; private lateinit var realT: TextView; private lateinit var farT: TextView
    private lateinit var goB: TextView; private lateinit var backB: TextView
    private lateinit var joyTop: LinearLayout; private lateinit var joy: LinearLayout; private lateinit var joyDist: TextView; private lateinit var joyCoord: TextView; private lateinit var pad: PadView; private lateinit var joyOnB: TextView
    private val speedB = ArrayList<TextView>(); private val stepB = ArrayList<TextView>()
    private var page: View? = null; private var pageName = ""
    private var insT = 0; private var insB = 0
    private var real: Location? = null; private var realName = ""
    private val bg = Executors.newSingleThreadExecutor(); private val ui = Handler(Looper.getMainLooper())
    private var wasOn = false; private var home = false; private var spotName = "" // home = 원래 위치로 돌아온 상태
    private val lm by lazy { getSystemService(LOCATION_SERVICE) as LocationManager }
    private val watch = { refresh() }
    private val joyOn get() = map.follow

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Spot.init(this)
        if (!Spot.on && MockService.allowed(this)) MockService.clean(this) // 지난번에 강제로 꺼졌어도 원래 위치로
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        root = FrameLayout(this); setContentView(root)
        map = TileMap(this).apply { onPick = { home = false; refresh(); nameSoon() } }; root.addView(map, MATCH, MATCH)
        buildPin(); buildMain(); buildJoy()
        root.setOnApplyWindowInsetsListener { _, i -> @Suppress("DEPRECATION") run { insT = i.systemWindowInsetTop; insB = i.stableInsetBottom }; pads(); i }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> root.post { place() } }
        map.go(Spot.lat, Spot.lng); refresh(); nameSoon()
        val need = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        if (!located()) requestPermissions(need.toTypedArray(), 1)
    }
    private fun located() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { findReal() }
    override fun onStart() { super.onStart(); MockService.appVisible = true; Spot.watchers += watch; refresh() }
    override fun onResume() {
        super.onResume(); if (pageName == "set") settings(); findReal()
        if (Spot.awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refresh()
    }
    override fun onStop() { super.onStop(); Spot.release(); Spot.save(); Spot.watchers -= watch; MockService.appVisible = false; try { lm.removeUpdates(hear) } catch (_: Exception) {} }

    // ── 화면 만들기 ──
    private fun buildPin() {
        pinBox = col().apply { gravity = Gravity.CENTER_HORIZONTAL }
        tag = text("", 15, WHITE, true).apply { background = box(INK, 12); setPadding(dp(14), dp(8), dp(14), dp(8)); maxLines = 1; visibility = View.INVISIBLE }
        pin = ImageView(this).apply { setImageResource(R.drawable.ic_pin_ink) }
        pinBox.put(tag, WRAP, WRAP, b = 8); pinBox.put(pin, dp(52), dp(64))
        root.addView(pinBox, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }
    private fun sheetBg() = GradientDrawable().apply { setColor(WHITE); val r = dp(28).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
    private fun buildMain() {
        val search = row().apply { background = box(WHITE, 16); elevation = dp(3).toFloat(); setPadding(dp(14), 0, dp(10), 0) }
        search.put(ImageView(this).apply { setImageResource(R.drawable.ic_search) }, dp(24), dp(24), r = 8)
        val q = EditText(this).apply {
            hint = "장소 또는 좌표"; textSize = 16f; background = null; setSingleLine(); setTextColor(INK); setHintTextColor(SUB); imeOptions = EditorInfo.IME_ACTION_SEARCH; setPadding(0, 0, 0, 0)
            setOnEditorActionListener { v, _, _ -> find(v.text.toString()); (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0); clearFocus(); true }
        }
        search.put(q, 0, MATCH, 1f)
        top = row().apply { clipChildren = false; put(search, 0, dp(52), 1f, r = 8); put(icon(R.drawable.ic_tune, "설정", WHITE, 16) { settings() }.apply { elevation = dp(3).toFloat() }, dp(52), dp(52)) }
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
        side = col().apply { clipChildren = false }
        listOf(Triple(R.drawable.ic_target, "내 위치 보기") { recenter() }, Triple(R.drawable.ic_save, "저장한 위치") { saved() }, Triple(R.drawable.ic_stick, "조이스틱") { joystick(true) })
            .forEach { (r, n, f) -> side.put(icon(r, n, WHITE, 16, f).apply { elevation = dp(3).toFloat() }, dp(52), dp(52), t = 10) }
        root.addView(side, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END))

        sheet = col().apply { background = sheetBg(); isClickable = true }
        title = text("", 25, INK, true); coord = text("", 16, SUB); coord.setTextIsSelectable(true)
        sheet.put(title, MATCH, WRAP); sheet.put(coord, MATCH, WRAP, t = 6)
        fun info(name: String, c: Int, fg: Int): Pair<LinearLayout, TextView> {
            val v = text("-", 17, INK, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            return col().apply { background = box(c, 14); setPadding(dp(14), dp(12), dp(14), dp(12)); put(text(name, 13, fg), MATCH, WRAP); put(v, MATCH, WRAP, t = 5) } to v
        }
        val (a, at) = info("실제 위치", SKY, 0xFF38566E.toInt()); val (d, dt) = info("떨어진 거리", PEACH, 0xFF7A3517.toInt()); realT = at; farT = dt
        a.setOnClickListener { real?.let { if (!Spot.on) { map.go(it.latitude, it.longitude); refresh(); nameSoon() } } ?: startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        sheet.addView(row().apply { put(a, 0, WRAP, 1f, r = 10); put(d, 0, WRAP, 1f) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(18) })
        goB = button("이 위치로 바꾸기", HOT, WHITE, 18, 18) { if (home) { home = false; map.go(Spot.lat, Spot.lng); refresh(); nameSoon() } else apply() }
        backB = button("원래 위치로 이동", INK, WHITE, 18, 18) { MockService.stop(this) } // 앱은 켜 둔 채 꺼짐 → refresh()가 지도를 옮김
        sheet.put(goB, MATCH, dp(58), t = 18); sheet.put(backB, MATCH, dp(58), t = 18)
        root.addView(sheet, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
    }
    private fun buildJoy() {
        joyTop = row().apply { background = box(INK, 18); setPadding(dp(18), dp(10), dp(10), dp(10)); visibility = View.GONE }
        joyDist = text("", 13, 0xFFC9D8E5.toInt()); joyCoord = text("", 17, WHITE, true).apply { maxLines = 1 }
        joyTop.put(col().apply { put(joyDist, MATCH, WRAP); put(joyCoord, MATCH, WRAP, t = 4) }, 0, WRAP, 1f)
        joyOnB = button("켜기", HOT, WHITE, 12, 15) { apply() }; joyTop.put(joyOnB, dp(60), dp(44), r = 6)
        joyTop.put(button("지도", WHITE, INK, 12, 15) { joystick(false) }, dp(60), dp(44))
        root.addView(joyTop, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        joy = col().apply { background = sheetBg(); isClickable = true; visibility = View.GONE }
        val sp = row()
        Spot.SPEEDS.forEachIndexed { i, s -> val b = button("${s.first}\n${s.second}", GREY, INK, 14, 14) { Spot.speed = i; map.zoom = Spot.zoom }.apply { setLineSpacing(0f, 1.15f) }; speedB += b; sp.put(b, 0, dp(56), 1f, l = if (i > 0) 6 else 0) }
        joy.put(sp, MATCH, WRAP)
        // 가운데 정렬
        val mid = row().apply { gravity = Gravity.CENTER }; pad = PadView(this, 46)
        mid.put(StickView(this), dp(168), dp(168), r = 24); mid.put(pad, dp(146), dp(146))
        joy.put(mid, MATCH, WRAP, t = 18, b = 18)
        val st = row().apply { background = box(GREY, 14); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        Spot.STEPS.forEachIndexed { i, s -> val b = button(s.first, GREY, INK, 11, 15) { Spot.step = i; Spot.speed = 0; map.zoom = Spot.zoom }; stepB += b; st.put(b, 0, dp(44), 1f) }
        joy.put(row().apply { put(text("한 칸 거리", 15, INK, true), WRAP, WRAP, r = 12); put(st, 0, WRAP, 1f) }, MATCH, WRAP)
        root.addView(joy, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
    }
    private fun pads() {
        for (v in listOf(top, joyTop)) (v.layoutParams as FrameLayout.LayoutParams).setMargins(dp(16), insT + dp(12), dp(16), 0)
        sheet.setPadding(dp(20), dp(24), dp(20), dp(20) + insB); joy.setPadding(dp(20), dp(20), dp(20), dp(20) + insB)
        map.topPad = insT + dp(84); page?.setPadding(dp(20), insT + dp(12), dp(20), dp(20) + insB); root.requestLayout()
    }
    /** 핀·옆 버튼을 보이는 지도 부분에 맞춤 */
    private fun place() {
        val s = if (joyOn) joy else sheet; if (root.height == 0 || s.height == 0) return
        val y1 = insT + dp(70); val y2 = root.height - s.height; val y = (y1 + y2) / 2 + if (joyOn) 0 else dp(40)
        val f = y.toFloat() / root.height; if (map.focusY != f) { map.focusY = f; map.invalidate() }
        pinBox.translationY = (y - pinBox.height).toFloat()
        val lp = side.layoutParams as FrameLayout.LayoutParams; val m = s.height + dp(16)
        if (lp.bottomMargin != m) { lp.bottomMargin = m; lp.rightMargin = dp(16); side.layoutParams = lp }
    }
    /** 모의 위치가 꺼지면 앱은 그대로 두고 지도를 실제 위치로 */
    private fun goHome() {
        if (joyOn) joystick(false)
        home = true; ui.postDelayed({ findReal() }, 300)
        real?.let { map.go(it.latitude, it.longitude); map.zoom = 16.0; nameSoon() }
    }
    private fun refresh() {
        if (Spot.on) { wasOn = true; home = false } else if (wasOn) { wasOn = false; goHome() }
        if (joyOn) map.go(Spot.lat, Spot.lng)
        val here = Spot.on && Geo.distance(map.lat, map.lng, Spot.lat, Spot.lng) < 0.005
        title.text = if (here) "지금 여기로 표시 중" else if (home) (if (real == null) "원래 위치 찾는 중" else "원래 위치로 돌아왔어요") else "여기로 이동할까요?"
        goB.text = if (home) spotName.ifEmpty { "아까 위치" } + " 다시 고르기" else "이 위치로 바꾸기"
        coord.text = Geo.coord(map.lat, map.lng)
        realT.text = if (real == null) (if (located()) "찾는 중" else "권한 필요") else realName.ifEmpty { Geo.coord(real!!.latitude, real!!.longitude, 3) }
        farT.text = real?.let { "약 " + Geo.meters(Geo.distance(it.latitude, it.longitude, map.lat, map.lng)) } ?: "-"
        goB.visibility = if (here) View.GONE else View.VISIBLE; backB.visibility = if (Spot.on) View.VISIBLE else View.GONE
        val pr = if (here) R.drawable.ic_pin_hot else if (home) R.drawable.ic_pin_sky else R.drawable.ic_pin_ink; if (pin.tag != pr) { pin.tag = pr; pin.setImageResource(pr) }; map.here = here
        joyDist.text = (if (Spot.on) "" else "꺼짐 · ") + "움직인 거리 " + Geo.meters(Spot.dist); joyCoord.text = Geo.coord(Spot.lat, Spot.lng, if (Spot.on) 7 else 5); joyOnB.visibility = if (Spot.on) View.GONE else View.VISIBLE
        "한 칸\n${Spot.STEPS[Spot.step].first}씩".let { if (speedB[0].text.toString() != it) speedB[0].text = it }
        speedB.forEachIndexed { i, b -> look(b, i == Spot.speed, INK, WHITE) }; stepB.forEachIndexed { i, b -> look(b, i == Spot.step, WHITE, INK) }
        pad.refresh(); map.invalidate()
    }
    private fun look(b: TextView, on: Boolean, c: Int, fg: Int) { if (b.tag == on) return; b.tag = on; b.isSelected = on; b.background = press(if (on) c else GREY, 13); b.setTextColor(if (on) fg else INK) }

    // ── 동작 ──
    private fun apply() {
        if (!MockService.allowed(this)) { toast("먼저 이 앱을 모의 위치 앱으로 골라 주세요"); settings(); return }
        if (Build.VERSION.SDK_INT >= 28 && !lm.isLocationEnabled) { toast("폰의 위치(GPS)를 켜 주세요"); startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); return }
        Spot.set(map.lat, map.lng); buzz(); if (!Spot.on) MockService.start(this)
    }
    private fun recenter() {
        val r = real; if (Spot.on) map.go(Spot.lat, Spot.lng) else if (r != null) map.go(r.latitude, r.longitude) else { toast("실제 위치를 찾는 중이에요"); findReal(); return }
        refresh(); nameSoon()
    }
    private fun joystick(on: Boolean) {
        Spot.release()
        if (on) { if (!Spot.on) Spot.set(map.lat, map.lng); Spot.dist = 0.0; map.zoom = Spot.zoom } else map.zoom = 16.0
        map.follow = on; val a = if (on) View.GONE else View.VISIBLE; val b = if (on) View.VISIBLE else View.GONE
        for (v in listOf(top, side, sheet, pinBox)) v.visibility = a; for (v in listOf(joyTop, joy)) v.visibility = b
        map.go(Spot.lat, Spot.lng); refresh(); if (!on) nameSoon(); root.post { place() }
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun open(name: String, t: String): LinearLayout {
        close(); pageName = name
        val c = col().apply { setBackgroundColor(WHITE); isClickable = true }
        c.put(row().apply { put(icon(R.drawable.ic_back, "뒤로", Color.TRANSPARENT, 22) { if (name == "look") settings() else close() }, dp(44), dp(44), l = -10, r = 6); put(text(t, 25, INK, true), 0, WRAP, 1f) }, MATCH, dp(52), b = 12)
        page = c; root.addView(c, MATCH, MATCH); pads(); return c
    }
    private fun close() { page?.let { root.removeView(it) }; page = null; pageName = "" }

    private var pick = 0
    private fun saved() {
        val c = open("saved", "저장한 위치"); val l = Spot.places(); pick = pick.coerceIn(0, maxOf(0, l.size - 1))
        val list = col()
        l.forEachIndexed { i, p ->
            val on = i == pick
            val r = row().apply { background = press(if (on) PEACH else WHITE, 18); setPadding(dp(14), 0, dp(4), 0); setOnClickListener { pick = i; saved() } }
            r.put(ImageView(this).apply { setImageResource(if (on) R.drawable.ic_pin_hot else R.drawable.ic_pin_ink) }, dp(32), dp(40), r = 14)
            r.put(col().apply { put(text(p.name, 18, INK, true), MATCH, WRAP); put(text(Geo.coord(p.lat, p.lng, 4), 14, SUB), MATCH, WRAP, t = 5) }, 0, WRAP, 1f)
            r.put(icon(R.drawable.ic_close, p.name + " 지우기", Color.TRANSPARENT, 22) {
                AlertDialog.Builder(this).setMessage("'${p.name}' 지울까요?").setPositiveButton("지우기") { _, _ -> l.removeAt(i); Spot.places(l); saved() }.setNegativeButton("취소", null).show()
            }, dp(48), dp(48))
            list.put(r, MATCH, dp(80))
        }
        val add = button("+ 지금 지도 위치 저장", WHITE, INK, 18, 16) {
            val e = EditText(this).apply { setText(this@MainActivity.tag.text); hint = "이름"; setSingleLine(); selectAll() }
            AlertDialog.Builder(this).setTitle("이름").setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) })
                .setPositiveButton("저장") { _, _ -> l += Place(e.text.toString().trim().ifEmpty { "위치 ${l.size + 1}" }, map.lat, map.lng); Spot.places(l); pick = l.size - 1; saved() }.setNegativeButton("취소", null).show()
        }.apply { background = box(WHITE, 18).also { it.setStroke(dp(2), 0xFF7D93A6.toInt(), dp(6).toFloat(), dp(5).toFloat()) } }
        list.put(add, MATCH, dp(56), t = 14)
        c.put(ScrollView(this).apply { addView(list) }, MATCH, 0, 1f)
        l.getOrNull(pick)?.let { p -> c.put(button("${p.name} 지도에서 보기", HOT, WHITE, 18, 18) { close(); home = false; map.go(p.lat, p.lng); map.zoom = 16.0; refresh(); nameSoon() }, MATCH, dp(58), t = 12) }
    }
    private fun settings() {
        val c = open("set", "설정"); val list = col(); val ok = MockService.allowed(this)
        val dev = Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        list.put(col().apply {
            background = box(SKY, 22); setPadding(dp(20), dp(20), dp(20), dp(20))
            put(text(if (ok) "준비 끝났어요" else "처음 한 번만 하면 돼요", 19, INK, true), MATCH, WRAP)
            if (!ok) put(text((if (dev) "1. 아래 버튼 누르기" else "1. 소프트웨어 정보 → 빌드번호 7번 누르기") + "\n2. '모의 위치 앱 선택' 누르기\n3. '계산기' 고르기", 16).apply { setLineSpacing(0f, 1.45f) }, MATCH, WRAP, t = 12)
            put(button(if (dev || ok) "개발자 옵션 열기" else "휴대전화 정보 열기", INK, WHITE, 16, 16) {
                try { startActivity(Intent(if (dev || ok) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS)) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            }, MATCH, dp(52), t = 14)
        }, MATCH, WRAP, b = 12)
        fun sw(name: String, sub: String, on: Boolean, f: (Boolean) -> Unit) {
            val t = Toggle(this).apply { this.on = on; contentDescription = name }
            val r = row().apply { put(col().apply { put(text(name, 17, INK, true), MATCH, WRAP); put(text(sub, 14, SUB), MATCH, WRAP, t = 5) }, 0, WRAP, 1f, r = 16); put(t, dp(56), dp(44)); setOnClickListener { t.on = !t.on; f(t.on) } }
            list.put(r, MATCH, dp(76)); list.put(View(this).apply { setBackgroundColor(0xFFDCE4EA.toInt()) }, MATCH, dp(1))
        }
        sw("다른 앱 위에 조이스틱 띄우기", "화면 위에 작게 떠 있어요", Spot.overlay && Settings.canDrawOverlays(this)) {
            Spot.flag("overlay", true, it)
            if (it && !Settings.canDrawOverlays(this)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        sw("진동", "한 칸 움직일 때마다", Spot.vibrate) { Spot.flag("vibrate", true, it) }
        sw("화면 계속 켜 두기", "이 앱을 보는 동안", Spot.awake) { Spot.flag("awake", false, it); if (it) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        sw("끄면 원래 위치로", "앱을 닫을 때 자동 복귀", Spot.autoBack) { Spot.flag("autoBack", true, it) }
        list.put(row().apply {
            put(col().apply { put(text("이름과 아이콘", 17, INK, true), MATCH, WRAP); put(text(if (Look.on(context)) "지금: ${Look.name(context)}" else "꺼짐", 14, SUB), MATCH, WRAP, t = 5) }, 0, WRAP, 1f)
            put(ImageView(context).apply { setImageResource(R.drawable.ic_back); rotation = 180f }, dp(24), dp(24), r = 16)
            setOnClickListener { dOn = Look.on(context); dName = Look.name(context); dIcon = Look.icon(context); Look.photo(context, true).delete(); look() }
        }, MATCH, dp(76))
        c.put(ScrollView(this).apply { addView(list) }, MATCH, 0, 1f)
    }

    // ── 이름과 아이콘 ──
    private var dOn = true; private var dName = ""; private var dIcon = "B"
    private fun look() {
        val c = open("look", "이름과 아이콘"); val list = col()
        val sw = Toggle(this).apply { on = dOn; contentDescription = "이름·아이콘 바꾸기" }
        val shot = ImageView(this); val label = text("", 15, WHITE).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        fun photo() = Look.photo(this, true).takeIf { it.exists() } ?: Look.photo(this).takeIf { it.exists() }
        fun round(f: java.io.File) = RoundPhoto(android.graphics.BitmapFactory.decodeFile(f.path))
        val cells = ArrayList<Pair<String, FrameLayout>>()
        fun show() {
            sw.on = dOn; label.text = if (dOn) dName.trim().ifEmpty { Look.CALC } else getString(R.string.own_name)
            val f = photo(); if (dOn && dIcon == Look.PHOTO && f != null) shot.setImageDrawable(round(f)) else shot.setImageResource(if (dOn) Look.ICONS[dIcon] ?: R.mipmap.ic_calc_b else R.mipmap.ic_launcher)
            for ((k, v) in cells) v.background = press(WHITE, 18).also { it.setDrawable(0, box(WHITE, 18).also { g -> g.setStroke(dp(if (k == dIcon && dOn) 3 else 2), if (k == dIcon && dOn) HOT else 0xFFDCE4EA.toInt()) }) }
        }
        list.put(row().apply {
            put(col().apply { put(text("이름·아이콘 바꾸기", 17, INK, true), MATCH, WRAP); put(text("끄면 '모의 위치'로 돌아가요", 14, SUB), MATCH, WRAP, t = 5) }, 0, WRAP, 1f, r = 16); put(sw, dp(56), dp(44))
            setOnClickListener { dOn = !dOn; show() }
        }, MATCH, dp(64))
        list.put(col().apply { background = box(0xFF2F5D73.toInt(), 22); gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); put(shot, dp(76), dp(76)); put(label, MATCH, WRAP, t = 10) }, MATCH, dp(168), t = 12)
        list.put(text("이름", 15, INK, true), MATCH, WRAP, t = 22)
        val e = EditText(this).apply {
            setText(dName); setSingleLine(); textSize = 17f; setTextColor(INK); setPadding(dp(16), 0, dp(16), 0); contentDescription = "앱 이름"
            filters = arrayOf(android.text.InputFilter.LengthFilter(20)); background = box(WHITE, 14).also { it.setStroke(dp(2), 0xFF7D93A6.toInt()) }; imeOptions = EditorInfo.IME_ACTION_DONE
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable) { dName = s.toString(); show() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        list.put(e, MATCH, dp(52), t = 8)
        list.put(text("아이콘", 15, INK, true), MATCH, WRAP, t = 22)
        val r = row()
        fun cell(k: String, name: String, v: View, size: Int, f: () -> Unit) {
            val b = FrameLayout(this).apply { contentDescription = name; isClickable = true; isFocusable = true; setOnClickListener { f() }; addView(v, FrameLayout.LayoutParams(size, size, Gravity.CENTER)) }
            cells += k to b; r.put(b, 0, dp(80), 1f, l = if (cells.size > 1) 8 else 0)
        }
        for ((k, id) in Look.ICONS) cell(k, "계산기 아이콘 $k", ImageView(this).apply { setImageResource(id) }, dp(54)) { dIcon = k; dOn = true; show() }
        val f = photo(); val gal = { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 7) } catch (_: Exception) { toast("갤러리를 열 수 없어요") } }
        cell(Look.PHOTO, "갤러리에서 고르기", if (f != null) ImageView(this).apply { setImageDrawable(round(f)) } else text("갤러리\n에서", 14, INK, true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.2f) }, if (f != null) dp(54) else MATCH) { gal() }
        list.put(r, MATCH, WRAP, t = 8)
        list.put(text("직접 쓴 이름과 갤러리 사진은 홈 화면 바로가기로 만들어져요. 앱 목록에는 '계산기'로 보여요.", 14, SUB).apply { setLineSpacing(0f, 1.35f) }, MATCH, WRAP, t = 14)
        c.put(ScrollView(this).apply { addView(list) }, MATCH, 0, 1f)
        c.put(button("적용하기", HOT, WHITE, 18, 18) {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(e.windowToken, 0)
            dName = dName.trim().ifEmpty { Look.CALC }
            try { if (!Look.apply(this, dOn, dName, dIcon)) toast("바꿨어요. 홈 화면에 나올 때까지 몇 초 걸려요") } catch (x: Exception) { toast("바꾸지 못했어요") }
            settings()
        }, MATCH, dp(58), t = 12)
        show()
    }
    @Deprecated("") override fun onActivityResult(q: Int, res: Int, d: Intent?) {
        val u = d?.data; if (q != 7 || res != RESULT_OK || u == null) return
        bg.execute {
            val ok = try { Look.load(this, u); true } catch (_: Throwable) { false }
            ui.post { if (!isDestroyed) { if (ok) { dIcon = Look.PHOTO; dOn = true; if (pageName == "look") look() } else toast("이 사진은 못 써요") } }
        }
    }
    @Deprecated("") override fun onBackPressed() { if (pageName == "look") settings() else if (page != null) close() else if (joyOn) joystick(false) else moveTaskToBack(true) }

    // ── 실제 위치 ──
    private val hear = object : LocationListener {
        override fun onLocationChanged(l: Location) { got(l) }
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }
    @Suppress("DEPRECATION") private fun got(l: Location) {
        if (Spot.on || l.isFromMockProvider) return
        val old = real; real = l; if (home && page == null) { map.go(l.latitude, l.longitude); if (old == null) nameSoon() }; refresh()
        if (old == null || realName.isEmpty() || old.distanceTo(l) > 100) name(l.latitude, l.longitude) { realName = it; refresh() }
    }
    private fun findReal() {
        if (Spot.on || !located()) { refresh(); return }
        try {
            lm.removeUpdates(hear)
            for (p in lm.getProviders(true)) if (p != "passive") { lm.getLastKnownLocation(p)?.let { got(it) }; lm.requestLocationUpdates(p, 5000, 5f, hear) }
        } catch (_: Exception) {}
        refresh()
    }

    // ── 이름 찾기 ──
    private var ask = 0
    private val nameTask = Runnable { val n = ++ask; name(map.lat, map.lng) { if (n == ask) { tag.text = it; if (!home) spotName = it; tag.visibility = if (it.isEmpty()) View.INVISIBLE else View.VISIBLE; root.post { place() } } } }
    private fun nameSoon() { ask++; ui.removeCallbacks(nameTask); tag.visibility = View.INVISIBLE; ui.postDelayed(nameTask, 600) }
    @Suppress("DEPRECATION") private fun name(a: Double, b: Double, f: (String) -> Unit) = bg.execute {
        val s = try {
            Geocoder(this, Locale.KOREA).getFromLocation(a, b, 1)?.firstOrNull()?.let { x ->
                listOf(x.locality ?: x.adminArea, x.subLocality, x.thoroughfare).filterNot { it.isNullOrBlank() }.distinct().takeLast(2).joinToString(" ")
            } ?: ""
        } catch (_: Exception) { "" }
        ui.post { if (!isDestroyed) f(s) }
    }
    @Suppress("DEPRECATION") private fun find(q: String) {
        if (q.isBlank()) return
        Geo.parse(q)?.let { home = false; map.go(it.first, it.second); map.zoom = 16.0; refresh(); nameSoon(); return }
        bg.execute {
            var l = try { Geocoder(this, Locale.KOREA).getFromLocationName(q, 5)?.map { Place(it.getAddressLine(0) ?: q, it.latitude, it.longitude) } ?: emptyList() } catch (_: Exception) { emptyList() }
            if (l.isEmpty()) l = try {
                val c = URL("https://nominatim.openstreetmap.org/search?format=json&limit=5&accept-language=ko&q=" + URLEncoder.encode(q, "UTF-8")).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", AGENT); c.connectTimeout = 8000; c.readTimeout = 8000
                val a = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
                List(a.length()) { val o = a.getJSONObject(it); Place(o.getString("display_name"), o.getString("lat").toDouble(), o.getString("lon").toDouble()) }
            } catch (_: Exception) { emptyList() }
            ui.post {
                if (isDestroyed || isFinishing) return@post
                fun go(p: Place) { home = false; map.go(p.lat, p.lng); map.zoom = 16.0; refresh(); nameSoon() }
                when (l.size) { 0 -> toast("'$q' 못 찾았어요"); 1 -> go(l[0]); else -> AlertDialog.Builder(this).setTitle("어디로 갈까요?").setItems(l.map { it.name }.toTypedArray()) { _, i -> go(l[i]) }.show() }
            }
        }
    }
}
