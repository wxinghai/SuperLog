package com.xinghai.starlog.sync

import com.xinghai.starlog.domain.TrainingPlan

/** Future transport boundary. No server, credentials or background sync is enabled today. */
interface PlanSyncGateway {
    suspend fun pull(): RemotePlans
    /** Must reject a stale base revision; adapters must never silently overwrite a newer plan. */
    suspend fun push(plans: List<TrainingPlan>, baseRevision: String): PlanPushResult
}
data class RemotePlans(val revision: String, val plans: List<TrainingPlan>)
sealed interface PlanPushResult {
    data class Saved(val revision: String) : PlanPushResult
    data class Conflict(val current: RemotePlans) : PlanPushResult
}
