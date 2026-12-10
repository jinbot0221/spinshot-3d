package kr.lastore.spinshot

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** 1개 상품 실물 당 1개 고유 작업 ID. 같은 모델의 상태 다른 물품은 다른 objectId. */
@Entity(tableName = "tasks", indices = [Index(value = ["objectId"], unique = true)])
data class TaskEntity(
    @PrimaryKey val id: String,
    val objectId: String,
    val name: String,
    val sku: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val remoteVersion: Int = 0,
    val pendingRunKind: String = "",
    val pendingRunId: String = "",
    val pendingCutoff: Long = 0L,
    val lastError: String = ""
)

/** 원본 파일은 앱 전용 저장소에 있으며 DB에는 해당 절대 경로만 기록합니다. */
@Entity(tableName = "photos", indices = [Index(value = ["taskId"])])
data class PhotoEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val kind: String,
    val path: String,
    val sha256: String,
    val capturedAt: Long = System.currentTimeMillis(),
    val uploaded: Boolean = false,
    val discarded: Boolean = false,
    val remoteDeleted: Boolean = false
)

@Dao
interface SpinDao {
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun observeTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM photos WHERE taskId=:taskId AND discarded=0 ORDER BY capturedAt DESC")
    fun observePhotos(taskId: String): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM tasks ORDER BY createdAt")
    suspend fun allTasks(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id=:id LIMIT 1")
    suspend fun task(id: String): TaskEntity?

    @Query("SELECT * FROM photos WHERE taskId=:taskId ORDER BY capturedAt,id")
    suspend fun allPhotos(taskId: String): List<PhotoEntity>

    @Query("SELECT COUNT(*) FROM photos WHERE taskId=:taskId AND discarded=0")
    suspend fun countPhotos(taskId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun newTask(item: TaskEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun newPhoto(item: PhotoEntity)

    @Query("UPDATE photos SET uploaded=1 WHERE id=:id")
    suspend fun markUploaded(id: String)

    /** 사진 교체 시 원본은 삭제하지 않고 사용 제외만 표시합니다(회차 스냅샷 보존). */
    @Query("UPDATE photos SET discarded=1 WHERE id=:id")
    suspend fun discard(id: String)

    @Query("UPDATE photos SET remoteDeleted=1 WHERE id=:id")
    suspend fun remoteDeleted(id: String)

    @Query("UPDATE tasks SET remoteVersion=:version, lastError='' WHERE id=:id")
    suspend fun setRemoteVersion(id: String, version: Int)

    @Query("UPDATE tasks SET lastError=:error WHERE id=:id")
    suspend fun setError(id: String, error: String)

    @Query("UPDATE tasks SET pendingRunKind=:kind, pendingRunId=:requestId, pendingCutoff=:cutoff WHERE id=:id AND pendingRunId=''")
    suspend fun requestRun(id: String, kind: String, requestId: String, cutoff: Long): Int

    @Query("UPDATE tasks SET pendingRunKind='',pendingRunId='',pendingCutoff=0 WHERE id=:id AND pendingRunId=:requestId")
    suspend fun clearRun(id: String, requestId: String)
}

@Database(entities = [TaskEntity::class, PhotoEntity::class], version = 1, exportSchema = false)
abstract class SpinDatabase : RoomDatabase() {
    abstract fun dao(): SpinDao

    companion object {
        @Volatile private var instance: SpinDatabase? = null
        fun get(context: Context): SpinDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, SpinDatabase::class.java,
                "spinshot_jobs.db").build().also { instance = it }
        }
    }
}
