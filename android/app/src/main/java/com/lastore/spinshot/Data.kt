package com.lastore.spinshot

import android.content.Context
import androidx.room.*
import androidx.room.Query
import androidx.work.*
import kotlinx.coroutines.flow.Flow
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.http.*
import retrofit2.http.Query as HttpQuery
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

@Entity
data class Product(@PrimaryKey val id: String, val name: String, val barcode: String, val mode: String,
                   val managementNumber: String, val account: String)

@Entity(primaryKeys = ["project", "slot"])
data class Shot(val project: String, val slot: Int, val id: String, val path: String, val quality: String)

@Dao
interface Local {
    @Query("SELECT * FROM Product WHERE account = :account ORDER BY name") fun projects(account: String): Flow<List<Product>>
    @Query("SELECT * FROM Shot WHERE project = :project ORDER BY slot") fun shots(project: String): Flow<List<Shot>>
    @Query("SELECT * FROM Shot WHERE project = :project AND slot = :slot") suspend fun shot(project: String, slot: Int): Shot?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(project: Product)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(shot: Shot)
}

@Database(entities = [Product::class, Shot::class], version = 1, exportSchema = false)
abstract class Drafts : RoomDatabase() {
    abstract fun local(): Local
    companion object {
        private var instance: Drafts? = null
        @Synchronized fun open(context: Context) = instance ?: Room.databaseBuilder(
            context.applicationContext, Drafts::class.java, "spinshot.db"
        ).build().also { instance = it }
    }
}

interface Api {
    @POST("api/login") suspend fun login(@Body body: RequestBody): ResponseBody
    @POST("api/logout") suspend fun logout(): retrofit2.Response<Unit>
    @GET("api/projects") suspend fun projects(): ResponseBody
    @POST("api/projects") suspend fun project(@Body body: RequestBody): ResponseBody
    @PUT("api/projects/{project}/photos/{id}") suspend fun begin(
        @Path("project") project: String, @Path("id") id: String, @Body body: RequestBody
    ): ResponseBody
    @PATCH("api/projects/{project}/photos/{id}") suspend fun chunk(
        @Path("project") project: String, @Path("id") id: String, @HttpQuery("offset") offset: Long, @Body body: RequestBody
    ): ResponseBody
    @POST("api/projects/{project}/jobs") suspend fun generate(@Path("project") project: String, @Body body: RequestBody): ResponseBody
    @GET("api/projects/{project}/jobs") suspend fun jobs(@Path("project") project: String): ResponseBody
    @GET("api/projects/{project}/jobs/{job}/files") suspend fun files(@Path("project") project: String, @Path("job") job: String): ResponseBody
    @GET("api/projects/{project}/jobs/{job}/sources") suspend fun sources(@Path("project") project: String, @Path("job") job: String): ResponseBody
    @GET @Streaming suspend fun file(@Url url: String): ResponseBody
    @PUT("api/projects/{project}/photos/{id}/price-tag") suspend fun tag(
        @Path("project") project: String, @Path("id") id: String, @Body body: RequestBody
    ): retrofit2.Response<Unit>
    @POST("api/projects/{project}/defects") suspend fun defect(
        @Path("project") project: String, @Body body: RequestBody
    ): ResponseBody
    @GET("api/projects/{project}/defects") suspend fun defects(@Path("project") project: String): ResponseBody
}

fun Any.jsonBody() = toString().toRequestBody("application/json".toMediaType())
fun ResponseBody.obj() = JSONObject(use { it.string() })
fun ResponseBody.array(): JSONArray = JSONArray(use { it.string() })
fun JSONArray.strings() = (0 until length()).map { getString(it) }

class Session(context: Context) {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)
    val base: String get() = prefs.getString("base", "")!!
    val user: String get() = prefs.getString("user", "")!!
    val account: String get() = "$base|$user"
    val active: Boolean get() = prefs.contains("cookie") && base.isNotBlank() && user.isNotBlank()
    fun configure(address: String, username: String) {
        val url = address.trim().toHttpUrl()
        require(url.isHttps && url.encodedPath == "/" && url.username.isEmpty() && url.password.isEmpty()
            && url.query == null && url.fragment == null) { "HTTPS 서버 주소를 입력하세요." }
        require(username.isNotBlank())
        prefs.edit().remove("cookie").putString("base", url.toString()).putString("user", username.trim().lowercase()).apply()
    }
    fun clear() { prefs.edit().remove("cookie").apply() }
    fun cookieHeader(): String? {
        val stored = prefs.getString("cookie", null) ?: return null
        return Cookie.parse(base.toHttpUrl(), stored)
            ?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { "${it.name}=${it.value}" }
    }
    fun api(): Api {
        val origin = base.toHttpUrl()
        val accountAtCreation = account
        val client = OkHttpClient.Builder().followRedirects(false).cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (url.host != origin.host || url.port != origin.port || account != accountAtCreation) return
                cookies.firstOrNull { it.name == "spinshot_session" }?.let {
                    prefs.edit().putString("cookie", it.toString()).apply()
                }
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                if (url.host != origin.host || url.port != origin.port || account != accountAtCreation) return emptyList()
                return listOfNotNull(prefs.getString("cookie", null)?.let { Cookie.parse(origin, it) })
                    .filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
            }
        }).build()
        return Retrofit.Builder().baseUrl(origin).client(client).build().create(Api::class.java)
    }
}

fun shotsRequired(mode: String) = when (mode) { "spin24" -> 24; "spin36" -> 36; "mesh" -> 72; else -> 1 }

class Upload(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val session = Session(applicationContext)
        val project = inputData.getString("project") ?: return Result.failure()
        if (!session.active || session.account != inputData.getString("account")) return Result.failure()
        return try {
            val api = session.api()
            val ids = inputData.getStringArray("ids") ?: return Result.failure()
            for (slot in ids.indices) {
                val id = ids[slot]
                val file = File(applicationContext.filesDir, "captures/$id.jpg")
                val state = api.begin(project, id, JSONObject().put("slot", slot)
                    .put("size", file.length()).put("originalName", "$id.jpg").jsonBody()).obj()
                var offset = state.getLong("offset")
                RandomAccessFile(file, "r").use { source ->
                    while (offset < source.length()) {
                        source.seek(offset)
                        val bytes = ByteArray(minOf(1_048_576L, source.length() - offset).toInt())
                        source.readFully(bytes)
                        offset = api.chunk(project, id, offset, bytes.toRequestBody("application/octet-stream".toMediaType()))
                            .obj().getLong("offset")
                    }
                }
                setProgress(workDataOf("count" to slot + 1))
            }
            Result.success()
        } catch (error: HttpException) {
            if (error.code() == 409 || error.code() >= 500) Result.retry() else Result.failure()
        } catch (error: IOException) { Result.retry() }
    }
}
