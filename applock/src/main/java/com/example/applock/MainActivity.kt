package com.example.applock

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var store: Store
    private var locked = true
    private var extAt = 0L          // 설정 화면 다녀오는 중 (2분 안에 돌아오면 다시 안 잠금)
    private var page = "settings"
    private var newPin = ""

    private fun dp(v: Number) = Ui.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this)
    }

    override fun onResume() {
        super.onResume()
        if (extAt != 0L) {
            if (SystemClock.elapsedRealtime() - extAt > 120_000) locked = true
            extAt = 0L
        }
        when {
            !store.hasPin -> showCreatePin(1, false)
            locked -> showLock()
            page == "apps" -> showApps()
            else -> showSettings()
        }
    }

    override fun onStop() {
        super.onStop()
        if (extAt == 0L) locked = true
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!locked && store.hasPin && page != "settings") showSettings()
        else super.onBackPressed()
    }

    // ───────── 화면 색 ─────────
    @Suppress("DEPRECATION")
    private fun darkBars() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    @Suppress("DEPRECATION")
    private fun lightBars() {
        window.statusBarColor = C.SURFACE
        window.navigationBarColor = C.SURFACE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    // ───────── 잠금 / 비번 만들기 ─────────
    private fun showLock() {
        darkBars()
        val ls = LockScreen(
            this, "", store.disguise, "설정 열기", false,
            check = { store.checkPin(it) },
            onUnlock = { locked = false; page = "settings"; showSettings() },
            onLeave = { finish() },
            onCancel = {},
        )
        setContentView(ls.root)
    }

    private fun showCreatePin(step: Int, fromSettings: Boolean) {
        darkBars()
        lateinit var pad: PinPad
        pad = PinPad(
            this,
            if (step == 1) "새 비밀번호 만들기" else "한 번 더 입력",
            "숫자 4자리",
            if (fromSettings) "취소" else null,
            onDone = { p ->
                when {
                    step == 1 -> { newPin = p; showCreatePin(2, fromSettings) }
                    p == newPin -> {
                        store.setPin(p)
                        locked = false
                        Toast.makeText(this, "비밀번호를 저장했어요", Toast.LENGTH_SHORT).show()
                        showSettings()
                    }
                    else -> pad.showWrong("두 번이 달라요. 처음부터 다시") { showCreatePin(1, fromSettings) }
                }
            },
            onCancel = { showSettings() },
        )
        setContentView(pad.view)
    }

    // ───────── 설정 ─────────
    private fun a11yOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.split(':').any { it.startsWith("$packageName/") && it.endsWith("LockService") }
    }

    private fun goExternal(i: Intent) {
        extAt = SystemClock.elapsedRealtime()
        try { startActivity(i) } catch (_: Exception) { extAt = 0L }
    }

    private fun showSettings() {
        page = "settings"
        lightBars()
        val col = column()
        col.addView(header("앱 잠금", back = false))
        if (!a11yOn()) col.addView(permCard())

        col.addView(section("잠금"))
        col.addView(navRow("잠글 앱 고르기", "${store.locked.size}개 잠김") { showApps() })
        col.addView(navRow("비밀번호 바꾸기", "숫자 4자리") { showCreatePin(1, true) })

        col.addView(section("위장"))
        col.addView(switchRow("오류 위장 화면", "빈 곳을 2초 안에 5번 탭하면 비번 창", store.disguise) { store.disguise = it })

        col.addView(section("숨기기"))
        col.addView(switchRow("앱 투명하게 하기", "홈 화면에서 이 앱 아이콘·이름이 안 보여요", store.clear) {
            setClear(it)
            showSettings()
        })
        if (store.clear) {
            col.addView(infoBox(
                "홈 화면에서 이 앱이 빈칸처럼 보여요. 그 빈칸을 누르면 오류 위장 화면이 떠요.\n" +
                    "홈 화면에서 아이콘이 없어지면, 앱 목록에서 빈칸을 찾아 홈 화면에 놓으세요."))
        }

        col.addView(section("보호"))
        col.addView(switchRow("삭제 방지", "이 앱을 지우거나 권한을 끌 때 비밀번호", store.protect) { store.protect = it })

        setContentView(scroll(col))
    }

    private fun setClear(on: Boolean) {
        store.clear = on
        val pm = packageManager
        val normal = ComponentName(this, "$packageName.LauncherNormal")
        val clear = ComponentName(this, "$packageName.LauncherClear")
        // 새 아이콘을 먼저 켜고 옛 아이콘을 끔
        pm.setComponentEnabledSetting(if (on) clear else normal,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        pm.setComponentEnabledSetting(if (on) normal else clear,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
    }

    // ───────── 잠글 앱 고르기 ─────────
    private fun showApps() {
        page = "apps"
        lightBars()
        val col = column()
        col.addView(header("잠글 앱 고르기", back = true))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.addView(Ui.text(this, "앱 목록 불러오는 중…", 14f, C.ON_VAR).apply { setPadding(dp(24), dp(16), dp(24), dp(16)) })
        col.addView(list)
        setContentView(scroll(col))
        Thread {
            val pm = packageManager
            val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .distinctBy { it.activityInfo.packageName }
                .filter { it.activityInfo.packageName != packageName }
                .map { Triple(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
                .sortedBy { it.second }
            runOnUiThread {
                if (page != "apps" || locked) return@runOnUiThread
                list.removeAllViews()
                apps.forEach { (p, l, ic) -> list.addView(appRow(p, l, ic)) }
            }
        }.start()
    }

    private fun appRow(pkg: String, label: String, icon: Drawable): View {
        val sw = Switch(this).apply {
            isChecked = pkg in store.locked
            contentDescription = "$label 잠그기"
            setOnCheckedChangeListener { _, on ->
                store.locked = if (on) store.locked + pkg else store.locked - pkg
            }
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
            minimumHeight = dp(64)
            background = Ui.ripple(null, Ui.round(this@MainActivity, Color.WHITE, 0))
            setOnClickListener { sw.toggle() }
            addView(ImageView(this@MainActivity).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(Ui.text(this@MainActivity, label, 16f, C.ON), LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(16); rightMargin = dp(16) })
            addView(sw)
        }
    }

    // ───────── 부품 ─────────
    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(8), 0, dp(40))
    }

    private fun scroll(v: View) = ScrollView(this).apply {
        setBackgroundColor(C.SURFACE)
        isFillViewport = true
        addView(v)
    }

    private fun header(title: String, back: Boolean) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(if (back) 8 else 24), dp(16), dp(16), dp(8))
        if (back) {
            val b = Ui.icon(this@MainActivity, R.drawable.ic_back, C.ON).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = Ui.ripple(null, Ui.oval(this@MainActivity, Color.WHITE))
                contentDescription = "뒤로"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                setOnClickListener { showSettings() }
            }
            addView(b, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(4) })
        }
        addView(Ui.text(this@MainActivity, title, 22f, C.ON))
    }

    private fun section(t: String) = Ui.text(this, t, 14f, C.PRIMARY, true).apply {
        setPadding(dp(24), dp(16), dp(24), dp(4))
    }

    private fun texts(title: String, sub: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(Ui.text(this@MainActivity, title, 16f, C.ON))
        addView(Ui.text(this@MainActivity, sub, 14f, C.ON_VAR).apply { setPadding(0, dp(2), 0, 0) })
    }

    private fun rowBase() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(24), dp(12), dp(24), dp(12))
        minimumHeight = dp(72)
        background = Ui.ripple(null, Ui.round(this@MainActivity, Color.WHITE, 0))
    }

    private fun navRow(title: String, sub: String, onClick: () -> Unit) = rowBase().apply {
        setOnClickListener { onClick() }
        addView(texts(title, sub), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(Ui.icon(this@MainActivity, R.drawable.ic_chevron, C.ON_VAR), LinearLayout.LayoutParams(dp(24), dp(24)))
    }

    private fun switchRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit): View {
        val sw = Switch(this).apply {
            isChecked = on
            contentDescription = title
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        return rowBase().apply {
            setOnClickListener { sw.toggle() }
            addView(texts(title, sub), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(16) })
            addView(sw)
        }
    }

    private fun infoBox(t: String) = LinearLayout(this).apply {
        background = Ui.round(this@MainActivity, C.INFO_BG, 16)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        addView(Ui.icon(this@MainActivity, R.drawable.ic_info, 0xFF4A4458.toInt()), LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(Ui.text(this@MainActivity, t, 14f, C.INFO_TEXT).apply { setLineSpacing(0f, 1.2f) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(12) })
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(24), dp(4), dp(24), dp(8)) }
    }

    private fun permCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.round(this@MainActivity, C.WARN_BG, 16)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(16), dp(8), dp(16), dp(8)) }
        addView(Ui.text(this@MainActivity, "접근성 권한을 켜 주세요", 16f, C.WARN_TEXT, true))
        addView(Ui.text(this@MainActivity,
            "켜야 잠금·삭제 방지가 작동해요.\n'제한된 설정' 창이 뜨면: 앱 정보 › 오른쪽 위 ⋮ › 제한된 설정 허용 → 다시 켜기",
            14f, C.WARN_TEXT).apply { setPadding(0, dp(6), 0, dp(12)); setLineSpacing(0f, 1.2f) })
        val btns = LinearLayout(this@MainActivity)
        btns.addView(pill("접근성 열기", true) { goExternal(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        btns.addView(pill("앱 정보 열기", false) {
            goExternal(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
        addView(btns)
    }

    private fun pill(t: String, filled: Boolean, onClick: () -> Unit): TextView =
        Ui.text(this, t, 14f, if (filled) Color.WHITE else C.PRIMARY, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(20), 0, dp(20), 0)
            val shape = if (filled) Ui.round(this@MainActivity, C.PRIMARY, 22)
            else Ui.round(this@MainActivity, Color.TRANSPARENT, 22, 1, 0xFF79747E.toInt())
            background = Ui.ripple(shape, Ui.round(this@MainActivity, Color.WHITE, 22))
            setOnClickListener { onClick() }
        }
}
