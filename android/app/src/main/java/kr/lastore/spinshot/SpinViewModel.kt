package kr.lastore.spinshot

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

data class GenerationRequest(val taskId: String, val kind: String, val runId: String)
data class ModelPreview(val runId: String, val path: String, val isDraft: Boolean)

/** A01~A06 화면을 관장하는 ViewModel. UI에서 DB·네트워크를 직접 호출하지 않습니다. */
class SpinViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = SpinDatabase.get(app).dao()
    private val server = ServerConfig(app)
    private val api = ApiClient(server)

    val tasks = dao.observeTasks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(3000), emptyList())
    val photos = MutableStateFlow<List<PhotoEntity>>(emptyList())
    val runs = MutableStateFlow<List<RunInfo>>(emptyList())
    val awaitingRun = MutableStateFlow<GenerationRequest?>(null)
    val selectedRunId = MutableStateFlow("")
    val deletingRunId = MutableStateFlow<String?>(null)
    val selectedTaskId = MutableStateFlow("")
    val page = MutableStateFlow("A01")
    val message = MutableStateFlow("")
    val loading = MutableStateFlow(false)
    val modelPreview = MutableStateFlow<ModelPreview?>(null)
    private var observer: Job? = null
    private var runRefresh: Job? = null
    private var runsRevision = 0

    init {
        viewModelScope.launch {
            if (dao.hasPendingDeletion()) SyncWorker.enqueue(getApplication())
        }
    }

    fun message(value: String) { message.value = value }
    fun show(id: String) { page.value = id }
    fun back() { page.value = "A01" }

    fun openTask(taskId: String) {
        selectedTaskId.value = taskId
        runRefresh?.cancel()
        observer?.cancel()
        photos.value = emptyList()
        observer = viewModelScope.launch {
            dao.observePhotos(taskId).collectLatest { photos.value = it }
        }
        modelPreview.value = null
        runs.value = emptyList()
        selectedRunId.value = ""
        runsRevision++
        show("A03")
        refreshRuns()
    }

    fun createTask(name: String, objectId: String, sku: String) {
        Rules.taskError(name.trim(), objectId.trim())?.let { message(it); return }
        viewModelScope.launch {
            try {
                val task = TaskEntity(UUID.randomUUID().toString(), objectId.trim(), name.trim(), sku.trim())
                withContext(Dispatchers.IO) { dao.newTask(task) }
                openTask(task.id)
                SyncWorker.enqueue(getApplication())
                message("새 작업을 기기에 저장했습니다. 서버 없이도 촬영할 수 있어요.")
            } catch (ex: Exception) { message("상품 생성 실패: ${ex.message}") }
        }
    }

    /** CameraX가 원본 JPEG를 디스크에 완성한 후에만 DB에 기록합니다. */
    fun addCameraPhoto(taskId: String, file: File, kind: String, onStored: (Boolean) -> Unit = {}) {
        if (taskId.isBlank() || kind !in Rules.photoKinds) {
            onStored(false)
            return
        }
        viewModelScope.launch {
            var stored = false
            try {
                val entity = withContext(Dispatchers.IO) {
                    if (!file.exists() || file.length() < 100) throw IllegalArgumentException("사진 파일이 비어 있습니다")
                    PhotoEntity(UUID.randomUUID().toString(), taskId, kind, file.absolutePath, PhotoUtils.sha256(file))
                }
                if (!dao.newPhoto(entity)) {
                    withContext(Dispatchers.IO) { file.delete() }
                    return@launch
                }
                stored = true
                SyncWorker.enqueue(getApplication())
                message("촬영 사진이 기기에 저장됐습니다")
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                message("사진 보관 실패: ${ex.message}")
            } finally {
                onStored(stored)
            }
        }
    }

    /** 사진 가져오기도 원본 JPEG로 변환해 앱 전용 저장 공간에 복사합니다. */
    fun addGalleryPhoto(taskId: String, uri: Uri, kind: String) {
        if (taskId.isBlank()) return
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    PhotoUtils.createPhotoFile(getApplication(), taskId).also {
                        PhotoUtils.importAsJpeg(getApplication(), uri, it)
                    }
                }
                addCameraPhoto(taskId, file, kind)
            } catch (ex: Exception) { message("이미지 가져오기 실패: ${ex.message}") }
        }
    }

    fun retakeLast() {
        val photo = photos.value.firstOrNull() ?: return
        deleteCapturePhotos(photo.taskId, listOf(photo.id))
    }

    fun deleteCapturePhotos(taskId: String, photoIds: List<String>) {
        viewModelScope.launch {
            val removed = dao.discardCapturePhotos(taskId, photoIds)
            if (removed < 0) {
                message("3D 생성 요청이 서버에 접수된 뒤 촬영 사진을 삭제할 수 있습니다")
            } else if (removed > 0) {
                SyncWorker.enqueue(getApplication())
                val selected = photoIds.toSet()
                val files = dao.allPhotos(taskId).filter { it.discarded && it.id in selected }
                withContext(Dispatchers.IO) { files.forEach { File(it.path).delete() } }
                message("촬영 목록에서 사진 ${removed}장을 삭제했습니다")
            }
        }
    }

    /** 촬영 중 초안을 요청할 때 그 순간의 타임스탬프를 저장합니다.
     * 앱 종료 또는 오프라인에서도 요청은 DB에 남아 재연결 후 처리됩니다.
     */
    fun request(kind: String) {
        val id = selectedTaskId.value
        if (id.isBlank()) return
        viewModelScope.launch {
            if (runs.value.any { it.kind == kind && Rules.isGenerating(it.status) }) return@launch
            val shotCount = dao.countPhotos(id)
            val required = if (kind == "draft") Rules.DRAFT_SUGGESTION else Rules.FINAL_SUGGESTION
            if (shotCount < required) {
                message("$kind 요청은 최소 ${required}장 촬영 후 가능합니다 (현재 $shotCount 장)")
                return@launch
            }
            val runId = UUID.randomUUID().toString()
            val queued = dao.requestRun(id, kind, runId, System.currentTimeMillis())
            if (queued == 0) {
                message("전송 대기 중인 요청이 있습니다. 서버에 전송된 후 다시 요청해 주세요.")
                return@launch
            }
            SyncWorker.enqueue(getApplication())
            if (selectedTaskId.value == id) {
                awaitingRun.value = GenerationRequest(id, kind, runId)
                if (kind == "final") selectedRunId.value = ""
                show(if (kind == "draft") "A03_DRAFT" else "A04")
                message("요청을 기기에 저장했습니다. 네트워크 연결 시 서버에 전송됩니다.")
            }
        }
    }

    fun refreshRuns() {
        val id = selectedTaskId.value
        if (id.isBlank() || runRefresh?.isActive == true || !server.ready()) return
        val revision = runsRevision
        val waiting = awaitingRun.value?.takeIf { it.taskId == id }
        runRefresh = viewModelScope.launch {
            try {
                val wasPending = waiting != null && dao.task(id)?.pendingRunId == waiting.runId
                val current = withContext(Dispatchers.IO) { api.runs(id) }
                if (selectedTaskId.value == id && revision == runsRevision) {
                    runs.value = current
                    if (waiting != null && awaitingRun.value == waiting &&
                        (!wasPending || current.any { it.id == waiting.runId })) {
                        awaitingRun.value = null
                    }
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) { /* 오프라인에도 촬영 화면 유지 */ }
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            try {
                if (dao.requestDeletion(taskId) == 0) return@launch
                val task = dao.task(taskId) ?: return@launch
                SyncWorker.enqueue(getApplication())
                if (selectedTaskId.value == taskId) {
                    runRefresh?.cancel()
                    observer?.cancel()
                    selectedTaskId.value = ""
                    selectedRunId.value = ""
                    modelPreview.value = null
                    if (awaitingRun.value?.taskId == taskId) awaitingRun.value = null
                    runs.value = emptyList()
                    photos.value = emptyList()
                    back()
                }
                withContext(Dispatchers.IO) {
                    deleteTaskData(getApplication(), dao, task, api.takeIf { server.ready() })
                }
                message("상품 작업을 삭제했습니다")
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                val detail = (ex.message ?: "서버 연결을 확인해 주세요").take(160)
                dao.setError(taskId, detail)
                message("상품 삭제 대기 중 · $detail")
            }
        }
    }

    fun deleteRun(run: RunInfo) {
        val taskId = selectedTaskId.value
        if (taskId.isBlank() || deletingRunId.value != null) return
        deletingRunId.value = run.id
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { api.deleteRun(taskId, run.id) }
                if (selectedTaskId.value == taskId) {
                    runsRevision++
                    runs.value = runs.value.filterNot { it.id == run.id }
                    if (selectedRunId.value == run.id) selectedRunId.value = ""
                    if (modelPreview.value?.runId == run.id) modelPreview.value = null
                    message("서버 결과를 삭제했습니다")
                    refreshRuns()
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                if (selectedTaskId.value == taskId) {
                    runsRevision++
                    message("결과 삭제 실패: ${ex.message}")
                    refreshRuns()
                }
            } finally {
                deletingRunId.value = null
            }
        }
    }

    fun sync() {
        SyncWorker.enqueue(getApplication())
        message("동기화 작업을 요청했습니다")
    }

    fun settingUrl() = server.url()
    fun hasSavedToken() = server.token().isNotBlank()

    fun saveSettings(url: String, tokenInput: String) {
        try {
            server.saveUrl(url)
            if (tokenInput.isNotBlank()) server.saveToken(tokenInput.trim())
            message("서버 설정을 저장했습니다")
            sync()
        } catch (ex: Exception) { message(ex.message ?: "설정 저장 실패") }
    }

    fun testConnection() {
        viewModelScope.launch {
            loading.value = true
            try {
                val result = withContext(Dispatchers.IO) { api.health() && api.verifyCredentials() }
                message(if (result) "HTTPS 서버 및 직원 인증 확인 완료" else "연결 또는 인증 실패")
            } catch (ex: Exception) { message("연결 오류: ${ex.message}") }
            finally { loading.value = false }
        }
    }

    suspend fun loadResultJpg(taskId: String, run: RunInfo, name: String): Bitmap = withContext(Dispatchers.IO) {
        require(name.endsWith(".jpg") && name in run.artifacts)
        val file = File.createTempFile("result-", ".jpg", getApplication<Application>().cacheDir)
        try {
            api.download(taskId, run.id, name, file)
            PhotoUtils.thumbnail(file.absolutePath, maximum = 500) ?: throw IOException("상품 사진을 읽을 수 없습니다")
        } finally {
            file.delete()
        }
    }

    fun returnFromModel() {
        show(if (modelPreview.value?.isDraft == true) "A03_DRAFT" else "A05")
        modelPreview.value = null
    }

    /** GLB는 인증 다운로드 후 앱 cache 폴더에 저장하고 Native 뷰어로 표시합니다. */
    fun previewModel(run: RunInfo, filename: String) {
        val id = selectedTaskId.value
        val origin = page.value
        viewModelScope.launch {
            loading.value = true
            try {
                val result = withContext(Dispatchers.IO) {
                    api.download(id, run.id, filename, File(getApplication<Application>().cacheDir,
                        "models/${run.id}/$filename"))
                }
                if (selectedTaskId.value == id && page.value == origin && deletingRunId.value != run.id &&
                    runs.value.any { it.id == run.id && it.status in setOf("ready", "partial") }) {
                    modelPreview.value = ModelPreview(run.id, result.absolutePath, isDraft = run.kind == "draft")
                    show("A05_MODEL")
                }
            } catch (ex: Exception) { message("GLB 열기 실패: ${ex.message}") }
            finally { loading.value = false }
        }
    }

    /** 사용자 다운로드 폴더로 개별 형식 저장. 서버에 없는 결과는 목록에 표시하지 않습니다. */
    fun saveArtifact(run: RunInfo, fileName: String) {
        if (!Rules.allowedArtifact(fileName) || fileName !in run.artifacts) {
            message("승인된 파일이 아닙니다")
            return
        }
        val taskId = selectedTaskId.value
        viewModelScope.launch {
            loading.value = true
            try {
                val path = withContext(Dispatchers.IO) {
                    api.download(taskId, run.id, fileName,
                        File(getApplication<Application>().cacheDir, "downloads/${run.id}/$fileName"))
                }
                withContext(Dispatchers.IO) {
                    val mime = when {
                        fileName.endsWith(".glb") -> "model/gltf-binary"
                        fileName.endsWith(".gif") -> "image/gif"
                        else -> "image/jpeg"
                    }
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SpinShot3D")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = getApplication<Application>().contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("다운로드 저장소를 열 수 없습니다")
                    try {
                        resolver.openOutputStream(uri)?.use { output -> path.inputStream().use { it.copyTo(output) } }
                            ?: throw IllegalStateException("다운로드 파일을 쓸 수 없습니다")
                        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                    } catch (ex: Exception) {
                        resolver.delete(uri, null, null)
                        throw ex
                    }
                }
                message("다운로드/SpinShot3D/$fileName 저장 완료")
            } catch (ex: Exception) { message("파일 저장 실패: ${ex.message}") }
            finally { loading.value = false }
        }
    }
}
