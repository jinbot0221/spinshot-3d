package com.lastore.spinshot

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.work.*
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import retrofit2.HttpException
import java.io.IOException
import org.json.JSONObject
import java.io.File
import java.util.UUID

private val orange = Color(0xFFF36B21)
private val ink = Color(0xFF17191B)
private val paper = Color(0xFFF5F6F8)
private val modes = linkedMapOf("quick" to "간편 촬영", "spin24" to "360° · 24장",
    "spin36" to "360° · 36장", "mesh" to "실제 3D · 3개 높이")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = orange, onPrimary = ink, background = paper, onBackground = ink)) {
                Spinshot()
            }
        }
    }
}

private fun JSONObject.product(account: String) = Product(getString("id"), getString("name"), getString("barcode"),
    getString("mode"), getString("managementNumber"), account)
private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Spinshot() {
    val context = LocalContext.current
    val session = remember { Session(context) }
    val local = remember { Drafts.open(context).local() }
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf(session.active) }
    var tab by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Product?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(session.base) }
    var user by remember { mutableStateOf(session.user) }
    var password by remember { mutableStateOf("") }
    val projects by remember(signedIn) { local.projects(session.account) }.collectAsState(emptyList())
    val preferences = remember { context.getSharedPreferences("navigation", Context.MODE_PRIVATE) }
    fun select(product: Product) {
        selected = product
        preferences.edit().putString(session.account, product.id).apply()
    }
    LaunchedEffect(projects, signedIn) {
        if (signedIn && selected == null) {
            val id = preferences.getString(session.account, null)
            projects.firstOrNull { it.id == id }?.let { selected = it }
        }
    }
    fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { message = ""; block() }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { message = error.localizedMessage ?: "작업에 실패했습니다." }
            finally { busy = false }
        }
    }
    suspend fun refresh() {
        session.api().projects().array().objects().forEach { local.save(it.product(session.account)) }
    }
    LaunchedEffect(signedIn) {
        if (signedIn) action { refresh() }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text("라스토어  /  상품 촬영") }, colors = TopAppBarDefaults.topAppBarColors(
            containerColor = ink, titleContentColor = Color.White)) },
        bottomBar = {
            if (signedIn) NavigationBar(containerColor = Color.White) {
                listOf("홈", "프로젝트", "촬영", "작업내역", "설정").forEachIndexed { index, label ->
                    NavigationBarItem(selected = tab == index, onClick = { tab = index },
                        icon = {
                            if (index == 2) {
                                Box(Modifier.size(34.dp).background(orange, CircleShape), contentAlignment = Alignment.Center) {
                                    Canvas(Modifier.size(17.dp)) {
                                        drawRoundRect(ink, topLeft = Offset(0f, size.height * .2f),
                                            size = Size(size.width, size.height * .66f),
                                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                                            style = Stroke(1.5.dp.toPx()))
                                        drawCircle(ink, size.width * .16f, Offset(size.width / 2, size.height * .53f),
                                            style = Stroke(1.5.dp.toPx()))
                                    }
                                }
                            } else Text(listOf("⌂", "▤", "", "◷", "⚙")[index], color = ink)
                        },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = if (index == 2) Color.Transparent else paper),
                        label = { Text(label, maxLines = 1) })
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotEmpty()) Text(message, color = ink)
            if (!signedIn) {
                Text("직원 로그인", style = MaterialTheme.typography.headlineMedium)
                OutlinedTextField(address, { address = it }, label = { Text("HTTPS 서버 주소") }, singleLine = true)
                OutlinedTextField(user, { user = it }, label = { Text("직원 계정") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("비밀번호") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                Button(enabled = !busy, onClick = { action {
                    session.configure(address, user)
                    session.api().login(JSONObject().put("username", user.trim()).put("password", password).jsonBody()).close()
                    password = ""
                    signedIn = true
                    tab = 0
                    refresh()
                } }) { Text("서버 연결 및 로그인") }
            } else when (tab) {
                0 -> {
                    Text("촬영 작업", style = MaterialTheme.typography.headlineMedium)
                    Text(selected?.let { "${it.name} · ${it.managementNumber}" } ?: "프로젝트를 선택해 촬영을 시작하세요.")
                    Button(onClick = { tab = if (selected == null) 1 else 2 }) { Text("촬영 시작") }
                    OutlinedButton(onClick = { tab = 3 }) { Text("작업내역 보기") }
                }
                1 -> ProjectForm(projects, selected, select = { select(it); tab = 2 }, refresh = { action { refresh() } },
                    create = { name, barcode, mode -> action {
                        val product = session.api().project(JSONObject().put("name", name).put("barcode", barcode)
                            .put("mode", mode).jsonBody()).obj().product(session.account)
                        local.save(product)
                        select(product)
                        tab = 2
                    } }, error = { message = it })
                2 -> selected?.let { project -> key(project.id) {
                    Capture(project, local, session, ::action) { message = it }
                } } ?: Text("프로젝트 메뉴에서 상품을 선택하세요.")
                3 -> selected?.let { project -> key(project.id) {
                    Jobs(project, session, ::action)
                } } ?: Text("프로젝트 메뉴에서 상품을 선택하세요.")
                4 -> {
                    Text("서버 및 계정", style = MaterialTheme.typography.headlineMedium)
                    Text(session.base)
                    Text(session.user)
                    OutlinedButton(onClick = { action {
                        try { session.api().logout() }
                        finally { session.clear(); selected = null; signedIn = false }
                    } }) { Text("로그아웃") }
                }
            }
        }
    }
}

