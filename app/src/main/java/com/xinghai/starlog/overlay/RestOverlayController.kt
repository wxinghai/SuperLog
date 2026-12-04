package com.xinghai.starlog.overlay

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.WorkoutSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-thread contract: mark visible and sync loaded state on resume; mark hidden onStop. */
object RestOverlayController {
    const val ACTION_RESUME_WORKOUT = "com.xinghai.starlog.RESUME_WORKOUT"
    internal const val ACTION_STOP = "com.xinghai.starlog.overlay.STOP"
    private const val PREFERENCES = "rest_overlay"
    private const val ENABLED = "enabled"
    private val visible = MutableStateFlow(false)
    internal val appVisible = visible.asStateFlow()
    private var startRequested = false
    private var service: RestOverlayService? = null
    private var restartAfterDestroy = false
    private var latestStartHint: WorkoutSession? = null

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getBoolean(ENABLED, false)

    @MainThread
    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putBoolean(ENABLED, enabled).apply()
        if (!enabled) stop(context)
        // Enabling is followed by Activity.sync(latestSession), after any permission flow.
    }

    fun hasPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

    @MainThread
    fun setAppVisible(context: Context, visible: Boolean) {
        this.visible.value = visible
        if (!visible) restartAfterDestroy = false
        if (!isEnabled(context) || !hasPermission(context)) stop(context)
    }

    @MainThread
    fun sync(context: Context, session: WorkoutSession?) {
        latestStartHint = session
        if (!isEnabled(context) || !hasPermission(context)) {
            stop(context)
            return
        }
        if (!hasRest(session)) {
            restartAfterDestroy = false
            // Room is authoritative for an existing service. A delayed UI snapshot must not
            // cancel a just-committed extension or an overlay command still in flight.
            return
        }
        if (!visible.value) return
        service?.let {
            restartAfterDestroy = it.isStopping
            return
        }
        if (startRequested) return
        try {
            startRequested = true
            ContextCompat.startForegroundService(
                context.applicationContext, Intent(context, RestOverlayService::class.java),
            )
        } catch (failure: IllegalStateException) {
            startRequested = false
            Log.w("RestOverlay", "Foreground service start deferred until next resume", failure)
        } catch (failure: SecurityException) {
            startRequested = false
            Log.w("RestOverlay", "Overlay/foreground-service permission changed", failure)
        }
    }

    internal fun hasRest(session: WorkoutSession?): Boolean = session != null &&
        session.finishedAt == null && session.restEndsAt != null &&
        RestTimerEngine.remainingMs(session) > 0L

    internal fun serviceCreated(instance: RestOverlayService) {
        service = instance
        startRequested = false
    }

    internal fun serviceDestroyed(instance: RestOverlayService) {
        if (service !== instance) return // An old instance cannot clear a newer instance's state.
        service = null
        val restart = restartAfterDestroy
        restartAfterDestroy = false
        // Only replay a foreground sync made during teardown; never automatically retry failures.
        if (restart && visible.value) sync(instance.applicationContext, latestStartHint)
    }

    private fun stop(context: Context) {
        restartAfterDestroy = false
        latestStartHint = null
        service?.requestStop()
        // Do not cancel a pending start with stopService: creation/destruction can cross the next
        // enable/sync. Let the pending instance promote then check the current opt-in/permission.
        // No new start is issued while that original request is outstanding.
        if (service == null && !startRequested) {
            context.applicationContext.stopService(Intent(context, RestOverlayService::class.java))
        }
    }
}
