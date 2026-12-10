package kr.lastore.spinshot

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

internal data class WhitePreview(val frame: Bitmap? = null, val unavailable: Boolean = false)

@Composable
internal fun liveWhitePreview(controller: LifecycleCameraController, enabled: Boolean): WhitePreview {
    val context = LocalContext.current.applicationContext
    var preview by remember(controller, enabled) { mutableStateOf(WhitePreview()) }
    DisposableEffect(controller, enabled) {
        if (!enabled) return@DisposableEffect onDispose { }

        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        var active = true
        val analyzer = WhitePreviewAnalyzer(context) { update ->
            main.execute { if (active) preview = update }
        }
        try {
            controller.setImageAnalysisAnalyzer(executor, analyzer)
            controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
        } catch (error: RuntimeException) {
            Log.w("WhitePreview", "CameraX image analysis unavailable", error)
            controller.clearImageAnalysisAnalyzer()
            preview = WhitePreview(unavailable = true)
        }

        onDispose {
            active = false
            controller.clearImageAnalysisAnalyzer()
            controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            executor.execute(analyzer::close)
            executor.shutdown()
        }
    }
    return preview
}

private class WhitePreviewAnalyzer(
    private val context: Context,
    private val publish: (WhitePreview) -> Unit,
) : ImageAnalysis.Analyzer, AutoCloseable {
    private var nextFrameAt = 0L
    private var failed = false
    private var model: ForegroundModel? = null

    override fun analyze(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (failed || now < nextFrameAt) {
            image.close()
            return
        }
        nextFrameAt = now + 150L
        try {
            // Release the camera buffer before running inference to keep still capture responsive.
            val frame = image.use { cameraBitmap(it) }
            val white = try {
                val engine = model ?: ForegroundModel(context).also { model = it }
                engine.composite(frame)
            } finally {
                frame.recycle()
            }
            publish(WhitePreview(frame = white))
        } catch (error: Exception) {
            fail(error)
        } catch (error: LinkageError) {
            fail(error)
        }
    }

    private fun fail(error: Throwable) {
        failed = true
        Log.w("WhitePreview", "White background inference unavailable", error)
        publish(WhitePreview(unavailable = true))
    }

    private fun cameraBitmap(image: ImageProxy): Bitmap {
        val raw = image.toBitmap()
        val crop = image.cropRect
        val rotation = image.imageInfo.rotationDegrees
        val matrix = Matrix().apply { setRotate(rotation.toFloat()) }
        val visible = Bitmap.createBitmap(raw, crop.left, crop.top, crop.width(), crop.height(), matrix, true)
        if (raw !== visible) raw.recycle()
        return visible
    }

    override fun close() {
        model?.close()
    }
}

private class ForegroundModel(context: Context) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        val model = context.assets.open("u2netp.onnx").use { it.readBytes() }
        environment.createSession(model, options)
    }
    private val inputName = session.inputNames.first()
    private val outputName = session.outputNames.first()
    private val input = ByteBuffer.allocateDirect(3 * PIXELS * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val samples = IntArray(PIXELS)
    private val mask = FloatArray(PIXELS)

    fun composite(frame: Bitmap): Bitmap? {
        val resized = Bitmap.createScaledBitmap(frame, SIZE, SIZE, true)
        resized.getPixels(samples, 0, SIZE, 0, 0, SIZE, SIZE)
        if (resized !== frame) resized.recycle()

        var brightest = 1
        for (color in samples) {
            brightest = maxOf(brightest, (color shr 16) and 255, (color shr 8) and 255, color and 255)
        }
        val scale = 1f / brightest
        for ((i, color) in samples.withIndex()) {
            input.put(i, (((color shr 16) and 255) * scale - 0.485f) / 0.229f)
            input.put(i + PIXELS, (((color shr 8) and 255) * scale - 0.456f) / 0.224f)
            input.put(i + 2 * PIXELS, ((color and 255) * scale - 0.406f) / 0.225f)
        }
        OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { tensor ->
            session.run(mapOf(inputName to tensor), setOf(outputName)).use { result ->
                (result.get(0) as OnnxTensor).floatBuffer.get(mask)
            }
        }

        var low = 1f
        var high = 0f
        for (value in mask) {
            if (!value.isFinite()) return null
            low = minOf(low, value)
            high = maxOf(high, value)
        }
        if (high < 0.25f || high - low < 0.15f) return null
        var subjectPixels = 0
        for ((i, value) in mask.withIndex()) {
            val normalized = (value - low) / (high - low)
            if (normalized >= 0.5f) subjectPixels++
            val opacity = ((normalized - 0.18f) / 0.64f).coerceIn(0f, 1f)
            samples[i] = ((255f * (1f - opacity) + 0.5f).toInt() shl 24) or 0x00ffffff
        }
        if (subjectPixels.toFloat() / PIXELS !in 0.01f..0.94f) return null

        val overlay = Bitmap.createBitmap(samples, SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val result = frame.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(result).drawBitmap(overlay, null, Rect(0, 0, result.width, result.height), Paint(Paint.FILTER_BITMAP_FLAG))
        overlay.recycle()
        return result
    }

    override fun close() = session.close()

    private companion object {
        const val SIZE = 320
        const val PIXELS = SIZE * SIZE
    }
}
