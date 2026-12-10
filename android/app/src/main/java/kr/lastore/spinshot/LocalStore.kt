package kr.lastore.spinshot

import android.content.Context
import androidx.room.ColumnInfo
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
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.IOException
import java.util.UUID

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
    val lastError: String = "",
    @ColumnInfo(defaultValue = "0") val pendingDelete: Boolean = false,
    @ColumnInfo(defaultValue = "0") val serverTracked: Boolean = false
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

    @Query("SELECT * FROM tasks ORDER BY pendingDelete DESC, createdAt")
    suspend fun allTasks(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id=:id LIMIT 1")
    suspend fun task(id: String): TaskEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM tasks WHERE pendingDelete=1)")
    suspend fun hasPendingDeletion(): Boolean

    @Query("SELECT * FROM photos WHERE taskId=:taskId ORDER BY capturedAt,id")
    suspend fun allPhotos(taskId: String): List<PhotoEntity>

    @Query("SELECT COUNT(*) FROM photos WHERE taskId=:taskId AND discarded=0")
    suspend fun countPhotos(taskId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun newTask(item: TaskEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPhoto(item: PhotoEntity)

    @Transaction
    suspend fun newPhoto(item: PhotoEntity): Boolean {
        if (task(item.taskId)?.pendingDelete != false) return false
        insertPhoto(item)
        return true
    }

    @Query("UPDATE tasks SET serverTracked=1 WHERE id=:id AND pendingDelete=0")
    suspend fun markServerTracked(id: String): Int

    @Query("UPDATE tasks SET pendingDelete=1, lastError='', pendingRunKind='', pendingRunId='', pendingCutoff=0 WHERE id=:id AND pendingDelete=0")
    suspend fun requestDeletion(id: String): Int

    @Query("DELETE FROM photos WHERE taskId=:id")
    suspend fun removeTaskPhotos(id: String)

    @Query("DELETE FROM tasks WHERE id=:id AND pendingDelete=1")
    suspend fun removeTask(id: String)

    @Transaction
    suspend fun finishDeletion(id: String) {
        if (task(id)?.pendingDelete != true) return
        removeTaskPhotos(id)
        removeTask(id)
    }

    @Query("UPDATE photos SET uploaded=1 WHERE id=:id")
    suspend fun markUploaded(id: String)

    @Query("UPDATE photos SET discarded=1 WHERE taskId=:taskId AND discarded=0 AND id IN (:ids)")
    suspend fun discardSelected(taskId: String, ids: List<String>): Int

    @Transaction
    suspend fun discardCapturePhotos(taskId: String, ids: List<String>): Int {
        val task = task(taskId) ?: return 0
        if (task.pendingDelete) return 0
        if (task.pendingRunId.isNotBlank()) return -1
        return ids.chunked(900).sumOf { discardSelected(taskId, it) }
    }

    @Query("UPDATE photos SET remoteDeleted=1 WHERE id=:id")
    suspend fun remoteDeleted(id: String)

    @Query("UPDATE tasks SET remoteVersion=:version, lastError='' WHERE id=:id AND pendingDelete=0")
    suspend fun setRemoteVersion(id: String, version: Int)

    @Query("UPDATE tasks SET lastError=:error WHERE id=:id")
    suspend fun setError(id: String, error: String)

    @Query("UPDATE tasks SET pendingRunKind=:kind, pendingRunId=:requestId, pendingCutoff=:cutoff WHERE id=:id AND pendingRunId='' AND pendingDelete=0")
    suspend fun requestRun(id: String, kind: String, requestId: String, cutoff: Long): Int

    @Query("UPDATE tasks SET pendingRunKind='',pendingRunId='',pendingCutoff=0 WHERE id=:id AND pendingRunId=:requestId")
    suspend fun clearRun(id: String, requestId: String)
}

/** Delete the app's own captures only after the confirmed server operation succeeds. */
suspend fun deleteTaskData(context: Context, dao: SpinDao, task: TaskEntity, api: ApiClient?) {
    val id = UUID.fromString(task.id).toString()
    require(id == task.id)
    if (task.serverTracked) {
        requireNotNull(api) { "서버 설정을 확인하면 상품 삭제를 다시 시도합니다" }.deleteTask(id)
    }
    val directory = File(context.filesDir, "spinshot/$id")
    if (!directory.deleteRecursively() && directory.exists()) {
        throw IOException("기기의 촬영 사진을 지우지 못했습니다")
    }
    dao.finishDeletion(id)
}

@Database(entities = [TaskEntity::class, PhotoEntity::class], version = 2, exportSchema = false)
abstract class SpinDatabase : RoomDatabase() {
    abstract fun dao(): SpinDao

    companion object {
        private val migrationToVersion2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN pendingDelete INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN serverTracked INTEGER NOT NULL DEFAULT 0")
                // A legacy task with zero uploaded photos may still have a server registration.
                db.execSQL("UPDATE tasks SET serverTracked=1")
            }
        }

        @Volatile private var instance: SpinDatabase? = null
        fun get(context: Context): SpinDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, SpinDatabase::class.java,
                "spinshot_jobs.db").addMigrations(migrationToVersion2).build().also { instance = it }
        }
    }
}
