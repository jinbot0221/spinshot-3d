package kr.lastore.spinshot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.min

/**
 * 작은 표준 GLB 2.0 모델의 회전/확대 확인을 위한 OpenGL ES 3.0 기본 뷰어.
 * POSITION·TEXCOORD_0·indices·embedded JPEG/PNG texture를 지원합니다.
 * 스키닝·애니메이션·외부 URI·고급 PBR·노드 변환은 지원하지 않으며,
 * 최종 정확도/색/흠집 검수는 반드시 원본 사진과 비교해야 합니다.
 */
data class MeshData(val points: FloatArray, val triangles: IntArray, val textureData: ByteArray?)

object GlbReader {
    fun load(file: File): List<MeshData> {
        require(file.length() in 32..70_000_000) { "GLB 파일 용량 또는 형식이 올바르지 않습니다" }
        val data = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(data.int == 0x46546C67 && data.int == 2) { "GLB 2.0 형식이 아닙니다" }
        require(data.int == data.capacity()) { "GLB 길이가 올바르지 않습니다" }
        val jsonLength = data.int
        require(jsonLength in 2..4_000_000 && data.int == 0x4e4f534a) { "JSON 청크가 없습니다" }
        val text = ByteArray(jsonLength).also { data.get(it) }
        val spec = JSONObject(String(text, Charsets.UTF_8).trimEnd(' ', '\u0000'))
        val binLength = data.int
        require(binLength >= 0 && data.int == 0x004e4942 && binLength <= data.remaining()) { "BIN 청크가 없습니다" }
        val bin = ByteArray(binLength).also { data.get(it) }
        val binary = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
        val views = spec.getJSONArray("bufferViews")
        val accessors = spec.getJSONArray("accessors")
        val meshDefs = spec.getJSONArray("meshes")
        val result = mutableListOf<MeshData>()
        fun componentBytes(t: Int) = when (t) { 5120, 5121 -> 1; 5122, 5123 -> 2; 5125, 5126 -> 4; else -> error("지원하지 않는 구성요소 타입") }
        fun readAccessor(index: Int, expectedComponents: Int): List<FloatArray> {
            val a = accessors.getJSONObject(index)
            val view = views.getJSONObject(a.getInt("bufferView"))
            val type = a.getString("type")
            val components = when (type) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> error("지원하지 않는 accessor 타입") }
            require(components == expectedComponents) { "GLB 좌표 구조 오류" }
            val itemType = a.getInt("componentType")
            val componentWidth = componentBytes(itemType)
            val stride = view.optInt("byteStride", componentWidth * components)
            val start = view.optInt("byteOffset", 0) + a.optInt("byteOffset", 0)
            val count = a.getInt("count")
            require(count in 1..2_000_000 && stride >= componentWidth * components) { "GLB 길이 제한 초과" }
            require(start >= 0 && start.toLong() + (count.toLong()-1)*stride + components*componentWidth <= bin.size) { "GLB 범위 초과" }
            return (0 until count).map { i ->
                FloatArray(components) { c ->
                    val offset = start + i*stride + c*componentWidth
                    when (itemType) {
                        5126 -> binary.getFloat(offset)
                        5125 -> (binary.getInt(offset).toLong() and 0xffffffffL).toFloat()
                        5123 -> (binary.getShort(offset).toInt() and 0xffff).toFloat()
                        5121 -> (binary.get(offset).toInt() and 0xff).toFloat()
                        else -> error("미지원 숫자 유형")
                    }
                }
            }
        }
        fun embeddedTexture(primitive: JSONObject): ByteArray? = try {
            val material = spec.getJSONArray("materials").getJSONObject(primitive.getInt("material"))
            val texIdx = material.getJSONObject("pbrMetallicRoughness").getJSONObject("baseColorTexture").getInt("index")
            val imageIndex = spec.getJSONArray("textures").getJSONObject(texIdx).getInt("source")
            val img = spec.getJSONArray("images").getJSONObject(imageIndex)
            val bv = views.getJSONObject(img.getInt("bufferView"))
            val offset = bv.optInt("byteOffset", 0)
            val len = bv.getInt("byteLength")
            if (len !in 1..15_000_000 || offset < 0 || offset + len > bin.size) null
            else bin.copyOfRange(offset, offset + len)
        } catch (_: Exception) { null }
        for (m in 0 until meshDefs.length()) {
            val primitives = meshDefs.getJSONObject(m).getJSONArray("primitives")
            for (p in 0 until primitives.length()) {
                val prim = primitives.getJSONObject(p)
                if (prim.optInt("mode", 4) != 4) continue // TRIANGLES만 지원
                val attrs = prim.getJSONObject("attributes")
                val positions = readAccessor(attrs.getInt("POSITION"), 3)
                val tex = if (attrs.has("TEXCOORD_0")) readAccessor(attrs.getInt("TEXCOORD_0"), 2)
                          else List(positions.size) { floatArrayOf(0f, 0f) }
                if (tex.size != positions.size) continue
                val indices = if (prim.has("indices")) readAccessor(prim.getInt("indices"), 1).map { it[0].toInt() }.toIntArray()
                              else IntArray(positions.size) { it }
                if (indices.any { it !in positions.indices } || indices.size % 3 != 0) continue
                val interleaved = FloatArray(positions.size*5)
                for (i in positions.indices) {
                    for (j in 0..2) interleaved[i*5 + j] = positions[i][j]
                    interleaved[i*5 + 3] = tex[i][0]
                    interleaved[i*5 + 4] = tex[i][1]
                }
                result.add(MeshData(interleaved, indices, embeddedTexture(prim)))
            }
        }
        require(result.isNotEmpty()) { "표시할 메시가 없는 GLB입니다" }
        // 정규화는 모델 전체에 같은 scale/center로 적용하여 메시들이 분리되지 않도록 합니다.
        val xs = result.flatMap { it.points.indices.filter { j -> j % 5 == 0 }.map { j -> it.points[j] } }
        val ys = result.flatMap { it.points.indices.filter { j -> j % 5 == 1 }.map { j -> it.points[j] } }
        val zs = result.flatMap { it.points.indices.filter { j -> j % 5 == 2 }.map { j -> it.points[j] } }
        val mx = (xs.max() + xs.min()) / 2f
        val my = (ys.max() + ys.min()) / 2f
        val mz = (zs.max() + zs.min()) / 2f
        val extent = maxOf(xs.max()-xs.min(), ys.max()-ys.min(), zs.max()-zs.min()).coerceAtLeast(0.0001f)
        return result.map { item ->
            val pts = item.points.copyOf()
            for (i in pts.indices step 5) {
                pts[i] = (pts[i]-mx)*1.5f/extent
                pts[i+1] = (pts[i+1]-my)*1.5f/extent
                pts[i+2] = (pts[i+2]-mz)*1.5f/extent
            }
            item.copy(points=pts)
        }
    }
}

