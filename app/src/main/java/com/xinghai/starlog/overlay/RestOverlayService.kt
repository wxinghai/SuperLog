package com.xinghai.starlog.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.xinghai.starlog.MainActivity
import com.xinghai.starlog.data.RoomStarLogRepository
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.StoreSnapshot
import com.xinghai.starlog.domain.WorkoutSession
import com.xinghai.starlog.notifications.RestNotifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Owns its own Room observation; Activity snapshots are only a foreground start hint. */
class RestOverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var repository: RoomStarLogRepository
    private var window: RestOverlayWindow? = null
    private var latest: StoreSnapshot? = null
    private var observing = false
    private var observationVersion = 0L
    private var pendingMutations = 0
    internal val isStopping: Boolean get() = stopping
    private var stopping = false
    private var notificationKey: Triple<Long, Boolean, Boolean>? = null

    override fun onCreate() {
        super.onCreate()
        RestOverlayController.serviceCreated(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    internal fun requestStop() { finishOverlay() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == RestOverlayController.ACTION_STOP) {
            RestOverlayController.setEnabled(this, false)
            finishOverlay()
            return START_NOT_STICKY
        }
        // Every accepted FGS start must promote promptly, even if teardown crossed its delivery.
        try {
            createChannel()
            startForeground(NOTIFICATION_ID, notification(latest?.activeWorkout), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } catch (failure: SecurityException) {
            Log.w(TAG, "Foreground service permission changed", failure)
            finishOverlay()
            return START_NOT_STICKY
        } catch (failure: IllegalStateException) {
            Log.w(TAG, "Foreground service no longer permitted", failure)
            finishOverlay()
            return START_NOT_STICKY
        }
        if (stopping || !allowed()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            finishOverlay()
            return START_NOT_STICKY
        }
        if (!observing) {
            observing = true
            repository = RoomStarLogRepository(this)
            scope.launch {
                try {
                    repository.snapshots.collect { snapshot ->
                        observationVersion++
                        latest = snapshot
                        schedule(snapshot)
                        render()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.e(TAG, "Cannot observe rest timer", failure)
                    finishOverlay()
                }
            }
            scope.launch { RestOverlayController.appVisible.collect { render() } }
            scope.launch {
                while (isActive && !stopping) {
                    if (!allowed()) {
                        finishOverlay()
                        break
                    }
                    val session = latest?.activeWorkout
                    if (session != null && RestTimerEngine.remainingMs(session) <= 0L && pendingMutations == 0) {
                        // Hide immediately; a stalled Room/effects lock must not leave an expired
                        // bubble on screen while we verify whether the service should stop.
                        window?.hide()
                        try {
                            val version = observationVersion
                            val snapshot = withTimeout(EXPIRY_CHECK_TIMEOUT_MS) {
                                RestNotifications.notifyLatest(this@RestOverlayService)
                            }
                            // A collector update or queued tap during the suspending read wins.
                            // Never stop using a snapshot older than a just-observed extension.
                            if (pendingMutations == 0 && observationVersion == version) {
                                latest = snapshot
                                if (!RestOverlayController.hasRest(snapshot.activeWorkout)) {
                                    finishOverlay()
                                    break
                                }
                            }
                            schedule(snapshot)
                        } catch (timeout: TimeoutCancellationException) {
                            Log.w(TAG, "Rest expiry verification timed out", timeout)
                            // Reconciliation belongs to the process, so it can finish after this
                            // service exits. Preserve any command/new rest observed during IO.
                            latest?.let { schedule(it) }
                            if (pendingMutations == 0 && !RestOverlayController.hasRest(latest?.activeWorkout)) {
                                finishOverlay()
                                break
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            Log.e(TAG, "Cannot check rest expiry", failure)
                            finishOverlay()
                            break
                        }
                    }
                    render()
                    delay(250L)
                }
            }
        }
        // User must return to a resumed Activity to restart after process death or an OS stop.
        return START_NOT_STICKY
    }

    private fun schedule(snapshot: StoreSnapshot) {
        val session = snapshot.activeWorkout?.takeIf { it.finishedAt == null && it.pausedAt == null }
        RestNotifications.schedule(this, session?.restEndsAt, snapshot.settings, session?.restPausedAt)
    }

    private fun allowed() = RestOverlayController.isEnabled(this) && RestOverlayController.hasPermission(this)

    private fun render() {
        if (stopping) return
        if (!allowed()) { finishOverlay(); return }
        val snapshot = latest ?: return
        val session = snapshot.activeWorkout
        if (session == null || session.finishedAt != null || session.restEndsAt == null) {
            window?.hide()
            if (pendingMutations == 0) finishOverlay()
            return
        }
        // Expiry is handled by the coroutine after checking the latest committed snapshot.
        if (RestOverlayController.appVisible.value || RestTimerEngine.remainingMs(session) <= 0L) {
            window?.hide()
        } else {
            try {
                val overlay = window ?: RestOverlayWindow(
                    this, onAction = ::mutate, onReturn = ::returnToTraining,
                    onFailure = { finishOverlay() },
                ).also { window = it }
                overlay.show(session)
            } catch (failure: RuntimeException) {
                Log.w(TAG, "Overlay display is no longer available", failure)
                finishOverlay()
                return
            }
        }
        if (stopping) return // A failed window operation may have stopped the service above.
        val paused = session.restPausedAt != null || session.pausedAt != null
        val seconds = (RestTimerEngine.remainingMs(session) + 999L) / 1000L
        val manager = getSystemService(NotificationManager::class.java)
        val key = Triple(seconds, paused, manager.areNotificationsEnabled())
        if (notificationKey != key) {
            notificationKey = key
            try {
                manager.notify(NOTIFICATION_ID, notification(session))
            } catch (_: SecurityException) { /* Notification permission can change independently. */ }
        }
    }

    private fun mutate(action: RestOverlayWindow.Action) {
        if (stopping) return
        val expectedSession = latest?.activeWorkout?.id ?: return
        // Increment synchronously on the tap, before dispatch/Room suspension. Expiry cannot
        // cancel a valid command simply because its transaction crosses the deadline.
        pendingMutations++
        scope.launch {
            try {
                repository.update { snapshot ->
                    applyRestOverlayAction(snapshot, expectedSession, action, System.currentTimeMillis())
                }
                // Do not wait for a possibly delayed Room invalidation to see our committed edit.
                val version = observationVersion
                val committed = repository.snapshots.first()
                if (observationVersion == version) latest = committed
                schedule(committed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.e(TAG, "Could not update rest timer", failure)
                Toast.makeText(this@RestOverlayService, "休息计时未更新，请返回训练重试", Toast.LENGTH_SHORT).show()
            } finally {
                pendingMutations--
                render()
            }
        }
    }

    private fun returnToTraining() {
        try {
            startActivity(resumeIntent())
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Could not return to training", failure)
            Toast.makeText(this, "请点击通知返回训练", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resumeIntent() = Intent(this, MainActivity::class.java)
        .setAction(RestOverlayController.ACTION_RESUME_WORKOUT)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "休息悬浮计时器", NotificationManager.IMPORTANCE_LOW).apply {
                description = "在其他应用上显示本次训练的休息计时器，可随时关闭"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
    }

    private fun notification(session: WorkoutSession?): Notification {
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, NOTIFICATION_ID, resumeIntent(), immutable)
        val stop = PendingIntent.getService(this, NOTIFICATION_ID,
            Intent(this, RestOverlayService::class.java).setAction(RestOverlayController.ACTION_STOP), immutable)
        val paused = session?.let { it.restPausedAt != null || it.pausedAt != null } == true
        val seconds = session?.let { (RestTimerEngine.remainingMs(it) + 999L) / 1000L }
        val text = if (seconds == null) "正在读取休息计时" else
            "${if (paused) "已暂停 · " else ""}${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')} · 点击返回训练"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Super Log · 休息计时")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭悬浮计时器", stop)
            .build()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window?.configurationChanged()
        render()
    }

    private fun finishOverlay() {
        if (stopping) return
        stopping = true
        window?.hide()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        window?.hide()
        window = null
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Finish destroying before replaying any foreground sync queued during teardown.
        super.onDestroy()
        RestOverlayController.serviceDestroyed(this)
        // Keep the latest alarm: disabling the overlay does not cancel the user's rest.
    }

    companion object {
        private const val TAG = "RestOverlay"
        private const val CHANNEL = "rest_overlay_service"
        private const val NOTIFICATION_ID = 4102
        private const val EXPIRY_CHECK_TIMEOUT_MS = 5_000L
    }
}

/** Applied to the latest Room value so successive taps do not replace each other's edits. */
internal fun applyRestOverlayAction(
    snapshot: StoreSnapshot,
    expectedSession: String,
    action: RestOverlayWindow.Action,
    now: Long,
): StoreSnapshot {
    val session = snapshot.activeWorkout
    if (session == null || session.id != expectedSession || session.finishedAt != null || session.restEndsAt == null) {
        return snapshot
    }
    val updated = when (action) {
        RestOverlayWindow.Action.PAUSE -> RestTimerEngine.togglePause(session, now = now)
        RestOverlayWindow.Action.DECREASE -> RestTimerEngine.adjustActiveRest(session, deltaSeconds = -10, now = now)
        RestOverlayWindow.Action.INCREASE -> RestTimerEngine.adjustActiveRest(session, deltaSeconds = 10, now = now)
        RestOverlayWindow.Action.SKIP -> RestTimerEngine.skip(session)
    }
    return snapshot.copy(activeWorkout = updated)
}
