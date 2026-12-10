package kr.lastore.spinshot

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** SpinShot3D 직원용 HTTPS REST 클라이언트.
 *  Cloudflare Quick Tunnel 등 HTTPS 주소를 ServerConfig에서 검사합니다.
 *  대용량 원본은 파일 스트리밍 방식으로 업로드하며 메모리에 통째로 올리지 않습니다.
 */
class ApiClient(private val settings: ServerConfig) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    private fun endpoint(path: String) = settings.url().trimEnd('/') + path

    private fun buildRequest(path: String): Request.Builder {
        val token = settings.token()
        require(token.isNotBlank()) { "서버 인증 토큰을 먼저 설정해 주세요" }
        return Request.Builder().url(endpoint(path)).header("Authorization", "Bearer $token")
    }

    private fun readJson(request: Request): JSONObject = http.newCall(request).execute().use { r ->
        val content = r.body?.string().orEmpty()
        if (!r.isSuccessful) throw ServerException(r.code, content)
        JSONObject(content)
    }

    private fun jsonBody(data: JSONObject) = data.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

    fun health(): Boolean {
        val request = Request.Builder().url(endpoint("/health")).get().build()
        return http.newCall(request).execute().use { it.isSuccessful }
    }

    fun verifyCredentials(): Boolean {
        val request = buildRequest("/v1/tasks").get().build()
        return http.newCall(request).execute().use { it.isSuccessful }
    }

    /** 같은 작업 ID를 여러 번 POST해도 서버가 멱등 처리합니다. */
    fun createTask(task: TaskEntity): Int {
        val data = JSONObject().put("id", task.id).put("object_id", task.objectId)
            .put("name", task.name).put("sku", task.sku)
        return readJson(buildRequest("/v1/tasks").post(jsonBody(data)).build()).getInt("version")
    }

    fun deleteTask(taskId: String) {
        try {
            readJson(buildRequest("/v1/tasks/$taskId").delete().build())
        } catch (ex: ServerException) {
            if (ex.code == 405) throw IOException("상품 삭제를 사용하려면 서버를 v1.3.2 이상으로 업데이트해 주세요", ex)
            throw ex
        }
    }

    /** 전송된 사진과 해시가 일치하면 이미 전송됨으로 응답하고 개수를 늘리지 않습니다. */
    fun uploadPhoto(photo: PhotoEntity) {
        val file = File(photo.path)
        if (!file.isFile) throw IOException("원본 사진을 찾지 못했습니다: ${photo.id}")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("photo_id", photo.id)
            .addFormDataPart("kind", photo.kind)
            .addFormDataPart("sha256", photo.sha256)
            .addFormDataPart("image", "${photo.id}.jpg", file.asRequestBody("image/jpeg".toMediaType()))
            .build()
        readJson(buildRequest("/v1/tasks/${photo.taskId}/photos").post(body).build())
    }

    fun deletePhoto(photo: PhotoEntity) {
        try {
            readJson(buildRequest("/v1/tasks/${photo.taskId}/photos/${photo.id}").delete().build())
        } catch (ex: ServerException) {
            if (ex.code != 404 || photo.uploaded) throw ex
        }
    }

    /** 원본 추가/재촬영 후 서버 버전이 오르면 현재 버전으로 생성 요청합니다. */
    fun taskVersion(taskId: String): Int = readJson(buildRequest("/v1/tasks/$taskId").get().build()).getInt("version")

    fun startRun(taskId: String, requestId: String, kind: String, version: Int) {
        val data = JSONObject().put("id", requestId).put("kind", kind).put("source_version", version)
        readJson(buildRequest("/v1/tasks/$taskId/runs").post(jsonBody(data)).build())
    }

    fun deleteRun(taskId: String, runId: String) {
        readJson(buildRequest("/v1/tasks/$taskId/runs/$runId").delete().build())
    }

    fun runs(taskId: String): List<RunInfo> {
        val response = http.newCall(buildRequest("/v1/tasks/$taskId/runs").get().build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("결과 조회 오류 ${r.code}")
            JSONArray(text)
        }
        return (0 until response.length()).map { n ->
            val j = response.getJSONObject(n)
            val files = j.optJSONArray("artifacts") ?: JSONArray()
            RunInfo(j.getString("id"), j.getString("kind"), j.getString("status"),
                j.optString("error"), j.getInt("source_version"),
                (0 until files.length()).map { files.getString(it) })
        }
    }

    /** 서버 다운로드는 다른 폴더의 파일에 접근할 수 없는 인증 경로만 사용합니다. */
    fun download(taskId: String, runId: String, name: String, destination: File): File {
        require(Rules.allowedArtifact(name)) { "지원하지 않는 결과 형식입니다" }
        val request = buildRequest("/v1/tasks/$taskId/runs/$runId/files/$name").get().build()
        destination.parentFile?.mkdirs()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("다운로드 실패 ${r.code}")
            val responseBody = r.body ?: throw IOException("서버 응답이 비어 있습니다")
            val partial = File(destination.absolutePath + ".part")
            try {
                responseBody.byteStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
                if (!partial.renameTo(destination)) {
                    partial.copyTo(destination, overwrite = true)
                    partial.delete()
                }
            } catch (e: Exception) {
                partial.delete()
                throw e
            }
        }
        return destination
    }
}

private class ServerException(val code: Int, content: String) :
    IOException("서버 오류 $code: ${content.take(220)}")

data class RunInfo(
    val id: String, val kind: String, val status: String,
    val error: String, val sourceVersion: Int, val artifacts: List<String>
)
