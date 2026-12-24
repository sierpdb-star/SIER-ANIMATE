package com.siercorp.animate.motion

import android.graphics.Bitmap
import android.graphics.Color
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.Closeable
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class PhotoLandmark(val type: Int, val x: Float, val y: Float, val confidence: Float)
data class PhotoSubject(val foreground: Bitmap, val landmarks: Map<Int, PhotoLandmark>)

/** On-device portrait cutout and source skeleton analysis for the articulated mesh. */
class PhotoSubjectAnalyzer : Closeable {
    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
    )
    private val poseDetector: PoseDetector = PoseDetection.getClient(
        PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.SINGLE_IMAGE_MODE)
            .build()
    )

    fun analyze(source: Bitmap): PhotoSubject {
        require(source.width >= 128 && source.height >= 128) {
            "Escolha uma foto com a pessoa visível e em boa resolução."
        }
        val image = InputImage.fromBitmap(source, 0)
        val mask = Tasks.await(segmenter.process(image), 45, TimeUnit.SECONDS)
        val pose = Tasks.await(poseDetector.process(image), 45, TimeUnit.SECONDS)
        val foreground = applyMask(source, mask)
        val landmarks = pose.allPoseLandmarks.associate { point: PoseLandmark ->
            point.landmarkType to PhotoLandmark(
                point.landmarkType,
                point.position.x / source.width.toFloat(),
                point.position.y / source.height.toFloat(),
                point.inFrameLikelihood
            )
        }
        val required = listOf(
            PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP
        )
        val usable = required.count { (landmarks[it]?.confidence ?: 0f) >= 0.35f }
        require(usable >= 3) {
            "Não consegui identificar o corpo na foto. Use uma foto nítida, de preferência de frente e mostrando o corpo."
        }
        return PhotoSubject(foreground, landmarks)
    }

    private fun applyMask(source: Bitmap, mask: SegmentationMask): Bitmap {
        val width = source.width
        val height = source.height
        val maskWidth = mask.width
        val maskHeight = mask.height
        val confidence = mask.buffer
        confidence.rewind()
        confidence.order(ByteOrder.nativeOrder())
        val values = FloatArray(maskWidth * maskHeight)
        confidence.asFloatBuffer().get(values)
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        for (y in 0 until height) {
            val my = (y.toFloat() * maskHeight / height).toInt().coerceIn(0, maskHeight - 1)
            for (x in 0 until width) {
                val mx = (x.toFloat() * maskWidth / width).toInt().coerceIn(0, maskWidth - 1)
                val alpha = ((values[my * maskWidth + mx].coerceIn(0f, 1f) - 0.12f) / 0.76f)
                    .coerceIn(0f, 1f)
                val old = pixels[y * width + x]
                pixels[y * width + x] = Color.argb(
                    (Color.alpha(old) * alpha).roundToInt(),
                    Color.red(old), Color.green(old), Color.blue(old)
                )
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    override fun close() {
        segmenter.close()
        poseDetector.close()
    }
}