/** 사용자 터치 드래그=회전, 두 손가락=확대/축소. UI 스레드에서 OpenGL 직접 호출하지 않습니다. */
class GlbSurface(context: Context, meshes: List<MeshData>) : GLSurfaceView(context) {
    private val drawer = MeshRenderer(meshes)
    private var px = 0f
    private var py = 0f
    private var pinch = 0f
    init {
        setEGLContextClientVersion(3)
        setRenderer(drawer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { px = event.x; py = event.y; return true }
            MotionEvent.ACTION_POINTER_DOWN -> { pinch = if (event.pointerCount > 1) {
                val dx = event.getX(0)-event.getX(1); val dy = event.getY(0)-event.getY(1)
                kotlin.math.sqrt(dx*dx+dy*dy)
            } else 0f; return true }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) {
                    val dx = event.getX(0)-event.getX(1); val dy = event.getY(0)-event.getY(1)
                    val next = kotlin.math.sqrt(dx*dx+dy*dy)
                    if (pinch > 0f) drawer.zoom = (drawer.zoom * next/pinch).coerceIn(0.55f, 3f)
                    pinch = next
                } else {
                    drawer.yaw += (event.x-px)*0.4f
                    drawer.pitch = (drawer.pitch+(event.y-py)*0.4f).coerceIn(-80f, 80f)
                    px = event.x; py = event.y
                }
                requestRender()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { pinch = 0f; return true }
        }
        return true
    }
    fun reset() { drawer.yaw = 28f; drawer.pitch = -10f; drawer.zoom = 1f; requestRender() }
}

