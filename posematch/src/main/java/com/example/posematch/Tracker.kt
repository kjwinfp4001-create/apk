package com.example.posematch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlin.math.max

/** 사람 관절 찾기. live = 카메라용(이어지는 장면), 아니면 사진용 */
class Tracker(c: Context, live: Boolean) : AutoCloseable {
    private val lm = PoseLandmarker.createFromOptions(c.applicationContext, PoseLandmarker.PoseLandmarkerOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath("pose_landmarker_full.task").build())
        .setRunningMode(if (live) RunningMode.VIDEO else RunningMode.IMAGE)
        .setNumPoses(if (live) 1 else 3)
        .setMinPoseDetectionConfidence(if (live) .5f else .35f)
        .setMinPosePresenceConfidence(.5f).setMinTrackingConfidence(.5f)
        .build())
    private var last = 0L
    private var wide = false; private var misses = 0
    private var room: Bitmap? = null

    fun track(b: Bitmap, ms: Long): Pose? {
        last = max(last + 1, ms)
        val p = poses(lm.detectForVideo(image(b, wide), last), wide).maxByOrNull { it.size() }
        // 셀카처럼 윗몸만 크게 나오면 둘레에 여백을 붙여야 찾는다. 못 찾는 동안 번갈아 해 본다
        if (p == null) { if (++misses % 2 == 0) wide = !wide } else misses = 0
        return p
    }

    /** 사진 속 사람들. 뒤에 작게 지나가는 사람은 뺀다 */
    fun find(b: Bitmap): List<Pose> {
        val all = (poses(lm.detect(image(b, false)), false) + poses(lm.detect(image(b, true)), true)).filter { it.usable() }.sortedByDescending { it.size() }
        val big = all.firstOrNull()?.size() ?: return emptyList()
        return all.filter { it.size() >= big * .6f }.take(4)
    }

    private fun image(b: Bitmap, wide: Boolean): MPImage {
        if (!wide) return BitmapImageBuilder(b).build()
        val w = b.width * 3 / 2; val h = b.height * 3 / 2
        val r = room?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { room = it; it.eraseColor(0xFF808080.toInt()) }
        Canvas(r).drawBitmap(b, w / 6f, h / 15f, null)
        return BitmapImageBuilder(r).build()
    }

    private fun poses(r: PoseLandmarkerResult, wide: Boolean): List<Pose> = r.landmarks().indices.mapNotNull { k ->
        val a = r.landmarks()[k]; val w = r.worldLandmarks()[k]
        if (a.size < 33 || w.size < 33) return@mapNotNull null
        Pose(FloatArray(99) { i -> w[i / 3].let { q -> when (i % 3) { 0 -> q.x(); 1 -> q.y(); else -> q.z() } } },
            FloatArray(33) { a[it].visibility().orElse(1f) },
            FloatArray(66) { i -> if (i % 2 == 0) a[i / 2].x().let { if (wide) it * 1.5f - .25f else it } else a[i / 2].y().let { if (wide) it * 1.5f - .1f else it } })
    }

    override fun close() = lm.close()
}