@Composable
private fun ProjectForm(projects: List<Product>, active: Product?, select: (Product) -> Unit,
                        refresh: () -> Unit, create: (String, String, String) -> Unit, error: (String) -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var barcode by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("quick") }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val scanner = BarcodeScanning.getClient()
                scanner.process(InputImage.fromFilePath(context, uri)).addOnSuccessListener { codes ->
                    codes.firstOrNull()?.rawValue?.let { barcode = it } ?: error("바코드를 찾을 수 없습니다.")
                }.addOnFailureListener { error("바코드 인식에 실패했습니다.") }.addOnCompleteListener { scanner.close() }
            } catch (_: Exception) { error("바코드 이미지를 읽지 못했습니다.") }
        }
    }
    val barcodeCamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { photo ->
        if (photo != null) {
            val scanner = BarcodeScanning.getClient()
            scanner.process(InputImage.fromBitmap(photo, 0)).addOnSuccessListener { codes ->
                codes.firstOrNull()?.rawValue?.let { barcode = it } ?: error("바코드를 찾을 수 없습니다.")
            }.addOnFailureListener { error("바코드 인식에 실패했습니다.") }.addOnCompleteListener { scanner.close() }
        }
    }
    val barcodePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) barcodeCamera.launch(null) }
    Text("상품 프로젝트", style = MaterialTheme.typography.headlineMedium)
    OutlinedButton(onClick = refresh) { Text("서버 목록 새로고침") }
    projects.forEach { item ->
        Card(Modifier.fillMaxWidth().clickable { select(item) }) {
            ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text(item.managementNumber) },
                trailingContent = { Text(if (item == active) "선택됨" else modes[item.mode] ?: item.mode) })
        }
    }
    Text("새 프로젝트", style = MaterialTheme.typography.titleLarge)
    OutlinedTextField(name, { name = it }, label = { Text("상품명") }, singleLine = true)
    OutlinedTextField(barcode, { barcode = it }, label = { Text("바코드") }, singleLine = true)
    OutlinedButton(onClick = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            barcodeCamera.launch(null)
        else barcodePermission.launch(Manifest.permission.CAMERA)
    }) { Text("카메라로 바코드 인식") }
    OutlinedButton(onClick = { importer.launch("image/*") }) { Text("갤러리에서 바코드 인식") }
    modes.forEach { (value, label) ->
        Row(Modifier.fillMaxWidth().clickable { mode = value }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            RadioButton(selected = mode == value, onClick = { mode = value }); Text(label)
        }
    }
    Button(enabled = name.isNotBlank(), onClick = { create(name, barcode, mode) }) { Text("관리번호 발급 및 만들기") }
}

