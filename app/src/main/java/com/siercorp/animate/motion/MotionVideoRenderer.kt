package com.siercorp.animate.motion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Non-generative first motion-transfer renderer.
 * Maps the reference body's torso translation, scale and lean onto the selected
 * portrait, then encodes the resulting frames as an H.264 MP4 on-device.
 * This moves the complete portrait as a 2D layer; it does not synthesize hidden
 * limbs or independently articulate the person's joints.
 */
object MotionVideoRenderer {
    private const val WIDTH = 480
    private const val HEIGHT = 480
    private const val FPS = 24
    private const val MAX_SECONDS = 15

    fun render(
        context: Context,
        photoUri: Uri,
        sequence: MotionSequence,
        output: File,
        onProgress: (Int) -> Unit = {}
    ) {
        require(sequence.detectedFrames >= 2) { "O vídeo não tem movimentos suficientes para transferir." }
        val input = context.contentResolver.openInputStream(photoUri)
            ?: error("Não foi possível abrir a foto selecionada.")
        val photo = input.use { BitmapFactory.decodeStream(it) }
            ?: error("A imagem selecionada não pôde ser decodificada.")
        val poses = sequence.frames.filter { it.points.isNotEmpty() }
        require(poses.size >= 2) { "São necessários pelo menos dois quadros com corpo detectado." }

        val seconds = min(MAX_SECONDS.toLong(), max(1L, sequence.durationMs / 1000L))
        val frameCount = (seconds * FPS).toInt().coerceAtLeast(FPS)
        val first = bodyPose(poses.first())
        val codec = MediaCodec.createEncoderByType("video/avc")
        var muxer: MediaMuxer? = null
        var trackIndex = -1
        var muxerStarted = false
        try {
            val capabilities = codec.codecInfo.getCapabilitiesForType("video/avc")
            val colorFormat = capabilities.colorFormats.firstOrNull {
                it == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar ||
                    it == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
            } ?: error("Este celular não oferece um formato YUV compatível para exportar MP4.")
            val format = MediaFormat.createVideoFormat("video/avc", WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val activeMuxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = activeMuxer
            val bufferInfo = MediaCodec.BufferInfo()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val frameBitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frameBitmap)
            val scaledPhoto = fit(photo, WIDTH, HEIGHT)
            var submitted = 0
            var inputEnded = false
            var outputEnded = false
            while (!outputEnded) {
                if (!inputEnded && submitted < frameCount) {
                    val ptsUs = submitted * 1_000_000L / FPS
                    val pose = interpolatePose(poses, ptsUs, sequence.durationMs * 1000L)
                    val dx = (pose.cx - first.cx) * 0.9f
                    val dy = (pose.cy - first.cy) * 0.9f
                    val scale = (pose.scale / first.scale).coerceIn(0.72f, 1.35f)
                    val angle = (pose.angle - first.angle).coerceIn(-0.65f, 0.65f)
                    canvas.drawColor(Color.BLACK)
                    val matrix = Matrix().apply {
                        postTranslate(-scaledPhoto.width / 2f, -scaledPhoto.height / 2f)
                        postScale(scale, scale)
                        postRotate(angle * 57.29578f)
                        postTranslate(WIDTH / 2f + dx * WIDTH, HEIGHT / 2f + dy * HEIGHT)
                    }
                    canvas.drawBitmap(scaledPhoto, matrix, paint)
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val buffer = codec.getInputBuffer(inputIndex) ?: error("Buffer de vídeo indisponível.")
                        buffer.clear()
                        val pixels = IntArray(WIDTH * HEIGHT)
                        frameBitmap.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
                        rgbToYuv(pixels, buffer, colorFormat)
                        codec.queueInputBuffer(inputIndex, 0, buffer.position(), ptsUs, 0)
                        submitted++
                        onProgress((submitted * 90) / frameCount)
                    }
                } else if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, frameCount * 1_000_000L / FPS, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    }
                }

