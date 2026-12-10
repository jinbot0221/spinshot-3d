package kr.lastore.spinshot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/** 파일과 UI의 사진 처리를 분리하여 모든 촬영 원본이 앱 종료 후에도 유지되도록 합니다. */
object PhotoUtils {
    fun createPhotoFile(context: Context, taskId: String): File {
        val folder = File(context.filesDir, "spinshot/$taskId")
        folder.mkdirs()
        return File(folder, "capture_${UUID.randomUUID()}.jpg")
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { stream ->
            val block = ByteArray(65536)
            while (true) {
                val n = stream.read(block)
                if (n < 0) break
                digest.update(block, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 갤러리의 HEIC/PNG 등을 서버가 검증하는 JPEG로 변환합니다. 카메라 JPG는 직접 보관합니다. */
    fun importAsJpeg(context: Context, uri: Uri, target: File) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("이미지를 열 수 없습니다")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth < 200 || bounds.outHeight < 200 ||
            bounds.outWidth.toLong() * bounds.outHeight.toLong() > 40_000_000L) {
            throw IllegalArgumentException("해상도가 너무 작거나 이미지가 너무 큽니다")
        }
        // 큰 이미지는 OOM을 피하도록 적절히 샘플링합니다.
        val options = BitmapFactory.Options().apply {
            inSampleSize = if (maxOf(bounds.outWidth, bounds.outHeight) > 3000) 2 else 1
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IllegalArgumentException("이미지를 해석할 수 없습니다")
        target.parentFile?.mkdirs()
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bitmap.recycle()
    }

    /** 썸네일만 디코딩해 스크롤 목록에서 원본 수십 장의 메모리 폭증을 막습니다. */
    fun thumbnail(path: String, maximum: Int = 320): Bitmap? {
        return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maximum * 2) sample *= 2
        val bitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val exif = ExifInterface(path)
        val rotation = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (rotation == 0f) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(rotation) }, true).also { bitmap.recycle() }
        } catch (_: Exception) { null }
    }
}
