package com.example.posematch

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlin.math.max

/** 사람 관절 찾기. live = 카메라용(빠름), 아니면 사진용(정확함) */
class Tracker(c: Context, live: Boolean, model: String = if (live) "lite" else "full", sure: Float = if (live) .5f else .35f) : AutoCloseable {
    private val lm = PoseLandmarker.createFromOptions(c.applicationContext, PoseLandmarker.PoseLandmarkerOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath("pose_landmarker_$model.task").build())
        .setRunningMode(if (live) RunningMode.VIDEO else RunningMode.IMAGE)
        .setNumPoses(if (live) 1 else 3)
        .setMinPoseDetectionConfidence(sure)
        .setMinPosePresenceConfidence(sure).setMinTrackingConfidence(.5f)
        .build())
    private var last = 0L

    fun track(b: Bitmap, ms: Long): Pose? {
        last = max(last + 1, ms)
        return poses(lm.detectForVideo(BitmapImageBuilder(b).build(), last)).firstOrNull()
    }

    /** 사진 속 사람들. 뒤에 작게 지나가는 사람은 뺀다 */
    fun find(b: Bitmap): List<Pose> {
        val all = poses(lm.detect(BitmapImageBuilder(b).build())).filter { it.usable() }
        val big = all.maxOfOrNull { it.size() } ?: return emptyList()
        return all.filter { it.size() >= big * .6f }
    }

    private fun poses(r: PoseLandmarkerResult): List<Pose> = r.landmarks().indices.mapNotNull { k ->
        val a = r.landmarks()[k]; val w = r.worldLandmarks()[k]
        if (a.size < 33 || w.size < 33) return@mapNotNull null
        Pose(FloatArray(99) { i -> w[i / 3].let { q -> when (i % 3) { 0 -> q.x(); 1 -> q.y(); else -> q.z() } } },
            FloatArray(33) { a[it].visibility().orElse(1f) },
            FloatArray(66) { i -> if (i % 2 == 0) a[i / 2].x() else a[i / 2].y() })
    }

    override fun close() = lm.close()
}
