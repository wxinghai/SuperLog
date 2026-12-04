package com.xinghai.starlog.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.xinghai.starlog.MainActivity
import com.xinghai.starlog.data.RoomStarLogRepository
import com.xinghai.starlog.domain.StoreSnapshot
import com.xinghai.starlog.domain.UserSettings
import com.xinghai.starlog.overlay.RestOverlayController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** All alarm/notification effects are serialized and reconciled against current Room state. */
object RestNotifications {
    private const val REQUEST = 4101
    private const val PREFERENCES = "rest_alarm"
    internal const val ACTION_ALARM = "com.xinghai.starlog.notifications.REST_ALARM"
    internal const val EXTRA_DEADLINE = "deadline"
    internal const val EXTRA_SESSION = "session"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = Channel<Context>(Channel.CONFLATED)
    private val effects = Mutex()
    private data class Key(val sessionId: String, val deadline: Long) {
        val token: String get() = "$sessionId:$deadline"
    }
    private data class Target(val key: Key?, val settings: UserSettings)
    private data class Scheduled(val target: Target, val exact: Boolean)
    private var scheduled: Scheduled? = null // Guarded by effects, including all preferences below.

    init {
        scope.launch {
            for (context in requests) {
                try { notifyLatest(context) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { Log.w("RestNotifications", "Could not reconcile reminder", failure) }
            }
        }
    }

    /**
     * Call with all rest fields as effect keys. Arguments are change hints: a stale Activity or
     * service collector cannot overwrite newer Room state. The actual paused state, deadline and
     * settings are read on IO. Conflation retains a change arriving during an in-flight read.
     */
    @Suppress("UNUSED_PARAMETER")
    fun schedule(context: Context, endsAt: Long?, settings: UserSettings, restPausedAt: Long? = null) {
        requests.trySend(context.applicationContext)
    }

    private fun target(snapshot: StoreSnapshot): Target {
        val session = snapshot.activeWorkout?.takeIf {
            it.finishedAt == null && it.pausedAt == null && it.restPausedAt == null
        }
        val key = session?.restEndsAt?.let { Key(session.id, it) }
        return Target(key, snapshot.settings)
    }

    /**
     * Returns a checked snapshot for the service's expiry decision. Publication cannot be atomic
     * with another component's Room transaction: re-read after the OS side effect and reconcile
     * any superseding pause/skip/extension before returning. Never perform effects in update().
     */
    suspend fun notifyLatest(
        context: Context,
        expectedDeadline: Long? = null,
        expectedSessionId: String? = null,
    ): StoreSnapshot = withContext(Dispatchers.IO) {
        effects.withLock {
            val repository = RoomStarLogRepository(context)
            var snapshot = repository.snapshots.first()
            // Bounded retry under heavy edits; the conflated queue will process later changes.
            repeat(4) {
                val current = target(snapshot)
                applySchedule(context, current)
                val key = current.key
                if (key != null && key.deadline <= System.currentTimeMillis() &&
                    (expectedDeadline == null || expectedDeadline == key.deadline) &&
                    (expectedSessionId == null || expectedSessionId == key.sessionId)) {
                    publish(context, key, current.settings)
                }
                val checked = repository.snapshots.first()
                if (target(checked) == current) return@withLock checked
                snapshot = checked
            }
            // Do not leave a known-stale delivered notification or alarm after the retry bound.
            applySchedule(context, target(snapshot))
            requests.trySend(context.applicationContext)
            snapshot
        }
    }

    private fun alarmIntent(context: Context) = Intent(context, RestAlarmReceiver::class.java).setAction(ACTION_ALARM)

    private fun cancelAlarm(context: Context, alarm: AlarmManager) {
        // Looking up a cancellation token must not rewrite extras of an alarm already in flight.
        PendingIntent.getBroadcast(context, REQUEST, alarmIntent(context),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let(alarm::cancel)
        // Cancel pre-overlay/version-1 alarms, whose explicit intent had no action.
        PendingIntent.getBroadcast(context, REQUEST, Intent(context, RestAlarmReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let(alarm::cancel)
    }

    private fun applySchedule(context: Context, target: Target) {
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val key = target.key
        val token = key?.token
        val manager = context.getSystemService(NotificationManager::class.java)
        val delivered = prefs.getString("deliveredToken", null)
        if (delivered != null && delivered != token) {
            manager.cancel(REQUEST)
            prefs.edit().remove("deliveredToken").apply()
        }
        val alarm = context.getSystemService(AlarmManager::class.java)
        val exact = alarm.canScheduleExactAlarms()
        val signature = Scheduled(target, exact)
        if (scheduled == signature) return
        cancelAlarm(context, alarm)
        if (key == null) {
            prefs.edit().remove("armedToken").putLong("endsAt", 0L).apply()
            scheduled = signature
            return
        }
        // Keep a delivered notification for this same rest even on repeated schedules/settings
        // changes or process restart. Merely observing an old expired rest must not alert anew.
        val now = System.currentTimeMillis()
        if (key.deadline <= now) {
            scheduled = signature
            return
        }
        val operation = PendingIntent.getBroadcast(context, REQUEST,
            alarmIntent(context).putExtra(EXTRA_DEADLINE, key.deadline).putExtra(EXTRA_SESSION, key.sessionId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        prefs.edit().putString("armedToken", token).putLong("endsAt", key.deadline).apply()
        var exactScheduled = false
        if (exact) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, key.deadline, operation)
                exactScheduled = true
            } catch (_: SecurityException) { /* Revoked between check and scheduling. */ }
        }
        try {
            if (!exactScheduled) alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, key.deadline, operation)
            // Do not suppress retries if exact access changed during this attempt.
            scheduled = if (exact && !exactScheduled) null else signature
        } catch (failure: SecurityException) {
            scheduled = null
            Log.w("RestNotifications", "Alarm scheduling permission changed", failure)
        }
    }

    private fun channel(settings: UserSettings) = when {
        settings.restSound && settings.restVibration -> "rest_sound_vibrate"
        settings.restSound -> "rest_sound"
        settings.restVibration -> "rest_vibrate"
        else -> "rest_silent"
    }

    private fun publish(context: Context, key: Key, settings: UserSettings) {
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (prefs.getString("armedToken", null) != key.token ||
            prefs.getString("deliveredToken", null) == key.token) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !manager.areNotificationsEnabled()) {
            if (RestOverlayController.appVisible.value && System.currentTimeMillis() - key.deadline < 5_000L) {
                if (settings.restSound) {
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    RingtoneManager.getRingtone(context, uri)?.play()
                }
                if (settings.restVibration) {
                    context.getSystemService(VibratorManager::class.java).defaultVibrator
                        .vibrate(VibrationEffect.createOneShot(220, VibrationEffect.DEFAULT_AMPLITUDE))
                }
                prefs.edit().putString("deliveredToken", key.token).apply()
            }
            return
        }
        val channelId = channel(settings)
        try {
            manager.createNotificationChannel(NotificationChannel(channelId, "训练休息提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "组间休息结束后提醒你继续训练"
                enableVibration(settings.restVibration)
                if (!settings.restSound) setSound(null, null)
            })
            if (manager.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE) return
            val open = PendingIntent.getActivity(context, REQUEST,
                Intent(context, MainActivity::class.java)
                    .setAction(RestOverlayController.ACTION_RESUME_WORKOUT)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("休息结束，准备下一组")
                .setContentText("打开 Super Log，继续本次训练")
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER).build()
            manager.notify(REQUEST, notification)
            // A denied/revoked permission must not consume the delivery before a successful post.
            prefs.edit().putString("deliveredToken", key.token).apply()
        } catch (_: SecurityException) { /* Permission was revoked after the checks. */ }
    }
}

class RestAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RestNotifications.ACTION_ALARM) return
        val deadline = intent.getLongExtra(RestNotifications.EXTRA_DEADLINE, 0L)
        val sessionId = intent.getStringExtra(RestNotifications.EXTRA_SESSION) ?: return
        if (deadline <= 0L) return
        val result = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(8_000L) { RestNotifications.notifyLatest(app, deadline, sessionId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("RestNotifications", "Could not verify rest reminder", failure)
            } finally { result.finish() }
        }
    }
}
