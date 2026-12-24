package com.siercorp.animate.motion

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.siercorp.animate.motion.MotionVideoRenderer
import com.siercorp.animate.motion.ReferenceMotionAnalyzer
import java.io.File

object MotionTransferWorkflow {
    fun generate(context: Context, photo: Uri, referenceVideo: Uri, onProgress: (Int) -> Unit): Uri {
        val sequence = ReferenceMotionAnalyzer().use { it.analyze(context, referenceVideo, 48) }
        require(sequence.detectedFrames >= 2) { "Não foram encontrados movimentos corporais suficientes no vídeo." }
        val output = File(context.cacheDir, "sier_animate_" + System.currentTimeMillis() + ".mp4")
        try {
            MotionVideoRenderer.render(context, photo, sequence, output, onProgress)
            val name = "SIER_ANIMATE_" + System.currentTimeMillis() + ".mp4"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/SIER ANIMATE")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                } else {
                    val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "SIER ANIMATE")
                    folder.mkdirs()
                    put(MediaStore.MediaColumns.DATA, File(folder, name).absolutePath)
                }
            }
            val target = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Não foi possível salvar o MP4 na galeria.")
            try {
                context.contentResolver.openOutputStream(target).use { stream ->
                    if (stream == null) error("Não foi possível gravar o MP4.")
                    output.inputStream().use { source -> source.copyTo(stream) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    context.contentResolver.update(target, done, null, null)
                }
            } catch (e: Exception) {
                context.contentResolver.delete(target, null, null)
                throw e
            }
            onProgress(100)
            return target
        } finally {
            output.delete()
        }
    }
}