@Composable
private fun Capture(project: Product, local: Local, session: Session,
                    action: (suspend () -> Unit) -> Unit, info: (String) -> Unit) {
    val context = LocalContext.current
    val shots by remember { local.shots(project.id) }.collectAsState(emptyList())
    val total = shotsRequired(project.mode)
    var override by remember { mutableStateOf<Int?>(null) }
    val slot = override ?: (0 until total).firstOrNull { candidate -> shots.none { it.slot == candidate } } ?: (total - 1)
    var permission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
        == PackageManager.PERMISSION_GRANTED) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var overlay by remember { mutableStateOf(true) }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }

    suspend fun save(writer: suspend (File) -> Unit) {
        val id = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "captures").apply { mkdirs() }
        val temporary = File(dir, "$id.part")
        val target = File(dir, "$id.jpg")
        try {
            writer(temporary)
            val result = withContext(Dispatchers.IO) { quality(temporary) }
            check(temporary.renameTo(target))
            local.save(Shot(project.id, slot, id, target.path, result))
            override = null
            info(result)
        } finally { temporary.delete() }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) action { save { file -> withContext(Dispatchers.IO) {
            val source = context.contentResolver.openInputStream(uri) ?: error("이미지를 열 수 없습니다.")
            source.use { input -> file.outputStream().use { output ->
                val buffer = ByteArray(65536)
                var length = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    length += count
                    require(length <= 30_000_000) { "이미지는 30 MB 이하여야 합니다." }
                    output.write(buffer, 0, count)
                }
            } }
        } } }
    }
    Text(project.name, style = MaterialTheme.typography.headlineMedium)
    Text("${project.managementNumber} · ${shots.size} / $total 장")
    val perLevel = if (project.mode == "mesh") 24 else total
    val angle = slot % perLevel * 360 / perLevel
    Text("촬영 ${slot + 1} · $angle°" + if (project.mode == "mesh")
        " · ${listOf("중간", "높음", "낮음")[slot / 24]} 높이" else "")
    if (permission) CameraPreview(if (overlay) shots.firstOrNull { it.slot == slot - 1 } else null, info) { capture = it }
    else OutlinedButton(onClick = { permissionRequest.launch(Manifest.permission.CAMERA) }) { Text("카메라 권한 허용") }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Switch(checked = overlay, onCheckedChange = { overlay = it }); Spacer(Modifier.width(8.dp)); Text("이전 이미지 오버레이")
    }
    Button(enabled = capture != null, onClick = {
        val camera = capture ?: return@Button
        action { save { takePhoto(context, camera, it) } }
    }) { Text("사진 촬영") }
    OutlinedButton(onClick = { import.launch("image/*") }) { Text("갤러리에서 가져오기") }
    val current = shots.firstOrNull { it.slot == slot }
    shotPreview(current)?.let { Image(it.asImageBitmap(), "선택한 원본", Modifier.fillMaxWidth().height(170.dp)) }
    shots.forEach { image ->
        TextButton(onClick = { override = image.slot }) { Text("${image.slot + 1}번 검토 / 재촬영 · ${image.quality}") }
    }
    val work = remember { WorkManager.getInstance(context) }
    val uploadName = "upload-${project.id}"
    val uploads by remember { work.getWorkInfosForUniqueWorkFlow(uploadName) }.collectAsState(emptyList())
    val batch = shots.joinToString(",") { it.id }
    val upload = uploads.firstOrNull { batch in it.tags }
    if (upload != null) {
        val sent = if (upload.state == WorkInfo.State.SUCCEEDED) total else upload.progress.getInt("count", 0)
        Text("전송 ${upload.state} · $sent / $total 장")
    }
    Button(enabled = shots.size == total && upload?.state?.isFinished != false, onClick = {
        val request = OneTimeWorkRequestBuilder<Upload>().addTag(batch).setConstraints(Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("project" to project.id, "account" to session.account,
                "ids" to shots.map { it.id }.toTypedArray())).build()
        work.enqueueUniqueWork(uploadName, ExistingWorkPolicy.KEEP, request)
    }) { Text("원본 업로드 / 재개") }
    if (current != null) key(current.id) { Review(project, current, session, action, info) }
    Button(enabled = shots.size == total && upload?.state == WorkInfo.State.SUCCEEDED, onClick = { action {
        val job = session.api().generate(project.id, JSONObject().put("photoIds", JSONArray(shots.map { it.id })).jsonBody()).obj()
        info("버전 ${job.getInt("version")} 생성 요청을 등록했습니다.")
    } }) { Text("서버에서 결과 생성") }
}

