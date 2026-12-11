package kr.lastore.spinshot

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

private val Orange = Color(0xFFF26413)
private val Dark = Color(0xFF181A1D)
private val Grey = Color(0xFFF8F8F8)
private val Pale = Color(0xFFFFF0E6)

/** 시안의 A01~A06 화면 흐름을 실제 동작하는 화면으로 변환하는 Android 진입점. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Orange, background = Grey,
                surface = Color.White, onPrimary = Color.White)) {
                SpinApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpinApp(vm: SpinViewModel = viewModel()) {
    val page by vm.page.collectAsStateWithLifecycle()
    val currentTaskId by vm.selectedTaskId.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val photos by vm.photos.collectAsStateWithLifecycle()
    val runs by vm.runs.collectAsStateWithLifecycle()
    val awaitingRun by vm.awaitingRun.collectAsStateWithLifecycle()
    val busy by vm.loading.collectAsStateWithLifecycle()
    val notice by vm.message.collectAsStateWithLifecycle()
    val model by vm.modelPreview.collectAsStateWithLifecycle()
    val task = tasks.firstOrNull { it.id == currentTaskId }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(notice) {
        if (notice.isNotBlank()) snackbar.showSnackbar(notice, withDismissAction = true)
    }
    // 생성 화면에서는 서버의 대기·처리 상태를 계속 갱신합니다.
    LaunchedEffect(page, currentTaskId) {
        if (currentTaskId.isNotBlank() && page in setOf("A03", "A03_DRAFT", "A04", "A05", "A06")) {
            while (true) {
                vm.refreshRuns()
                delay(if (page == "A03") 10_000 else 4_000)
            }
        }
    }
    BackHandler(enabled = page != "A01") {
        when (page) {
            "A03_PHOTOS" -> vm.show("A03")
            "A05_MODEL" -> vm.returnFromModel()
            else -> vm.back()
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Column {
                    Text("LASTORE  SpinShot 3D", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(if (page == "A01") "상품 3D 촬영 · 직원용 v${BuildConfig.VERSION_NAME.removeSuffix("-debug")}" else task?.objectId ?: "촬영 작업",
                        fontSize = 11.sp, color = Color.Gray)
                } },
                navigationIcon = {
                    if (page == "A03_PHOTOS") TextButton(onClick = { vm.show("A03") }) { Text("〈 촬영") }
                    else if (page == "A05_MODEL") TextButton(onClick = vm::returnFromModel) {
                        Text(if (model?.isDraft == true) "〈 초안" else "〈 결과")
                    }
                    else if (page != "A01") TextButton(onClick = vm::back) { Text("〈 목록") }
                },
                actions = {
                    if (page != "SETTINGS") TextButton(onClick = { vm.show("SETTINGS") }) { Text("설정") }
                }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White)
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(Grey)) {
            when (page) {
                "A01" -> HomeScreen(tasks, onNew = { vm.show("A02") }, onOpen = vm::openTask, onDelete = vm::deleteTask)
                "A02" -> CreateScreen(vm::createTask)
                "A03" -> if (task == null) CenterMessage("작업을 선택해 주세요") else CaptureScreen(vm, task, photos)
                "A03_PHOTOS" -> if (task == null) CenterMessage("작업을 선택해 주세요") else CapturePhotosScreen(vm, task, photos)
                "A03_DRAFT" -> if (task == null) CenterMessage("작업을 선택해 주세요")
                    else DraftScreen(vm, task.id, generationDisplay("draft", task, runs, awaitingRun))
                "A04" -> if (task == null) CenterMessage("작업을 선택해 주세요")
                    else ProcessingScreen(vm, task, generationDisplay("final", task, runs, awaitingRun))
                "A05" -> if (task == null) CenterMessage("작업을 선택해 주세요")
                    else ResultScreen(vm, task.id, runs, generationDisplay("final", task, runs, awaitingRun).notice)
                "A05_MODEL" -> ModelScreen(model, vm::returnFromModel)
                "A06" -> SaveScreen(vm, runs)
                "SETTINGS" -> SettingsScreen(vm)
                else -> CenterMessage("화면을 찾지 못했습니다")
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun CenterMessage(label: String) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(label) } }

@Composable
private fun ScreenTitle(step: String, title: String, hint: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(step, color = Orange, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        Text(title, fontWeight = FontWeight.Black, fontSize = 25.sp, color = Dark, lineHeight = 31.sp)
        Text(hint, color = Color.Gray, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun OrangeButton(text: String, enabled: Boolean = true, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Orange)) {
        Text(text, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SoftCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun HomeScreen(tasks: List<TaskEntity>, onNew: () -> Unit, onOpen: (String) -> Unit, onDelete: (String) -> Unit) {
    var confirmDelete by remember { mutableStateOf<TaskEntity?>(null) }
    confirmDelete?.let { task ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("상품 작업을 삭제할까요?") },
            text = { Text("${task.name} (${task.objectId})의 등록, 앱과 서버의 촬영 원본 및 생성 결과를 영구 삭제합니다. 다운로드 폴더에 저장한 파일은 보관됩니다.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; onDelete(task.id) }) {
                    Text("상품 삭제", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("취소") } },
        )
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(20.dp))
        ScreenTitle("A01 · 작업 목록", "내 상품 촬영 작업", "같은 모델이라도 흠집·구성품이 다른 실물은 각각 등록하세요.")
        Spacer(Modifier.height(18.dp))
        OrangeButton("＋ 새 상품 촬영", click = onNew)
        Spacer(Modifier.height(14.dp))
        if (tasks.isEmpty()) {
            SoftCard {
                Text("아직 촬영한 상품이 없습니다", fontWeight = FontWeight.Bold)
                Text("새 상품 촬영을 누르면 서버가 없어도 기기에 작업이 저장됩니다.", color = Color.Gray)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(tasks, key = { it.id }) { task ->
                    Card(modifier = Modifier.fillMaxWidth().clickable(enabled = !task.pendingDelete) { onOpen(task.id) },
                        colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(50.dp).background(Pale, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                                Text("▣", fontSize = 23.sp, color = Orange)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(task.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${task.objectId} · ${task.sku.ifBlank { "SKU 미지정" }}", color = Color.Gray, fontSize = 11.sp)
                                if (task.pendingDelete) Text("상품 삭제 대기 중", fontSize = 11.sp, color = Orange)
                                else if (task.pendingRunKind.isNotBlank()) Text("3D 생성 요청 전송 중", fontSize = 11.sp, color = Orange)
                                if (task.lastError.isNotBlank()) Text(task.lastError, fontSize = 10.sp, color = Color.Red, maxLines = 2)
                            }
                            if (!task.pendingDelete) {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("열기 ›", color = Orange)
                                    TextButton(onClick = { confirmDelete = task }) {
                                        Text("상품 삭제", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateScreen(create: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var objectId by remember { mutableStateOf("") }
    var sku by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle("A02 · 새 상품 작업", "촬영할 실물을 등록해요", "상품명과 실물 ID는 필수이며, SKU는 선택사항입니다.")
        OutlinedTextField(name, { name=it }, label={ Text("상품명 *") }, modifier=Modifier.fillMaxWidth(), singleLine=true)
        OutlinedTextField(objectId, { objectId=it }, label={ Text("실물 ID * (예: LK025)") }, modifier=Modifier.fillMaxWidth(), singleLine=true)
        OutlinedTextField(sku, { sku=it }, label={ Text("라스토어 SKU (선택)") }, modifier=Modifier.fillMaxWidth(), singleLine=true)
        if (error.isNotBlank()) Text(error, color=Color.Red)
        SoftCard { Text("촬영 안내", fontWeight=FontWeight.Bold)
            Text("상품을 고정하고 휴대폰으로 주위를 돌며 기본 높이 약 20장, 전체 40~60장을 촬영합니다.", fontSize=13.sp)
        }
        OrangeButton("촬영 시작", click={
            error = Rules.taskError(name.trim(),objectId.trim()) ?: ""
            if (error.isBlank()) create(name,objectId,sku)
        })
    }
}

private val kinds = listOf("base" to "기본 높이", "upper" to "위쪽 사선", "front" to "정면", "left" to "왼쪽",
    "right" to "오른쪽", "back" to "후면", "top" to "윗면", "damage" to "흠집", "parts" to "구성품", "main" to "대표")

@Composable
private fun CaptureScreen(vm: SpinViewModel, task: TaskEntity, photos: List<PhotoEntity>) {
    var kind by remember(task.id) { mutableStateOf("base") }
    var continuousMode by remember(task.id) { mutableStateOf(false) }
    var continuousRunning by remember(task.id) { mutableStateOf(false) }
    var inFlight by remember(task.id) { mutableStateOf(false) }
    var showFramingGuide by rememberSaveable(task.id) { mutableStateOf(true) }
    var showCaptureGuide by rememberSaveable(task.id) { mutableStateOf(false) }
    val context = LocalContext.current
    var permission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    val selectPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.addGalleryPhoto(task.id, uri, kind)
    }
    val controller = remember(context) {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
        }
    }
    val preview = remember(controller) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            this.controller = controller
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val lifecycle = LocalLifecycleOwner.current
    val lifecycleState by lifecycle.lifecycle.currentStateFlow.collectAsState()
    var streaming by remember(preview) { mutableStateOf(false) }
    DisposableEffect(permission, lifecycle, controller) {
        val observer = Observer<PreviewView.StreamState> { state ->
            streaming = state == PreviewView.StreamState.STREAMING
        }
        if (permission) {
            preview.previewStreamState.observe(lifecycle, observer)
            runCatching { controller.bindToLifecycle(lifecycle) }
                .onFailure { vm.message("카메라 시작 실패: ${it.message}") }
        }
        onDispose {
            preview.previewStreamState.removeObserver(observer)
            controller.unbind()
        }
    }
    val cameraReady = permission && streaming && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    fun captureFailure(error: Throwable) {
        inFlight = false
        continuousRunning = false
        vm.message("촬영 실패: ${error.message}")
    }
    fun captureOne() {
        if (!cameraReady || inFlight) return
        val shotKind = kind
        inFlight = true
        val file = try {
            PhotoUtils.createPhotoFile(context, task.id)
        } catch (error: Exception) {
            captureFailure(error)
            return
        }
        try {
            val options = ImageCapture.OutputFileOptions.Builder(file).build()
            controller.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    vm.addCameraPhoto(task.id, file, shotKind) { stored ->
                        inFlight = false
                        if (!stored) continuousRunning = false
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    file.delete()
                    captureFailure(exception)
                }
            })
        } catch (error: Exception) {
            file.delete()
            captureFailure(error)
        }
    }
    val captureLatest by rememberUpdatedState(newValue = { captureOne() })
    LaunchedEffect(continuousRunning, cameraReady, task.id) {
        if (!cameraReady) continuousRunning = false
        if (continuousRunning && cameraReady) {
            while (true) {
                captureLatest()
                delay(1000)
            }
        }
    }
    val captureInProgress = continuousRunning || inFlight
    if (showCaptureGuide) CaptureGuideDialog(onDismiss = { showCaptureGuide = false })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)) {
        ScreenTitle("A03 · 안내 촬영", "상품을 돌면서 촬영해요", "상품은 고정하고 휴대폰을 이동하세요.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = false, enabled = !captureInProgress,
                onClick = { vm.show("A03_PHOTOS") }, label = { Text("사진 관리 (${photos.size})") })
            FilterChip(selected=false, onClick={vm.show("A03_DRAFT")}, label={Text("3D 초안")})
            TextButton(enabled = !captureInProgress, onClick = { showCaptureGuide = true }) { Text("촬영 방법") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !continuousMode, onClick = {
                continuousRunning = false
                continuousMode = false
            }, label = { Text("일반촬영") })
            FilterChip(selected = continuousMode, onClick = { continuousMode = true },
                label = { Text("연속촬영") })
        }
        if (continuousMode) Text("약 1초 간격으로 촬영합니다. 상품 주변을 천천히 이동하세요.", fontSize = 12.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            kinds.forEach { (code,label) ->
                FilterChip(selected=kind==code, onClick={kind=code}, label={Text(label, fontSize=11.sp)})
            }
        }
        if (permission) {
            FilterChip(selected = showFramingGuide, onClick = { showFramingGuide = !showFramingGuide },
                label = { Text("구도 가이드") })
            Box(Modifier.fillMaxWidth().height(330.dp).background(Dark, RoundedCornerShape(14.dp))) {
                AndroidView(factory={ preview },
                    modifier=Modifier.fillMaxSize())
                if (cameraReady && showFramingGuide) {
                    CaptureFramingGuide(Modifier.matchParentSize(), accent = Orange)
                }
                Text("${photos.size} / 60장 · ${kinds.firstOrNull{it.first==kind}?.second}",
                    color=Color.White, fontSize=12.sp, modifier=Modifier.align(Alignment.TopEnd)
                        .padding(12.dp).background(Color.Black.copy(alpha=.65f), RoundedCornerShape(8.dp)).padding(8.dp))
                Button(onClick = {
                    if (continuousMode) continuousRunning = !continuousRunning else captureOne()
                }, enabled = continuousRunning || (cameraReady && !inFlight),
                    colors = ButtonDefaults.buttonColors(containerColor = Orange),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).heightIn(min = 56.dp),
                    shape = RoundedCornerShape(40.dp)) {
                    Text(when {
                        continuousRunning -> "연속촬영 중지"
                        continuousMode -> "연속촬영 시작"
                        else -> "사진 촬영"
                    })
                }
            }
        } else {
            SoftCard {
                Text("카메라 권한이 필요합니다", fontWeight=FontWeight.Bold)
                Text("권한이 거부되어도 파일에서 사진 가져오기는 가능합니다.", color=Color.Gray)
                OrangeButton("카메라 권한 요청", click={ requestPermission.launch(Manifest.permission.CAMERA) })
            }
        }
        Text(captureAngleHint(kind), color = Dark, fontSize = 13.sp, lineHeight = 19.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick={selectPhoto.launch("image/*")}, enabled = !captureInProgress,
                modifier=Modifier.weight(1f)) { Text("사진 가져오기") }
            OutlinedButton(onClick=vm::retakeLast, enabled=photos.isNotEmpty() && !captureInProgress, modifier=Modifier.weight(1f)) { Text("최근 컷 제외") }
        }
        LinearProgressIndicator(progress={ (photos.size / 60f).coerceIn(0f,1f) }, modifier=Modifier.fillMaxWidth(), color=Orange)
        Text("초안 ${Rules.DRAFT_SUGGESTION}장 · 최종 ${Rules.FINAL_SUGGESTION}~60장 권장", fontSize=11.sp, color=Color.Gray)
        if (photos.isNotEmpty()) {
            Text("최근 촬영 사진", fontWeight=FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                photos.take(7).forEach { photo -> Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    PhotoThumb(photo.path)
                    Text(photo.kind, fontSize=10.sp, color=Color.Gray)
                } }
            }
        }
        OrangeButton("3D 초안 만들기", enabled=Rules.canDraft(photos.size) && !captureInProgress, click={ vm.request("draft") })
        OutlinedButton(onClick={vm.show("A04")}, enabled = !captureInProgress,
            modifier=Modifier.fillMaxWidth()) { Text("최종 생성 화면으로") }
    }
}

@Composable
private fun PhotoThumb(path: String, modifier: Modifier = Modifier.size(78.dp)) {
    val bitmap by produceState<android.graphics.Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { PhotoUtils.thumbnail(path) }
    }
    val image = bitmap
    if (image != null) Image(image.asImageBitmap(), contentDescription="실물 촬영 원본 썸네일",
        contentScale=ContentScale.Crop,
        modifier=modifier.border(1.dp,Color.LightGray, RoundedCornerShape(8.dp)))
    else Box(modifier.background(Color.LightGray),contentAlignment=Alignment.Center) { Text("사진") }
}

@Composable
private fun CapturePhotosScreen(vm: SpinViewModel, task: TaskEntity, photos: List<PhotoEntity>) {
    var selectedIds by remember(task.id) { mutableStateOf(emptySet<String>()) }
    var confirmDelete by remember(task.id) { mutableStateOf<List<String>?>(null) }
    val selected = photos.filter { it.id in selectedIds }
    val canDelete = task.pendingRunId.isBlank() && !task.pendingDelete
    confirmDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("촬영 사진 ${ids.size}장을 삭제할까요?") },
            text = { Text("선택한 사진을 기기와 다음 생성 요청에서 삭제합니다. 이전 생성에 사용된 서버 원본은 보관합니다.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    selectedIds = emptySet()
                    vm.deleteCapturePhotos(task.id, ids)
                }, enabled = canDelete) { Text("사진 삭제", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("취소") } },
        )
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ScreenTitle("A03 · 사진 관리", "촬영 사진 ${photos.size}장", "삭제할 사진을 선택하세요.")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${selected.size}장 선택", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton(onClick = {
                selectedIds = if (selected.size == photos.size) emptySet() else photos.map { it.id }.toSet()
            }, enabled = photos.isNotEmpty()) { Text(if (selected.size == photos.size) "선택 해제" else "전체 선택") }
        }
        if (photos.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth()) { CenterMessage("촬영한 사진이 없습니다") }
        else LazyVerticalGrid(columns = GridCells.Adaptive(100.dp), modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            gridItems(photos, key = { it.id }) { photo ->
                val checked = photo.id in selectedIds
                Card(Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = {
                    selectedIds = if (it) selectedIds + photo.id else selectedIds - photo.id
                })) {
                    PhotoThumb(photo.path, Modifier.fillMaxWidth().aspectRatio(1f))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(kinds.firstOrNull { it.first == photo.kind }?.second ?: photo.kind, fontSize = 11.sp)
                    }
                }
            }
        }
        if (!canDelete) Text("3D 생성 요청이 서버에 접수되면 사진을 삭제할 수 있습니다.", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { confirmDelete = selected.map { it.id } },
                enabled = selected.isNotEmpty() && canDelete, modifier = Modifier.weight(1f)) { Text("선택 삭제") }
            OutlinedButton(onClick = { confirmDelete = photos.map { it.id } },
                enabled = photos.isNotEmpty() && canDelete, modifier = Modifier.weight(1f)) { Text("전체 삭제") }
        }
        OutlinedButton(onClick = { vm.show("A03") }, modifier = Modifier.fillMaxWidth()) { Text("촬영으로 돌아가기") }
    }
}

private data class GenerationDisplay(val run: RunInfo?, val notice: String?)

private fun generationDisplay(
    kind: String, task: TaskEntity, runs: List<RunInfo>, awaiting: GenerationRequest?,
): GenerationDisplay {
    val expectedId = task.pendingRunId.takeIf { task.pendingRunKind == kind && it.isNotBlank() }
        ?: awaiting?.takeIf { it.taskId == task.id && it.kind == kind }?.runId
    val matchingRuns = runs.filter { it.kind == kind }
    val current = if (expectedId != null) matchingRuns.firstOrNull { it.id == expectedId }
        else matchingRuns.firstOrNull { it.status == "processing" }
            ?: matchingRuns.firstOrNull { it.status == "queued" }
            ?: matchingRuns.firstOrNull()
    return GenerationDisplay(current, Rules.generationNotice(current?.status, expectedId != null && current == null))
}

@Composable
private fun GenerationNotice(notice: String) {
    Text(notice, color = Orange, fontWeight = FontWeight.Bold)
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Orange)
}

@Composable
private fun DraftScreen(vm: SpinViewModel, taskId: String, generation: GenerationDisplay) {
    val draft = generation.run
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement=Arrangement.spacedBy(14.dp)) {
        ScreenTitle("A03 · 촬영 중 초안", "촬영 도중 3D를 확인해요", "초안 생성 중에도 다른 화면에서 추가 촬영할 수 있습니다.")
        SoftCard {
            if (generation.notice != null) GenerationNotice(generation.notice)
            else Text(draft?.let { Rules.displayStatus(it.status) } ?: "초안 요청 전", fontWeight = FontWeight.Bold)
            Text("서버 반영 사진 버전: ${draft?.sourceVersion ?: "-"}", fontSize=12.sp, color=Color.Gray)
            if (draft?.error?.isNotBlank() == true) Text(draft.error, color=Color(0xFFB15A1B), fontSize=12.sp)
            if (draft != null && draft.status in setOf("ready", "partial")) {
                if ("photo_preview.jpg" in draft.artifacts) {
                    Text("초안 상품 사진", fontWeight = FontWeight.SemiBold)
                    ResultJpg(vm, taskId, draft, "photo_preview.jpg", "초안 상품 사진")
                }
                draft.artifacts.firstOrNull { it.endsWith(".glb") }?.let { name ->
                    OrangeButton("3D 초안 보기", click = { vm.previewModel(draft, name) })
                }
            }
        }
        OrangeButton("촬영 계속", click={vm.show("A03")})
        OutlinedButton(onClick=vm::refreshRuns, modifier=Modifier.fillMaxWidth()) { Text("초안 상태 새로고침") }
        OutlinedButton(onClick={vm.show("A04")}, modifier=Modifier.fillMaxWidth()) { Text("최종 생성으로 이동") }
    }
}

@Composable
private fun ProcessingScreen(vm: SpinViewModel, task: TaskEntity, generation: GenerationDisplay) {
    val final = generation.run
    val shotCount by produceState(initialValue=0, task.id, vm) {
        value = SpinDatabase.get(vm.getApplication<Application>()).dao().countPhotos(task.id)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        ScreenTitle("A04 · 최종 생성", "3D 모델과 파일을 만들어요", "실제 Docker 서버가 복원 작업을 처리하고 결과를 기록합니다.")
        SoftCard {
            Text("서버 전송 / 복원 단계",fontWeight=FontWeight.Bold)
            Text("로컬 촬영 $shotCount 장 · 서버 현재 버전 ${final?.sourceVersion ?: task.remoteVersion}")
            if (generation.notice != null) GenerationNotice(generation.notice)
            else Text(final?.let { Rules.displayStatus(it.status) } ?: "최종 요청 전", color = Orange)
            if (final?.error?.isNotBlank() == true) Text(final.error,color=Color(0xFFB15A1B),fontSize=12.sp)
            if (task.pendingRunKind == "final" && task.lastError.isNotBlank()) {
                Text(task.lastError, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
            Text("복원 중 오류가 나도 생성된 JPG와 모델은 결과에서 저장할 수 있습니다.",fontSize=12.sp, color=Color.Gray)
        }
        OrangeButton("최종 3D 생성 요청", enabled = Rules.canFinal(shotCount) &&
            generation.notice == null && task.pendingRunId.isBlank(), click = { vm.request("final") })
        if (shotCount < Rules.FINAL_SUGGESTION) Text("최종 생성은 ${Rules.FINAL_SUGGESTION}장 이상 촬영한 뒤 활성화됩니다.",color=Color.Gray,fontSize=12.sp)
        OutlinedButton(onClick=vm::refreshRuns, modifier=Modifier.fillMaxWidth()) { Text("처리 상태 새로고침") }
        OutlinedButton(onClick={vm.show("A05")}, modifier=Modifier.fillMaxWidth()) { Text("결과 검수") }
        OutlinedButton(onClick={vm.show("A03")}, modifier=Modifier.fillMaxWidth()) { Text("촬영으로 돌아가기") }
    }
}

@Composable
private fun ResultScreen(vm: SpinViewModel, taskId: String, runs: List<RunInfo>, generationNotice: String?) {
    val selectedId by vm.selectedRunId.collectAsStateWithLifecycle()
    val deletingId by vm.deletingRunId.collectAsStateWithLifecycle()
    val choices = runs.filter { it.kind == "final" && it.status in setOf("ready", "partial", "deleting") }
    val final = choices.firstOrNull { it.id == selectedId } ?: choices.firstOrNull()
    var confirmDelete by remember { mutableStateOf<RunInfo?>(null) }
    confirmDelete?.let { result ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text("서버 결과를 삭제할까요?") },
            text = { Text("선택한 결과의 JPG·GLB·GIF를 서버에서 삭제합니다. 촬영 원본과 휴대폰에 저장한 파일은 보관됩니다.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; vm.deleteRun(result) }) { Text("삭제") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("취소") } })
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(13.dp)) {
        ScreenTitle("A05 · 결과 검수", "실제 상품과 비교해요", "완성된 파일만 표시합니다. 실물 흠집 사진과 반드시 비교해 주세요.")
        if (generationNotice != null) SoftCard { GenerationNotice(generationNotice) }
        if (final == null) {
            if (generationNotice == null) {
                SoftCard {
                    Text("최종 결과가 아직 없습니다")
                    Text("생성 요청 후 서버 처리가 끝나면 이곳에서 GLB/GIF/JPG를 열 수 있습니다.", fontSize = 12.sp)
                }
            }
            OrangeButton("생성 상태 확인",click={vm.show("A04")})
        } else {
            if (choices.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    choices.forEachIndexed { index, result ->
                        FilterChip(selected = result.id == final.id, onClick = { vm.selectedRunId.value = result.id },
                            label = { Text("결과 ${choices.size - index} · 사진 버전 ${result.sourceVersion}") })
                    }
                }
            }
            val deleteInProgress = deletingId == final.id
            val canOpenFiles = final.status != "deleting" && !deleteInProgress
            SoftCard {
                if (generationNotice != null) Text("이전 결과", fontSize = 12.sp, color = Color.Gray)
                Text(if (deleteInProgress) "삭제 중" else Rules.displayStatus(final.status),
                    fontWeight=FontWeight.Bold,color=Orange)
                if (final.error.isNotBlank()) Text(final.error,color=Color(0xFFB15A1B),fontSize=12.sp)
                Text("촬영 집합 버전 ${final.sourceVersion}",fontSize=12.sp,color=Color.Gray)
                if (canOpenFiles) final.artifacts.firstOrNull { it.endsWith("_01_main.jpg") }?.let { name ->
                    Text("대표 상품 사진", fontWeight = FontWeight.SemiBold)
                    ResultJpg(vm, taskId, final, name, "최종 대표 상품 사진")
                }
                if (canOpenFiles) final.artifacts.forEach { name ->
                    val isModel=name.endsWith(".glb")
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text(name, modifier=Modifier.weight(1f),fontSize=12.sp)
                        TextButton(onClick={ if (isModel) vm.previewModel(final,name) else vm.saveArtifact(final,name) }) {
                            Text(if(isModel) "3D 보기" else "파일 저장")
                        }
                    }
                }
            }
            if (canOpenFiles && final.artifacts.none { it.endsWith(".glb") })
                Text("실제 3D 모델이 생성되지 않았습니다. 상품 사진 JPG만 활용할 수 있습니다.",fontSize=12.sp,color=Color.Red)
            if (canOpenFiles) OrangeButton("GLB · GIF · JPG 선택 저장",click={vm.show("A06")})
            OutlinedButton(onClick = { confirmDelete = final }, enabled = deletingId == null,
                modifier = Modifier.fillMaxWidth()) {
                Text(if (final.status == "deleting") "결과 삭제 재시도" else "서버 결과 삭제")
            }
        }
    }
}

@Composable
private fun ResultJpg(vm: SpinViewModel, taskId: String, run: RunInfo, name: String, description: String) {
    key(taskId, run.id, name) {
        var attempt by remember { mutableIntStateOf(0) }
        val preview by produceState<Result<Bitmap>?>(null, attempt) {
            value = null
            value = try {
                Result.success(vm.loadResultJpg(taskId, run, name))
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Result.failure(ex)
            }
        }
        val image = preview?.getOrNull()
        when {
            image != null -> Image(image.asImageBitmap(), contentDescription = description,
                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().height(235.dp).background(Color.White))
            preview == null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            else -> TextButton(onClick = { attempt++ }) { Text("사진 미리보기 다시 불러오기") }
        }
    }
}

@Composable
private fun ModelScreen(preview: ModelPreview?, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color.White).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        ScreenTitle(if (preview?.isDraft == true) "3D 초안" else "완성 3D 모델", "3D 모델 회전 · 확대",
            "한 손가락으로 돌리고 두 손가락으로 확대하세요.")
        if (preview == null) Text("다운로드된 GLB가 없습니다")
        else {
            val result = remember(preview.path) { runCatching { GlbReader.load(File(preview.path)) } }
            if (result.isSuccess) {
                AndroidView(factory={ GlbSurface(it,result.getOrThrow()) }, modifier=Modifier.fillMaxWidth().height(390.dp))
                Text("기본 GLB 메시·텍스처 뷰어: 일부 고급 PBR·애니메이션·외부 텍스처는 미지원",fontSize=11.sp,color=Color.Gray)
            } else Text("GLB 미리보기 실패: ${result.exceptionOrNull()?.message}",color=Color.Red)
        }
        OrangeButton(if (preview?.isDraft == true) "초안으로 돌아가기" else "결과 검수로 돌아가기", click = onBack)
    }
}

@Composable
private fun SaveScreen(vm: SpinViewModel, runs: List<RunInfo>) {
    val selectedId by vm.selectedRunId.collectAsStateWithLifecycle()
    val choices = runs.filter { it.kind == "final" && it.status in setOf("ready", "partial") }
    val final = choices.firstOrNull { it.id == selectedId } ?: choices.firstOrNull()
    val chosen = remember(final?.id) { mutableStateListOf<String>().apply { addAll(final?.artifacts ?: emptyList()) } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(13.dp)) {
        ScreenTitle("A06 · 파일 저장", "필요한 파일을 저장해요", "카페24에는 JPG·GIF를 운영자가 직접 등록합니다.")
        if (final == null) SoftCard { Text("저장 가능한 최종 결과가 없습니다") }
        else {
            SoftCard {
                final.artifacts.forEach { name ->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(checked=name in chosen,onCheckedChange={ if(it)chosen.add(name) else chosen.remove(name) })
                        Text(name,modifier=Modifier.weight(1f),fontSize=12.sp)
                    }
                }
                Text("저장 위치: 다운로드/SpinShot3D",fontSize=11.sp,color=Color.Gray)
                Text("JPG·GIF: 500×500px · 각 1MB 이하 목표 / GLB는 별도 용량 검증",fontSize=11.sp,color=Color.Gray)
            }
            OrangeButton("선택 파일 저장 (${chosen.size})",enabled=chosen.isNotEmpty(),click={
                chosen.toList().forEach { vm.saveArtifact(final,it) }
            })
        }
        OutlinedButton(onClick={vm.show("A05")},modifier=Modifier.fillMaxWidth()) { Text("결과 검수로 돌아가기") }
    }
}

@Composable
private fun SettingsScreen(vm: SpinViewModel) {
    var address by remember { mutableStateOf(vm.settingUrl()) }
    var token by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        ScreenTitle("서버 연결", "Windows Docker 연결", "Cloudflare Quick Tunnel의 HTTPS 주소를 입력하세요. 직원 휴대폰에는 VPN 앱이 필요 없습니다.")
        OutlinedTextField(address,{address=it},label={Text("HTTPS 서버 주소")},placeholder={Text("https://random-words.trycloudflare.com")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(token,{token=it},label={Text("API 토큰 (${if(vm.hasSavedToken())"기존 값 보존" else "미설정"})")},
            visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
        SoftCard { Text("보안 안내",fontWeight=FontWeight.Bold)
            Text("Quick Tunnel은 임시 공개 주소로 재시작 시 바뀝니다. SHOW_QUICK_URL.bat에서 새 주소를 확인하고 다시 입력하세요. 서버 .env의 API 토큰은 Android Keystore로 보호합니다. 테스트 데이터만 사용하세요.",fontSize=12.sp)
            Text("에뮬레이터 Debug 빌드만 10.0.2.2 HTTP 테스트를 지원합니다.",fontSize=11.sp,color=Color.Gray)
        }
        OrangeButton("서버 설정 저장",click={vm.saveSettings(address,token)})
        OutlinedButton(onClick=vm::testConnection,modifier=Modifier.fillMaxWidth()) { Text("서버 연결/인증 테스트") }
        OutlinedButton(onClick=vm::sync,modifier=Modifier.fillMaxWidth()) { Text("대기 사진 수동 동기화") }
    }
}
