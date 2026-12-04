package com.xinghai.starlog

import android.Manifest
import android.content.Intent
import android.content.ContentResolver
import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xinghai.starlog.overlay.RestOverlayController
import com.xinghai.starlog.ui.floating.FloatingRestTimer
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xinghai.starlog.notifications.RestNotifications
import com.xinghai.starlog.ui.exercises.ExerciseLibraryScreen
import com.xinghai.starlog.ui.calendar.CalendarScreen
import com.xinghai.starlog.ui.profile.MemoryScreen
import com.xinghai.starlog.ui.profile.ProfileScreen
import com.xinghai.starlog.ui.theme.StarLogTheme
import com.xinghai.starlog.ui.theme.StarAmbientBackground
import com.xinghai.starlog.ui.theme.StarBottomNavigation
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import com.xinghai.starlog.ai.AiProviderConfig
import com.xinghai.starlog.ai.AiProviderStore
import com.xinghai.starlog.ui.ai.StarAgentScreen
import com.xinghai.starlog.ui.ai.ChatHistoryClearDialog
import com.xinghai.starlog.ui.workout.WorkoutScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private fun ContentResolver.readBackup(uri: Uri): String =
    requireNotNull(openInputStream(uri)) { "无法读取备份文件" }.bufferedReader(Charsets.UTF_8).use { reader ->
        buildString {
            val buffer = CharArray(8192)
            var count = reader.read(buffer)
            while (count != -1) {
                require(length + count <= com.xinghai.starlog.data.BackupCodec.MAX_DOCUMENT_CHARS) { "备份内容超过大小限制" }
                append(buffer, 0, count)
                count = reader.read(buffer)
            }
        }
    }