@Composable
private fun Review(project: Product, shot: Shot, session: Session, action: (suspend () -> Unit) -> Unit, info: (String) -> Unit) {
    var rectangle by remember { mutableStateOf("") }
    var defect by remember { mutableStateOf("") }
    var position by remember { mutableStateOf("") }
    var marks by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selectTag by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf<Offset?>(null) }
    var end by remember { mutableStateOf<Offset?>(null) }
    Text("보정 및 하자 기록", style = MaterialTheme.typography.titleMedium)
    val preview = shotPreview(shot)
    if (preview != null) {
        val originalSize = remember(shot.id) { orientedSize(File(shot.path)) }
        fun point(offset: Offset, width: Int, height: Int) =
            Offset((offset.x / width).coerceIn(0f, 1f), (offset.y / height).coerceIn(0f, 1f))
        val gesture = if (selectTag) Modifier.pointerInput(shot.id) {
            detectDragGestures(onDragStart = { offset ->
                start = point(offset, size.width, size.height); end = start
            }, onDragCancel = { start = null; end = null }, onDragEnd = {
                val a = start
                val b = end
                if (a != null && b != null) {
                    val x = (minOf(a.x, b.x) * originalSize.first).toInt()
                    val y = (minOf(a.y, b.y) * originalSize.second).toInt()
                    val right = (maxOf(a.x, b.x) * originalSize.first).toInt()
                    val bottom = (maxOf(a.y, b.y) * originalSize.second).toInt()
                    if (right > x && bottom > y) rectangle = "$x,$y,${right - x},${bottom - y}"
                }
            }) { change, _ ->
                end = point(change.position, size.width, size.height)
                change.consume()
            }
        } else Modifier.pointerInput(shot.id) {
            detectTapGestures { offset ->
                val location = point(offset, size.width, size.height)
                position = "${location.x},${location.y}"
            }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(preview.width.toFloat() / preview.height).then(gesture)) {
            Image(preview.asImageBitmap(), "가격표 선택 및 하자 표시용 원본", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.matchParentSize()) {
                val a = start
                val b = end
                if (a != null && b != null) drawRect(orange,
                    topLeft = Offset(minOf(a.x, b.x) * size.width, minOf(a.y, b.y) * size.height),
                    size = Size(kotlin.math.abs(a.x - b.x) * size.width, kotlin.math.abs(a.y - b.y) * size.height),
                    style = Stroke(3.dp.toPx()))
                marks.forEach { mark ->
                    val center = Offset(mark.getDouble("x").toFloat() * size.width, mark.getDouble("y").toFloat() * size.height)
                    drawCircle(Color.White, 8.dp.toPx(), center)
                    drawCircle(orange, 5.dp.toPx(), center)
                }
            }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(checked = selectTag, onCheckedChange = { selectTag = it })
            Spacer(Modifier.width(8.dp))
            Text(if (selectTag) "드래그하여 가격표 선택" else "사진을 탭하여 하자 위치 선택")
        }
    }
    OutlinedTextField(rectangle, { rectangle = it }, label = { Text("가격표 x,y,너비,높이 (픽셀)") })
    Text("회전 보정된 원본 기준입니다. 제품 사양 및 인증 라벨을 피하세요.")
    OutlinedButton(onClick = { action {
        val values = if (rectangle.isBlank()) emptyList() else rectangle.split(",").map { it.trim().toInt() }
        require(values.isEmpty() || values.size == 4)
        val result = session.api().tag(project.id, shot.id, JSONArray(values).jsonBody())
        check(result.isSuccessful) { "원본 업로드 후 가격표 영역을 등록하세요. (${result.code()})" }
        info("가격표 영역을 저장했습니다.")
    } }) { Text("가격표 영역 저장 / 삭제") }
    OutlinedTextField(position, { position = it }, label = { Text("하자 위치 x,y (0~1)") })
    OutlinedTextField(defect, { defect = it }, label = { Text("하자 설명") })
    OutlinedButton(onClick = { action {
        val coordinates = position.split(",").map { it.trim().toDouble() }
        require(coordinates.size == 2 && coordinates.all { it in 0.0..1.0 } && defect.isNotBlank())
        session.api().defect(project.id, JSONObject().put("photoId", shot.id).put("x", coordinates[0])
            .put("y", coordinates[1]).put("note", defect).jsonBody()).close()
        marks = session.api().defects(project.id).array().objects().filter { it.getString("photoId") == shot.id }
    } }) { Text("선택한 사진에 하자 기록") }
    OutlinedButton(onClick = { action {
        marks = session.api().defects(project.id).array().objects().filter { it.getString("photoId") == shot.id }
    } }) { Text("하자 표시 불러오기") }
    marks.forEach { Text("(${it.getDouble("x")}, ${it.getDouble("y")}) ${it.getString("note")}") }
}