                var outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !muxerStarted) {
                    trackIndex = activeMuxer.addTrack(codec.outputFormat)
                    activeMuxer.start()
                    muxerStarted = true
                    outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0)
                }
                while (outputIndex >= 0) {
                    val encoded = codec.getOutputBuffer(outputIndex)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) bufferInfo.size = 0
                    if (bufferInfo.size > 0 && encoded != null) {
                        if (!muxerStarted) error("Formato de saída do MP4 não foi inicializado.")
                        encoded.position(bufferInfo.offset)
                        encoded.limit(bufferInfo.offset + bufferInfo.size)
                        activeMuxer.writeSampleData(trackIndex, encoded, bufferInfo)
                    }
                    val eos = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (eos) { outputEnded = true; break }
                    outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0)
                }
            }
            if (!muxerStarted) error("O codificador não produziu quadros MP4.")
            onProgress(100)
            frameBitmap.recycle()
            scaledPhoto.recycle()
        } finally {
            try { codec.stop() } catch (_: Exception) { }
            codec.release()
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) { }
            muxer?.release()
            photo.recycle()
        }
    }

    private data class Pose(val cx: Float, val cy: Float, val scale: Float, val angle: Float)

    private fun bodyPose(frame: MotionFrame): Pose {
        fun point(type: Int) = frame.points.firstOrNull { it.type == type }
        val ls = point(11); val rs = point(12); val lh = point(23); val rh = point(24)
        val shoulders = if (ls != null && rs != null) Pair(ls, rs) else null
        val hips = if (lh != null && rh != null) Pair(lh, rh) else null
        val centerX = shoulders?.let { (it.first.x + it.second.x) / 2f } ?: 0.5f
        val centerY = if (shoulders != null && hips != null)
            (shoulders.first.y + shoulders.second.y + hips.first.y + hips.second.y) / 4f
        else shoulders?.let { (it.first.y + it.second.y) / 2f } ?: 0.5f
        val shoulderWidth = shoulders?.let {
            val x = it.first.x - it.second.x; val y = it.first.y - it.second.y
            sqrt(x * x + y * y)
        } ?: 0.25f
        val angle = shoulders?.let { atan2(it.second.y - it.first.y, it.second.x - it.first.x) } ?: 0f
        return Pose(centerX, centerY, shoulderWidth.coerceAtLeast(0.08f), angle)
    }

    private fun interpolatePose(frames: List<MotionFrame>, timeUs: Long, durationUs: Long): Pose {
        val target = if (durationUs <= 0L) 0f else timeUs.toFloat() / durationUs
        val ordered = frames.sortedBy { it.timeUs }
        val right = ordered.indexOfFirst { it.timeUs.toFloat() / durationUs.coerceAtLeast(1L) >= target }
        if (right <= 0) return bodyPose(ordered.first())
        if (right < 0) return bodyPose(ordered.last())
        val a = ordered[right - 1]; val b = ordered[right]
        val pa = bodyPose(a); val pb = bodyPose(b)
        val span = (b.timeUs - a.timeUs).coerceAtLeast(1L)
        val t = ((timeUs - a.timeUs).toFloat() / span).coerceIn(0f, 1f)
        return Pose(
            pa.cx + (pb.cx - pa.cx) * t,
            pa.cy + (pb.cy - pa.cy) * t,
            pa.scale + (pb.scale - pa.scale) * t,
            pa.angle + (pb.angle - pa.angle) * t
        )
    }

    private fun fit(source: Bitmap, width: Int, height: Int): Bitmap {
        val scale = min(width.toFloat() / source.width, height.toFloat() / source.height)
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    private fun rgbToYuv(pixels: IntArray, out: java.nio.ByteBuffer, colorFormat: Int) {
        val planar = colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
        val semi = colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
        require(planar || semi) { "Formato de vídeo YUV não suportado pelo codificador: $colorFormat" }
        val ySize = WIDTH * HEIGHT
        val chromaSize = ySize / 4
        val yPlane = ByteArray(ySize)
        val uPlane = ByteArray(chromaSize)
        val vPlane = ByteArray(chromaSize)
        var yIndex = 0; var uvIndex = 0
        for (row in 0 until HEIGHT) for (col in 0 until WIDTH) {
            val c = pixels[row * WIDTH + col]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            yPlane[yIndex++] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255).toByte()
            if (row % 2 == 0 && col % 2 == 0) {
                uPlane[uvIndex] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                vPlane[uvIndex] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                uvIndex++
            }
        }
        out.put(yPlane)
        if (planar) { out.put(uPlane); out.put(vPlane) }
        else for (i in 0 until chromaSize) { out.put(uPlane[i]); out.put(vPlane[i]) }
    }
}
