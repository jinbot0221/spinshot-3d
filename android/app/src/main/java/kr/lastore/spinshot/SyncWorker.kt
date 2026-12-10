package kr.lastore.spinshot

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/** 네트워크가 복구되면 서버와 동기화. 전송 성공 여부를 DB에 저장해 중복 재전송을 방지.
 *
 * 처리 순서: 작업 등록 → 미전송 사진 업로드 → 기존 사진 제외 처리 →
 *  사진 집합 버전 확인 → 초안/최종 실행 요청 → 이후 촬영한 사진 업로드.
 * 초안 요청 시점 이전에 찍은 사진만 먼저 올려 고정된 스냅샷으로 생성합니다.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val config = ServerConfig(applicationContext)
        val dao = SpinDatabase.get(applicationContext).dao()
        val api = if (config.ready()) ApiClient(config) else null
        try {
            var retryNeeded = false
            for (snapshot in dao.allTasks()) {
                val task = dao.task(snapshot.id) ?: continue
                try {
                    if (task.pendingDelete) {
                        deleteTaskData(applicationContext, dao, task, api)
                        continue
                    }
                    if (api == null || dao.markServerTracked(task.id) == 0) continue
                    api.createTask(task)
                    val photos = dao.allPhotos(task.id)
                    val pending = task.pendingRunKind.isNotBlank()
                    // 요청 시점 이후 새로 촬영한 원본은 해당 요청에서 제외합니다.
                    val before = photos.filter {
                        !pending || it.capturedAt <= task.pendingCutoff
                    }
                    if (!syncPhotos(api, dao, task.id, before)) continue
                    if (pending) {
                        val actualVersion = api.taskVersion(task.id)
                        dao.setRemoteVersion(task.id, actualVersion)
                        // A response can be lost after the server commits the original snapshot.
                        val accepted = api.runs(task.id).any { it.id == task.pendingRunId }
                        if (!accepted) {
                            if (dao.task(task.id)?.pendingDelete != false) continue
                            api.startRun(task.id, task.pendingRunId, task.pendingRunKind, actualVersion)
                        }
                        dao.clearRun(task.id, task.pendingRunId)
                    }
                    if (syncPhotos(api, dao, task.id, dao.allPhotos(task.id))) {
                        dao.setRemoteVersion(task.id, api.taskVersion(task.id))
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    dao.setError(task.id, (ex.message ?: "서버 통신 오류").take(160))
                    retryNeeded = true
                }
            }
            if (retryNeeded) Result.retry() else Result.success()
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private suspend fun syncPhotos(api: ApiClient, dao: SpinDao, taskId: String, photos: List<PhotoEntity>): Boolean {
        for (photo in photos) {
            if (dao.task(taskId)?.pendingDelete != false) return false
            if (!photo.uploaded && !photo.discarded) {
                api.uploadPhoto(photo)
                dao.markUploaded(photo.id)
            }
            // 서버에서 늦게 도착하는 재전송까지 막고 기기 파일 삭제를 마칩니다.
            if (photo.discarded && !photo.remoteDeleted) {
                api.deletePhoto(photo)
                Files.deleteIfExists(File(photo.path).toPath())
                dao.remoteDeleted(photo.id)
            }
        }
        return dao.task(taskId)?.pendingDelete == false
    }

    companion object {
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("spinshot-upload", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