class MainActivity : ComponentActivity() {
    private var resumeWorkoutRequest by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        resumeWorkoutRequest = savedInstanceState?.getInt("resumeWorkoutRequest")
            ?: if (intent.action == RestOverlayController.ACTION_RESUME_WORKOUT) 1 else 0
        setContent { StarLogTheme { NativeStartup(resumeWorkoutRequest) } }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        // Match the saveable handled counter after rotation/process recreation so the next
        // overlay return request is always newer than the last handled request.
        outState.putInt("resumeWorkoutRequest", resumeWorkoutRequest)
        super.onSaveInstanceState(outState)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == RestOverlayController.ACTION_RESUME_WORKOUT) resumeWorkoutRequest++
    }
    override fun onResume() {
        super.onResume()
        RestOverlayController.setAppVisible(this, true)
    }
    override fun onStop() {
        super.onStop()
        RestOverlayController.setAppVisible(this, false)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NativeStartup(resumeWorkoutRequest: Int) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { com.xinghai.starlog.data.RoomStarLogRepository(context) }
    var ready by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val repair = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repository.importBackup(context.contentResolver.readBackup(uri))
                }
                attempt++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = e.localizedMessage ?: "备份恢复失败" }
        }
    }
    LaunchedEffect(attempt) {
        failure = null
        try { withContext(Dispatchers.IO) { repository.prepareStore() }; ready = true }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = e.localizedMessage ?: "无法读取训练数据" }
    }
    if (ready) SuperLogApp(resumeWorkoutRequest)
    else Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        failure?.let { reason -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(reason); Button(onClick = { attempt++ }) { Text("重试") }
            TextButton(onClick = { repair.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("从备份恢复") }
        } } ?: CircularProgressIndicator()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuperLogApp(resumeWorkoutRequest: Int = 0) {
    val context = LocalContext.current
    val vm: StarLogViewModel = viewModel(factory = remember { StarLogViewModel.factory(context) })
    val state by vm.snapshot.collectAsStateWithLifecycle()
    val loadError by vm.loadError.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("calendar") }
    val pageState = rememberSaveableStateHolder()
    var backupBusy by remember { mutableStateOf(false) }
    var agentSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var agentMenuOpen by remember { mutableStateOf(false) }
    var clearAgentHistory by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    var celebrationId by rememberSaveable { mutableStateOf<String?>(null) }
    var returnDate by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var overlayEnabled by remember { mutableStateOf(RestOverlayController.isEnabled(context)) }
    var overlayPermission by remember { mutableStateOf(RestOverlayController.hasPermission(context)) }
    val latestSnapshot by rememberUpdatedState(state)
    var appResumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var handledResume by rememberSaveable { mutableIntStateOf(0) }
    val providerStore = remember { AiProviderStore(context.applicationContext) }
    var providerConfig by remember { mutableStateOf(if (providerStore.isConfigured()) providerStore.read() else AiProviderConfig()) }
    val coachBusy by vm.coachBusy.collectAsStateWithLifecycle()
    val coachProgress by vm.coachProgress.collectAsStateWithLifecycle()
    vm.configureCoach(context)
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appResumed = true
                RestOverlayController.setAppVisible(context, true)
                overlayEnabled = RestOverlayController.isEnabled(context)
                overlayPermission = RestOverlayController.hasPermission(context)
                latestSnapshot?.let { RestOverlayController.sync(context, it.activeWorkout) }
            } else if (event == Lifecycle.Event.ON_PAUSE) appResumed = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state?.activeWorkout, overlayEnabled, overlayPermission, appResumed) {
        if (appResumed && state != null) RestOverlayController.sync(context, state?.activeWorkout)
    }
    LaunchedEffect(resumeWorkoutRequest, state?.activeWorkout?.id) {
        if (resumeWorkoutRequest > handledResume && state != null) {
            state?.activeWorkout?.let { page = "workout:${it.id}" }
            handledResume = resumeWorkoutRequest
        }
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        overlayPermission = RestOverlayController.hasPermission(context)
        overlayEnabled = RestOverlayController.isEnabled(context)
        if (!overlayPermission) scope.launch { snackbar.showSnackbar("未允许桌面显示，App 内休息球仍可使用") }
    }
    fun requestOverlayPermission() {
        RestOverlayController.setEnabled(context, true)
        overlayEnabled = true
        overlayPermission = RestOverlayController.hasPermission(context)
        if (!overlayPermission) {
            try { overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"))) }
            catch (_: Exception) { scope.launch { snackbar.showSnackbar("请在系统设置中允许 Super Log 显示在其他应用上层") } }
        } else latestSnapshot?.let { RestOverlayController.sync(context, it.activeWorkout) }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            backupBusy = true
            try {
                val json = vm.exportBackup()
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "无法打开备份文件" }.bufferedWriter(Charsets.UTF_8).use { it.write(json) }
                }
                snackbar.showSnackbar("备份已导出，包含训练数据和 AI 记忆")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { snackbar.showSnackbar("导出失败：${e.message}") }
            finally { backupBusy = false }
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            backupBusy = true
            try {
                val json = withContext(Dispatchers.IO) {
                    context.contentResolver.readBackup(uri)
                }
                vm.importBackup(json)
                page = "calendar"
                snackbar.showSnackbar("数据已恢复")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { snackbar.showSnackbar("恢复失败：${e.message}") }
            finally { backupBusy = false }
        }
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch { snackbar.showSnackbar(if (granted) "已允许训练通知" else "未允许通知；App 内仍会显示倒计时") }
    }
    LaunchedEffect(vm) { vm.events.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(vm) { vm.destinations.collect { destination ->
        if (destination.startsWith("celebrate:")) {
            celebrationId = destination.substringAfter(':')
            page = "calendar"
        } else page = destination
    } }
    val completed = state?.workouts?.find { it.id == celebrationId }
    LaunchedEffect(completed?.id) { if (completed != null) returnDate = completed.calendarDate }
    LaunchedEffect(state?.activeWorkout?.restEndsAt, state?.activeWorkout?.pausedAt, state?.activeWorkout?.restPausedAt, state?.settings) {
        state?.let { s -> RestNotifications.schedule(context, s.activeWorkout?.takeIf { it.pausedAt == null }?.restEndsAt, s.settings, s.activeWorkout?.restPausedAt) }
    }
    val profileDetail = page in listOf("memory", "star-agent", "agent-memory")
    val chatOpen = page == "star-agent"
    val workoutPage = page == "workout" || page.startsWith("workout:") || page.startsWith("edit-plan:")
    val calendarHero = page == "calendar"
    val showBottomNav = !profileDetail && !workoutPage
    val lightBackground = MaterialTheme.colorScheme.background.luminance() >= 0.5f
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        (view.context as? Activity)?.window?.let { window ->
            val bars = WindowCompat.getInsetsController(window, view)
            bars.isAppearanceLightStatusBars = chatOpen || lightBackground
            bars.isAppearanceLightNavigationBars = chatOpen || lightBackground
        }
    }
    BackHandler(enabled = page != "calendar") { page = if (profileDetail) "profile" else "calendar" }
    StarAmbientBackground(calendarHero = calendarHero) {
        Scaffold(
            topBar = {
                if (chatOpen) {
                    val iconColor = Color(0xFF1E293B)
                    Row(
                        Modifier.fillMaxWidth().background(Color.White)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { page = "profile" }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = iconColor)
                        }
                        Text("训练助手", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = iconColor)
                        Box {
                            IconButton(onClick = { agentMenuOpen = true }) {
                                Icon(Icons.Outlined.MoreVert, "更多菜单", tint = iconColor)
                            }
                            DropdownMenu(
                                expanded = agentMenuOpen,
                                onDismissRequest = { agentMenuOpen = false },
                                shape = RoundedCornerShape(16.dp),
                                containerColor = Color.White,
                            ) {
                                DropdownMenuItem(text = { Text("清空当前对话", color = iconColor) }, onClick = {
                                    agentMenuOpen = false
                                    clearAgentHistory = true
                                })
                                DropdownMenuItem(text = { Text("模型设置", color = iconColor) }, onClick = {
                                    agentMenuOpen = false
                                    agentSettingsOpen = true
                                })
                            }
                        }
                    }
                } else if (profileDetail) {
                    TopAppBar(
                        title = {
                            Text("长期记忆",
                                fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        },
                        navigationIcon = {
                            IconButton(onClick = { page = "profile" }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    )
                }
            },
            bottomBar = {
                if (showBottomNav) StarBottomNavigation(page, onSelect = { page = it })
            },
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = if (chatOpen) Color.White else Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                val snapshot = state
                if (snapshot == null) {
                    if (loadError == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else Column(Modifier.align(Alignment.Center).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("本机数据暂时无法打开", style = MaterialTheme.typography.titleLarge)
                        Text(loadError ?: "请重启应用后重试")
                        Text("没有删除或重置你的数据。请保留当前安装并检查存储空间。", style = MaterialTheme.typography.bodyMedium)
                    }
                } else pageState.SaveableStateProvider(if (workoutPage) "workout" else page) { when (if (workoutPage) "workout" else page) {
                    "calendar" -> CalendarScreen(snapshot.plans, snapshot.workouts, snapshot.activeWorkout,
                        snapshot.exercises, snapshot.inactiveWorkouts, vm::openPlanWorkout,
                        onEditWorkout = { page = "workout:$it" }, onCreate = vm::startNewWorkout,
                        onContinueWorkout = { page = "workout:$it" },
                        returnDate = returnDate, onReturnDateHandled = { returnDate = null }, onStartPlan = vm::openPlanWorkout)
                    "library" -> ExerciseLibraryScreen(snapshot.exercises, vm::addExercise, vm::deleteExercise)
                    "workout" -> when {
                        page.startsWith("edit-plan:") -> (listOfNotNull(snapshot.activeWorkout) + snapshot.inactiveWorkouts).find { it.planId == page.substringAfter(':') }
                        page.startsWith("workout:") -> snapshot.session(page.substringAfter(':'))
                        else -> snapshot.activeWorkout
                    }?.let { session -> key(session.id) {
                        WorkoutScreen(session, snapshot.exercises, snapshot.workouts, vm::updateWorkout,
                            onDiscard = { vm.discardWorkout(session.id) }, onAdjustRest = { ex, delta -> vm.adjustExerciseRest(session.id, ex, delta) },
                            onBack = { page = "calendar" }, onSaveAndReturn = vm::saveWorkoutAndReturn,
                            onStartWorkout = { vm.beginWorkout(session.id) }, onDeletePlan = { vm.deleteEditedPlan(session.id) },
                            onFinishWorkout = { vm.finishWorkout(session.id) })
                    } } ?: Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) { Text("暂无训练"); TextButton(onClick = { page = "calendar" }) { Text("返回日历") } }
                    "memory", "agent-memory" -> MemoryScreen(snapshot.memory, snapshot.messages, vm::remember, vm::forget, vm::clearMessages, vm::updateMemory, snapshot.coachMemory)
                    "star-agent" -> StarAgentScreen(snapshot.messages, snapshot.exercises, coachBusy,
                        providerConfig, providerStore.apiKeyConfigured(providerConfig), vm::sendCoachMessage,
                        onLeave = vm::cancelCoachRequest,
                        supportsVision = vm.supportsVisionAttachments(), progress = coachProgress,
                        pendingPlans = snapshot.pendingPlanChanges, pendingExercises = snapshot.pendingExerciseChanges,
                        onReview = vm::confirmCoachChange, onOpenSettings = { agentSettingsOpen = true },
                        settingsOpen = agentSettingsOpen,
                        onCloseSettings = { agentSettingsOpen = false },
                        onClearMessages = vm::clearMessages,
                        onSaveConfig = { config, key ->
                            withContext(Dispatchers.IO) { providerStore.save(config, key) }
                            providerConfig = config
                        },
                        onLoadModels = { config, key -> withContext(Dispatchers.IO) {
                            providerStore.models(config, key.ifBlank { providerStore.getApiKey(config) })
                        } })
                    "profile" -> ProfileScreen(snapshot, vm::saveSettings, onMemory = { page = "memory" },
                        onStarAgent = { page = "star-agent" },
                        onExport = { if (!backupBusy) export.launch("SuperLog-${LocalDate.now()}.json") },
                        onImport = { if (!backupBusy) restore.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                        onNotifications = { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        onExactAlarm = {
                            try { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) }
                            catch (_: Exception) { scope.launch { snackbar.showSnackbar("请在系统设置中允许闹钟与提醒权限") } }
                        },
                        overlayEnabled = overlayEnabled,
                        overlayPermissionGranted = overlayPermission,
                        onImportExercises = vm::importExercises,
                        onOverlayToggle = { enabled ->
                            RestOverlayController.setEnabled(context, enabled)
                            overlayEnabled = enabled
                            if (enabled) requestOverlayPermission()
                        },
                        onOverlayPermission = ::requestOverlayPermission)
                }
                }
                FloatingRestTimer(state?.activeWorkout,
                    onPause = vm::toggleRestPause, onAdjustRest = vm::adjustRest, onSkip = vm::skipRest,
                    onExpired = vm::dismissExpiredRest,
                    onReturnToWorkout = { state?.activeWorkout?.let { page = "workout:${it.id}" } },
                    showReturn = !workoutPage || (page != "workout" && page != "workout:${state?.activeWorkout?.id}" && page != "edit-plan:${state?.activeWorkout?.planId}"),
                    desktopEnabled = overlayEnabled && overlayPermission,
                    onEnableDesktop = ::requestOverlayPermission)
                if (backupBusy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
        if (completed != null) com.xinghai.starlog.ui.workout.WorkoutCelebration(completed) { celebrationId = null }
        if (chatOpen && clearAgentHistory) {
            ChatHistoryClearDialog(
                onDismiss = { clearAgentHistory = false },
                onConfirm = { vm.clearMessages() },
            )
        }
    }
}