private class MeshRenderer(private val meshes: List<MeshData>) : GLSurfaceView.Renderer {
    @Volatile var yaw = 25f
    @Volatile var pitch = -10f
    @Volatile var zoom = 1f
    private var program = 0
    private var mvpLoc = 0
    private var textureLoc = 0
    private var hasTextureLoc = 0
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val temp = FloatArray(16)
    private val mvp = FloatArray(16)
    private data class Gpu(val vertexBuffer: Int, val indexBuffer: Int, val size: Int, val texture: Int, val textured: Boolean)
    private val gpu = mutableListOf<Gpu>()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glClearColor(0.97f, 0.97f, 0.98f, 1f)
        val vertex = """#version 300 es
            layout(location=0) in vec3 aPosition;
            layout(location=1) in vec2 aUV;
            uniform mat4 uMVP;
            out vec2 vUV;
            void main(){gl_Position=uMVP*vec4(aPosition,1.0);vUV=aUV;}
        """.trimIndent()
        val fragment = """#version 300 es
            precision mediump float;
            in vec2 vUV;
            uniform sampler2D uTex;
            uniform int uHasTex;
            out vec4 outputColor;
            void main(){outputColor = uHasTex==1 ? texture(uTex,vUV) : vec4(0.77,0.78,0.80,1.0);}
        """.trimIndent()
        fun shader(type: Int, source: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, source)
            GLES30.glCompileShader(s)
            return s
        }
        program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, shader(GLES30.GL_VERTEX_SHADER, vertex))
        GLES30.glAttachShader(program, shader(GLES30.GL_FRAGMENT_SHADER, fragment))
        GLES30.glLinkProgram(program)
        mvpLoc = GLES30.glGetUniformLocation(program, "uMVP")
        textureLoc = GLES30.glGetUniformLocation(program, "uTex")
        hasTextureLoc = GLES30.glGetUniformLocation(program, "uHasTex")
        for (mesh in meshes) {
            val ids = IntArray(2)
            GLES30.glGenBuffers(2, ids, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0])
            val verts = ByteBuffer.allocateDirect(mesh.points.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(mesh.points); position(0) }
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.points.size*4, verts, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[1])
            val index = ByteBuffer.allocateDirect(mesh.triangles.size*4).order(ByteOrder.nativeOrder()).asIntBuffer().apply { put(mesh.triangles); position(0) }
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.triangles.size*4, index, GLES30.GL_STATIC_DRAW)
            val texIds = IntArray(1)
            GLES30.glGenTextures(1, texIds, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texIds[0])
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            val bmp = mesh.textureData?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            if (bmp != null) {
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()
            } else {
                val white = ByteBuffer.allocateDirect(4).put(byteArrayOf(-1, -1, -1, -1)).apply { position(0) }
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, 1,1,0,GLES30.GL_RGBA,GLES30.GL_UNSIGNED_BYTE,white)
            }
            gpu.add(Gpu(ids[0], ids[1], mesh.triangles.size, texIds[0], bmp != null))
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        Matrix.perspectiveM(projection, 0, 45f, width.toFloat()/height.coerceAtLeast(1), 0.1f, 100f)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(program)
        Matrix.setLookAtM(view, 0, 0f, 0f, 3.5f/zoom, 0f,0f,0f, 0f,1f,0f)
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, pitch, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, yaw, 0f, 1f, 0f)
        Matrix.multiplyMM(temp, 0, view,0,model,0)
        Matrix.multiplyMM(mvp, 0, projection,0,temp,0)
        GLES30.glUniformMatrix4fv(mvpLoc, 1, false, mvp, 0)
        GLES30.glUniform1i(textureLoc, 0)
        for (item in gpu) {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, item.vertexBuffer)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, item.indexBuffer)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0,3,GLES30.GL_FLOAT,false,20,0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1,2,GLES30.GL_FLOAT,false,20,12)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D,item.texture)
            GLES30.glUniform1i(hasTextureLoc, if(item.textured) 1 else 0)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES,item.size,GLES30.GL_UNSIGNED_INT,0)
        }
    }
}
