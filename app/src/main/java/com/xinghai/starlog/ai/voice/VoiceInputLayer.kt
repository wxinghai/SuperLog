package com.xinghai.starlog.ai.voice

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.xinghai.starlog.ai.AiProviderStore
import com.xinghai.starlog.ai.IflytekConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun rememberVoiceInput(
    enabled: Boolean,
    iflytekConfig: IflytekConfig? = null,
    onTap: () -> Unit = {},
    onSystemDictation: () -> Unit = {},
    onResult: (VoiceResult) -> Unit,
): VoiceInputLayerState {
    val context = LocalContext.current
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val resolvedIflytek = iflytekConfig ?: remember(context) { AiProviderStore(context).readIflytek() }
    val speech = remember(resolvedIflytek) {
        IflytekSpeechInput(resolvedIflytek.appId, resolvedIflytek.apiKey, resolvedIflytek.apiSecret)
    }
    val latestResult by rememberUpdatedState(onResult)
    val latestTap by rememberUpdatedState(onTap)
    val systemDictation by rememberUpdatedState(onSystemDictation)
    val controller = remember(speech) {
        VoiceInputController(speech, scope, { latestResult(it) })
    }
    DisposableEffect(controller) { onDispose { controller.release() } }
    val voiceState by controller.state.collectAsStateWithLifecycle()

    var overlayMounted by remember { mutableStateOf(false) }
    LaunchedEffect(voiceState) {
        if (voiceState == null) {
            delay(320)
            overlayMounted = false
        }
    }

    var awaitingPermission by remember { mutableStateOf(false) }
    var showPermissionRationale by remember { mutableStateOf(false) }
    var showSettingsPrompt by remember { mutableStateOf(false) }
    var permissionAttempts by remember { mutableStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && awaitingPermission) {
            latestResult(VoiceResult.Failed("麦克风已授权，请长按麦克风按钮说话"))
            awaitingPermission = false
        } else if (!granted) {
            latestResult(VoiceResult.Failed("需要麦克风权限才能使用语音输入"))
            awaitingPermission = false
            if (permissionAttempts > 1 && context.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false) {
                showSettingsPrompt = true
            }
        }
    }
    var micOrigin by remember { mutableStateOf(Offset.Zero) }
    val screenHeightPx = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val glowHeightPx = with(density) { 300.dp.toPx() }
    var gestureBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val latestMicOrigin by rememberUpdatedState(micOrigin)
    val latestGestureBounds by rememberUpdatedState(gestureBounds)
    val latestScreenHeight by rememberUpdatedState(screenHeightPx)
    val latestScreenWidth by rememberUpdatedState(screenWidthPx)
    val latestGlowHeight by rememberUpdatedState(glowHeightPx)
    val stableEnabled by rememberUpdatedState(enabled)
    val gestureModifier = Modifier
        .onGloballyPositioned {
            micOrigin = it.positionInWindow()
            gestureBounds = androidx.compose.ui.geometry.Rect(
                Offset.Zero,
                Size(it.size.width.toFloat(), it.size.height.toFloat()),
            )
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                down.consume()
                val bounds = latestGestureBounds
                val initialPosition = down.position
                var releasedAsTap = false
                val longPressRecognized = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial)
                            .changes.firstOrNull { it.id == down.id }
                            ?: return@withTimeoutOrNull false
                        if (!change.pressed) {
                            releasedAsTap = true
                            return@withTimeoutOrNull false
                        }
                        if ((initialPosition - change.position).getDistance() > viewConfiguration.touchSlop ||
                            (bounds != null && !bounds.contains(change.position))) return@withTimeoutOrNull false
                    }
                    @Suppress("UNREACHABLE_CODE")
                    true
                } ?: true
                if (!longPressRecognized) {
                    if (releasedAsTap) latestTap()
                    return@awaitEachGesture
                }
                if (!speech.isAvailable()) {
                    while (awaitPointerEvent().changes.any { it.pressed }) Unit
                    systemDictation()
                    return@awaitEachGesture
                }
                val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (!hasPermission) {
                    awaitingPermission = true
                    val activity = context.findActivity()
                    when {
                        permissionAttempts > 0 && activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false -> showSettingsPrompt = true
                        else -> showPermissionRationale = true
                    }
                    while (awaitPointerEvent().changes.any { it.pressed }) Unit
                    return@awaitEachGesture
                }
                if (!stableEnabled) {
                    latestResult(VoiceResult.Failed("请先配置 AI 模型后再使用语音输入"))
                    while (awaitPointerEvent().changes.any { it.pressed }) Unit
                    return@awaitEachGesture
                }
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                overlayMounted = true
                controller.begin()
                if (!controller.isRecording) {
                    while (awaitPointerEvent().changes.any { it.pressed }) Unit
                    return@awaitEachGesture
                }

                var cancelled = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val position = change.position + latestMicOrigin
                    controller.onDrag(position.x, position.y, latestScreenHeight, latestScreenWidth, latestGlowHeight)
                    cancelled = position.y < latestScreenHeight - latestGlowHeight
                    if (!change.pressed) {
                        change.consume()
                        break
                    }
                    change.consume()
                }
                if (cancelled) controller.cancel() else controller.commit()
            }
        }

    if (showPermissionRationale) {
        AlertDialog(
            onDismissRequest = { showPermissionRationale = false; awaitingPermission = false },
            title = { Text("需要麦克风权限") },
            text = { Text("助手会将麦克风采集的语音发送至讯飞识别。松开后，识别结果会发送给助手。") },
            confirmButton = { TextButton(onClick = {
                showPermissionRationale = false
                permissionAttempts++
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text("继续") } },
            dismissButton = { TextButton(onClick = { showPermissionRationale = false; awaitingPermission = false }) { Text("取消") } },
        )
    }
    if (showSettingsPrompt) {
        AlertDialog(
            onDismissRequest = { showSettingsPrompt = false; awaitingPermission = false },
            title = { Text("麦克风权限已关闭") },
            text = { Text("请在系统应用设置中允许麦克风访问，然后返回继续使用语音输入。") },
            confirmButton = { TextButton(onClick = {
                showSettingsPrompt = false
                awaitingPermission = false
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)))
            }) { Text("打开设置") } },
            dismissButton = { TextButton(onClick = { showSettingsPrompt = false; awaitingPermission = false }) { Text("取消") } },
        )
    }

    return VoiceInputLayerState(gestureModifier, voiceState, overlayMounted && voiceState != null)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

data class VoiceInputLayerState(
    val gestureModifier: Modifier,
    val voiceState: VoiceUiState?,
    val overlayMounted: Boolean,
)