@Composable
private fun Jobs(project: Product, session: Session, action: (suspend () -> Unit) -> Unit) {
    val context = LocalContext.current
    var jobs by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selected by remember { mutableStateOf("") }
    var files by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewer by remember { mutableStateOf<File?>(null) }
    var sources by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var comparison by remember { mutableStateOf<Pair<Shot, Shot>?>(null) }
    var target by remember { mutableStateOf("") }
    val jobsApi = remember(session.account) { session.api() }
    LaunchedEffect(project.id) {
        while (isActive) {
            try {
                jobs = jobsApi.jobs(project.id).array().objects()
            } catch (_: IOException) {
                // Keep the last visible progress during a network interruption.
            } catch (_: HttpException) {
                // The manual refresh reports the HTTP error to the user.
            }
            delay(3000)
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val filename = target
            val jobId = selected
            action { withContext(Dispatchers.IO) {
                session.api().file("api/projects/${project.id}/jobs/$jobId/files/$filename?download=true").use { body ->
                    val destination = context.contentResolver.openOutputStream(uri) ?: error("파일을 저장할 수 없습니다.")
                    destination.use { body.byteStream().copyTo(it) }
                }
            } }
        }
    }
    Text("작업내역 · ${project.name}", style = MaterialTheme.typography.headlineMedium)
    OutlinedButton(onClick = { action { jobs = session.api().jobs(project.id).array().objects() } }) { Text("진행률 새로고침") }
    jobs.forEach { job ->
        val state = job.getString("status")
        Text("버전 ${job.getInt("version")} · $state · ${job.getInt("progress")}%")
        if (state == "failed") Text(job.optString("error"))
        if (state == "done") TextButton(onClick = { action {
            val id = job.getString("id")
            val available = jobsApi.files(project.id, id).array().strings()
            sources = jobsApi.sources(project.id, id).array().objects().associate {
                it.getString("file") to it.getString("photoId")
            }
            files = available
            selected = id
            viewer = null
            comparison = null
        } }) { Text("결과 파일 보기") }
    }
    if (files.isNotEmpty()) {
        Button(onClick = { action {
            val dir = File(context.cacheDir, "view-${UUID.randomUUID()}").apply { mkdirs() }
            withContext(Dispatchers.IO) {
                files.filter { it == "viewer.html" || it == "model.glb" || it == "model-viewer.min.js" || it.endsWith(".jpg") }.forEach { name ->
                    require(name.matches(Regex("[a-zA-Z0-9_.-]+")) && name != "..")
                    session.api().file("api/projects/${project.id}/jobs/$selected/files/$name").use { body ->
                        File(dir, name).outputStream().use { body.byteStream().copyTo(it) }
                    }
                }
            }
            viewer = dir
        } }) { Text("결과 뷰어 열기") }
        comparison?.let { (original, adjusted) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("원본")
                    shotPreview(original)?.let { Image(it.asImageBitmap(), "촬영 원본", Modifier.fillMaxWidth().height(140.dp)) }
                }
                Column(Modifier.weight(1f)) {
                    Text("보정 결과")
                    shotPreview(adjusted)?.let { Image(it.asImageBitmap(), "보정 결과", Modifier.fillMaxWidth().height(140.dp)) }
                }
            }
        }
        files.forEach { name ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { target = name; save.launch(name) }) { Text("$name 다운로드") }
                sources[name]?.let { photoId ->
                    TextButton(onClick = { action {
                        val jobId = selected
                        require(photoId.matches(Regex("[0-9a-f-]{36}")) && name.matches(Regex("[0-9]{3}\\.jpg")))
                        comparison = withContext(Dispatchers.IO) {
                            val dir = File(context.cacheDir, "compare-${UUID.randomUUID()}").apply { mkdirs() }
                            suspend fun cached(url: String, filename: String): Shot {
                                val file = File(dir, filename)
                                jobsApi.file(url).use { body -> file.outputStream().use { body.byteStream().copyTo(it) } }
                                return Shot(project.id, 0, filename, file.path, "")
                            }
                            val path = "api/projects/${project.id}"
                            cached("$path/photos/$photoId/original", "original.jpg") to
                                cached("$path/jobs/$jobId/files/$name", name)
                        }
                    } }) { Text("원본 비교") }
                }
            }
        }
    }
    viewer?.let { directory -> key(directory) {
        AndroidView(modifier = Modifier.fillMaxWidth().height(470.dp), factory = {
            val loader = WebViewAssetLoader.Builder().addPathHandler("/view/",
                WebViewAssetLoader.InternalStoragePathHandler(context, directory)).build()
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClientCompat() {
                    override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                        loader.shouldInterceptRequest(request.url)
                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                }
                loadUrl("https://appassets.androidplatform.net/view/viewer.html")
            }
        })
    } }
}
