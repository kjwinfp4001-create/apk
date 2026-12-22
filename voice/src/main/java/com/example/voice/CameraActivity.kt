package com.example.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** 카메라로 보기: ML Kit(무료·인터넷 없이)로 물체와 글자 읽기 */
class CameraActivity : ComponentActivity() {
    private val h = Handler(Looper.getMainLooper())
    private val main = Executor { h.post(it) }
    private val work = Executors.newSingleThreadExecutor()
    private val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
    private val reader = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    private lateinit var speaker: Speaker
    private lateinit var preview: PreviewView
    private lateinit var labelsTv: TextView
    private lateinit var textTv: TextView

    @Volatile private var busy = false
    private var lastRun = 0L
    private var labels: List<String> = emptyList()
    private var words = ""
    private var lastSpoken = ""
    private var lastSpeakAt = 0L

    private fun dp(v: Number) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        setContentView(build())
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 5)
    }

    private fun build(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(C.BG) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // 가운데 조준 꺾쇠
        val aim = View(this).apply { background = Bracket(this@CameraActivity, 0x00000000) }
        root.addView(aim, FrameLayout.LayoutParams(dp(240), dp(240), Gravity.CENTER))

        val overlay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(16)) }
        overlay.setOnApplyWindowInsetsListener { v, ins ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars()); top = b.top; bottom = b.bottom
            } else {
                @Suppress("DEPRECATION")
                top = ins.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = ins.systemWindowInsetBottom
            }
            v.setPadding(dp(16), dp(12) + top, dp(16), dp(16) + bottom)
            ins
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setColorFilter(C.CYAN)
            background = Ui.ripple(Ui.round(this@CameraActivity, C.a(C.BG, .6f), 6, 1f, C.a(C.CYAN, .45f)))
            contentDescription = "닫기"
            setOnClickListener { finish() }
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))
        bar.addView(Ui.text(this, "카메라로 보기", 20f, C.TEXT, true),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
        overlay.addView(bar)
        overlay.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Bracket(this@CameraActivity, C.a(C.BG, .82f))
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        panel.addView(Ui.text(this, "보이는 것", 13f, C.YELLOW))
        labelsTv = Ui.text(this, "찾는 중…", 20f, C.CYAN_L, true).apply { setPadding(0, dp(4), 0, 0) }
        textTv = Ui.text(this, "", 14f, C.MUTE).apply { maxLines = 3; setPadding(0, dp(6), 0, 0) }
        panel.addView(labelsTv); panel.addView(textTv)
        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        val say = Ui.primary(this, "말해 줘").apply { setOnClickListener { speakNow(true) } }
        val read = Ui.chip(this, "글자 읽기").apply {
            setOnClickListener { speaker.speak(if (words.isNotBlank()) "글자는 $words 라고 써 있어." else "글자가 안 보여.") }
        }
        btns.addView(say, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).apply { marginEnd = dp(5) })
        btns.addView(read, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).apply { marginStart = dp(5) })
        panel.addView(btns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        overlay.addView(panel)
        root.addView(overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            try {
                val prov = f.get()
                val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                val an = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                an.setAnalyzer(work) { analyze(it) }
                prov.unbindAll()
                prov.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, an)
                speaker.speak("카메라 켰어. 보여 주고 싶은 걸 비춰 줘.")
            } catch (e: Exception) {
                labelsTv.text = "카메라를 못 켰어"
            }
        }, main)
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun analyze(proxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val media = proxy.image
        if (busy || now - lastRun < 1200 || media == null) { proxy.close(); return }
        busy = true; lastRun = now
        val img = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        val t1 = labeler.process(img)
        val t2 = reader.process(img)
        Tasks.whenAllComplete(t1, t2).addOnCompleteListener(main) {
            val labs = if (t1.isSuccessful) t1.result.filter { it.confidence >= 0.6f }
                .sortedByDescending { it.confidence }.take(4).map { Labels.ko(it.text) }.distinct() else emptyList()
            val txt = if (t2.isSuccessful) t2.result.text.replace("\n", " ").trim().take(120) else ""
            proxy.close()
            busy = false
            show(labs, txt)
        }
    }

    private fun show(labs: List<String>, txt: String) {
        labels = labs; words = txt
        labelsTv.text = if (labs.isEmpty()) "찾는 중…" else labs.joinToString(" · ")
        textTv.text = if (txt.isNotEmpty()) "글자: $txt" else ""
        speakNow(false)
    }

    private fun speakNow(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (labels.isEmpty()) { if (force) speaker.speak("아직 잘 안 보여."); return }
        if (!force && (labels.first() == lastSpoken || now - lastSpeakAt < 4000)) return
        lastSpoken = labels.first(); lastSpeakAt = now
        speaker.speak(labels.take(2).joinToString(", ") + " 보여.")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 5) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
            else { labelsTv.text = "카메라 권한이 필요해"; speaker.speak("카메라 권한이 필요해.") }
        }
    }

    override fun onDestroy() {
        work.shutdown()
        labeler.close(); reader.close()
        speaker.shutdown()
        super.onDestroy()
    }
}
