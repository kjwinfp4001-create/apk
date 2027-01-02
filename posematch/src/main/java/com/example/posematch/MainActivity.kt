package com.example.posematch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.concurrent.thread

/** 화면 하나. 뒤로 가면 아래 화면이 다시 보인다 */
abstract class Screen(val a: MainActivity) : FrameLayout(a) {
    open fun shown() {}
    open fun hidden() {}
    open fun back() = false
    /** 상태 바·아래 버튼에 안 가리게 여백 */
    open fun insets(top: Int, bottom: Int) = setPadding(dp(20), top + dp(8), dp(20), bottom + dp(16))
}

class MainActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private val stack = ArrayList<Screen>()
    private var insetTop = 0; private var insetBottom = 0
    val top get() = stack.lastOrNull()

    private val zips = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { bring(it, true) }
    private val gallery = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { bring(it, false) }
    private val camera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        asked = true; if (ok) top?.shown() else (top as? CameraScreen)?.denied()
    }
    private var asked = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Prefs.init(this)
        window.drawBehindBars()
        root = FrameLayout(this); setContentView(root)
        root.setOnApplyWindowInsetsListener { _, i ->
            @Suppress("DEPRECATION") run { insetTop = i.systemWindowInsetTop; insetBottom = i.systemWindowInsetBottom }
            stack.forEach(::pad); i
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = goBack() })
        open(HomeScreen(this))
        thread { Library.load(applicationContext); runOnUiThread { if (Library.photos.isNotEmpty() && stack.size == 1) open(PhotosScreen(this)) else top?.shown() } }
    }

    @Suppress("DEPRECATION")
    private fun android.view.Window.drawBehindBars() {
        decorView.systemUiVisibility = decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    /** 어두운 사진 위에서는 시계·배터리 글자를 밝게 */
    @Suppress("DEPRECATION")
    fun darkTop(dark: Boolean) {
        val f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.run { systemUiVisibility = if (dark) systemUiVisibility and f.inv() else systemUiVisibility or f }
    }

    private fun pad(s: Screen) = s.insets(insetTop, insetBottom)

    fun open(s: Screen) {
        top?.let { it.hidden(); it.visibility = View.GONE }
        stack += s; pad(s)
        root.addView(s, FrameLayout.LayoutParams(-1, -1)); s.alpha = 0f; s.animate().alpha(1f).setDuration(140).start()
        s.shown()
    }
    /** 이미 열려 있으면 거기로 돌아가고, 아니면 새로 연다 */
    fun goTo(type: Class<out Screen>, make: () -> Screen) {
        if (stack.none { type.isInstance(it) }) return open(make())
        while (!type.isInstance(top)) pop()
        top!!.visibility = View.VISIBLE; top!!.shown()
    }
    private fun pop() { val s = stack.removeAt(stack.size - 1); s.hidden(); root.removeView(s) }
    fun goBack() {
        if (top?.back() == true) return
        if (stack.size <= 1) return finish()
        pop(); top!!.visibility = View.VISIBLE; top!!.shown()
    }

    fun pickZip() = runCatching { zips.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/x-zip", "application/octet-stream")) }.onFailure { say("파일 앱이 없음") }
    fun pickPhotos() = runCatching { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { say("갤러리를 못 엶") }
    fun bring(u: List<Uri>, zip: Boolean) {
        if (u.isEmpty()) return
        if (Importer.state?.running == true) return say("지금 등록 중")
        Importer.start(this, u, zip)
        goTo(PhotosScreen::class.java) { PhotosScreen(this) }
    }
    fun startCamera() { if (Library.photos.isEmpty()) say("사진부터 넣기") else goTo(CameraScreen::class.java) { CameraScreen(this) } }

    fun canCamera() = fakeCamera != null || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    fun askCamera() {
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA))
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        else camera.launch(Manifest.permission.CAMERA)
    }
    fun say(s: String) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }

    override fun onStart() { super.onStart(); top?.shown() }
    override fun onStop() { super.onStop(); top?.hidden() }

    companion object {
        /** 시험할 때만 카메라 대신 사진을 넣는다. 평소엔 항상 null */
        @Volatile var fakeCamera: (() -> Bitmap)? = null
    }
}
