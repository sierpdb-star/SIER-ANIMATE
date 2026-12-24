package com.siercorp.animate.motion

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.google.mlkit.vision.pose.PoseLandmark
import java.io.Closeable
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * First stage of SIER ANIMATE's non-generative motion-transfer pipeline.
 *
 * Samples a reference video and records normalized body landmarks. This is
 * movement data only: it does not create or claim to create the final MP4.
 * Call from Dispatchers.IO because frame extraction and Tasks.await are blocking.
 */
data class MotionPoint(
    val type: Int,
    val x: Float,
    val y: Float,
    val z: Float,
    val confidence: Float
)

data class MotionFrame(
    val timeUs: Long,
    val width: Int,
    val height: Int,
    val points: List<MotionPoint>
)

data class MotionSequence(
    val durationMs: Long,
    val frames: List<MotionFrame>
) {
    val detectedFrames: Int get() = frames.count { it.points.isNotEmpty() }
}

class ReferenceMotionAnalyzer : Closeable {
    private val detector: PoseDetector = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .build()
    )

    fun analyze(context: Context, videoUri: Uri, maxFrames: Int = 24): MotionSequence {
        require(maxFrames in 2..60) { "A quantidade de quadros deve ficar entre 2 e 60." }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, videoUri)
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: error("Não foi possível ler a duração do vídeo.")
            require(durationMs > 0) { "O vídeo está vazio ou não pode ser lido." }

            val frameCount = max(2, minOf(maxFrames, ((durationMs / 1000L) * 2L).toInt().coerceAtLeast(2)))
            val frames = ArrayList<MotionFrame>(frameCount)
            for (index in 0 until frameCount) {
                val timeUs = if (frameCount == 1) 0L
                    else (durationMs * 1000L * index) / (frameCount - 1)
                val bitmap: Bitmap = retriever.getFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: continue
                try {
                    val image = InputImage.fromBitmap(bitmap, 0)
                    val pose = Tasks.await(detector.process(image), 30, TimeUnit.SECONDS)
                    val points = pose.allPoseLandmarks.map { landmark: PoseLandmark ->
                        val p = landmark.position3D
                        MotionPoint(
                            type = landmark.landmarkType,
                            x = (p.x / bitmap.width).coerceIn(0f, 1f),
                            y = (p.y / bitmap.height).coerceIn(0f, 1f),
                            z = p.z / max(bitmap.width, bitmap.height).toFloat(),
                            confidence = landmark.inFrameLikelihood
                        )
                    }
                    frames += MotionFrame(timeUs, bitmap.width, bitmap.height, points)
                } finally {
                    bitmap.recycle()
                }
            }
            return MotionSequence(durationMs, frames)
        } finally {
            retriever.release()
        }
    }

    override fun close() {
        detector.close()
    }
}
