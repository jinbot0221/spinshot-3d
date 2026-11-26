package com.lastore.spinshot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import java.io.File

@Composable
fun CameraPreview(overlay: Shot?, onError: (String) -> Unit, onReady: (ImageCapture?) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    val handler by rememberUpdatedState(onError)
    val ready by rememberUpdatedState(onReady)
    DisposableEffect(owner, view) {
        val future = ProcessCameraProvider.getInstance(context)
        var disposed = false
        var provider: ProcessCameraProvider? = null
        val capture = ImageCapture.Builder().build()
        val preview = Preview.Builder().build().apply { setSurfaceProvider(view.surfaceProvider) }
        future.addListener({
            if (!disposed) {
                try {
                    provider = future.get()
                    provider!!.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                    ready(capture)
                } catch (error: Exception) { handler("카메라를 시작할 수 없습니다.") }
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            provider?.unbind(preview, capture)
            ready(null)
        }
    }
    Box(Modifier.fillMaxWidth().height(310.dp)) {
        AndroidView(factory = { view }, modifier = Modifier.matchParentSize())
        val bitmap = shotPreview(overlay)
        if (bitmap != null) Image(bitmap.asImageBitmap(), "이전 촬영 오버레이", Modifier.matchParentSize(), alpha = .29f)
        Canvas(Modifier.matchParentSize()) {
            drawRect(Color(0xFFF36B21), topLeft = androidx.compose.ui.geometry.Offset(size.width * .15f, size.height * .12f),
                size = androidx.compose.ui.geometry.Size(size.width * .7f, size.height * .76f), style = Stroke(3f))
            drawLine(Color.White, androidx.compose.ui.geometry.Offset(size.width / 2, size.height * .8f),
                androidx.compose.ui.geometry.Offset(size.width / 2, size.height * .9f), strokeWidth = 3f)
        }
    }
}

@Composable
fun shotPreview(shot: Shot?): Bitmap? {
    val state = produceState<Bitmap?>(null, shot?.path) {
        value = withContext(Dispatchers.IO) {
            shot?.let {
                val bitmap = BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 4 })
                    ?: return@let null
                val exif = runCatching { ExifInterface(it.path) }.getOrNull()
                val matrix = Matrix().apply {
                    if (exif?.isFlipped == true) postScale(-1f, 1f)
                    postRotate((exif?.rotationDegrees ?: 0).toFloat())
                }
                if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                    .also { bitmap.recycle() }
            }
        }
    }
    return state.value
}

suspend fun takePhoto(context: Context, capture: ImageCapture, file: File) = suspendCoroutine<Unit> { callback ->
    capture.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) = callback.resume(Unit)
            override fun onError(error: ImageCaptureException) = callback.resumeWithException(error)
        })
}

fun quality(file: File): String {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "이미지 파일을 읽을 수 없습니다." }
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
        inSampleSize = maxOf(1, maxOf(bounds.outHeight, bounds.outWidth) / 128)
    })
    var sum = 0L
    var gradient = 0L
    var count = 0
    fun light(pixel: Int) = (android.graphics.Color.red(pixel) * 3 + android.graphics.Color.green(pixel) * 6 +
        android.graphics.Color.blue(pixel)) / 10
    for (y in 1 until bitmap.height) for (x in 1 until bitmap.width) {
        val level = light(bitmap.getPixel(x, y))
        sum += level
        gradient += kotlin.math.abs(level - light(bitmap.getPixel(x - 1, y)))
        count++
    }
    bitmap.recycle()
    if (count == 0 || minOf(bounds.outWidth, bounds.outHeight) < 720) return "해상도가 낮습니다."
    return when {
        sum / count < 45 -> "사진이 어둡습니다."
        sum / count > 246 -> "사진이 너무 밝습니다."
        gradient / count < 2 -> "흔들림 또는 초점 이상을 확인하세요."
        else -> "기본 품질 검사 통과"
    }
}

fun orientedSize(file: File): Pair<Int, Int> {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val rotation = runCatching { ExifInterface(file).rotationDegrees }.getOrDefault(0)
    return if (rotation % 180 == 0) bounds.outWidth to bounds.outHeight else bounds.outHeight to bounds.outWidth
}
