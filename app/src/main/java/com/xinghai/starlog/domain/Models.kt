package com.xinghai.starlog.domain

import kotlinx.coroutines.flow.Flow
import java.util.UUID
import java.time.LocalDate

fun newId(): String = UUID.randomUUID().toString()

enum class TrackingType { REPS, TIME }
enum class WeightUnit { KG, LBS }

// Persisted measurements include older records outside the editor's single-set input limits.
internal val storedWeightKgRange = 0.0..1_000_000.0
internal val storedRepRange = 0..1_000_000
internal val storedSecondsRange = 0..31_536_000

data class PlanSet(val weightKg: Double, val reps: Int, val seconds: Int, val rpe: Double? = null)
data class Exercise(
    val id: String,
    val name: String,
    val muscle: String,
    val equipment: String,
    val instructions: String,
    val trackingType: TrackingType = TrackingType.REPS,
    val imageUri: String? = null,
    val custom: Boolean = false,
)
data class PlanExercise(
    val id: String = newId(),
    val exerciseId: String,
    val sets: Int = 3,
    val reps: Int = 10,
    val weightKg: Double = 0.0,
    val seconds: Int = 30,
    val restSeconds: Int = 90,
    val targets: List<PlanSet> = emptyList(),
    val weightUnit: WeightUnit = WeightUnit.KG,
) {
    fun setTargets(): List<PlanSet> = targets.ifEmpty { List(sets) { PlanSet(weightKg, reps, seconds) } }
}
data class TrainingPlan(
    val id: String = newId(),
    val name: String,
    val notes: String = "",
    val exercises: List<PlanExercise> = emptyList(),
    val scheduledDate: String = LocalDate.now().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
)
data class WorkoutSet(
    val id: String = newId(),
    val weightKg: Double = 0.0,
    val reps: Int = 10,
    val seconds: Int = 30,
    val completed: Boolean = false,
    val completedAt: Long? = null,
    val rpe: Double? = null,
)
data class WorkoutExercise(
    val id: String = newId(),
    val exerciseId: String,
    val name: String,
    val trackingType: TrackingType = TrackingType.REPS,
    val restSeconds: Int = 90,
    val sets: List<WorkoutSet> = emptyList(),
    val weightUnit: WeightUnit = WeightUnit.KG,
)
data class WorkoutSession(
    val id: String = newId(),
    val planId: String? = null,
    val name: String,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    val pausedAt: Long? = null,
    val pausedDurationMs: Long = 0,
    val restEndsAt: Long? = null,
    val notes: String = "",
    val exercises: List<WorkoutExercise> = emptyList(),
    val calendarDate: String = LocalDate.now().toString(),
    val restPausedAt: Long? = null,
    val hasStarted: Boolean = true,
)
data class UserSettings(
    val defaultRestSeconds: Int = 90,
    val restSound: Boolean = true,
    val restVibration: Boolean = true,
)
data class MemoryNote(
    val id: String = newId(),
    val content: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val kind: String = "",
    val key: String = "",
)
enum class ChatRole { USER, ASSISTANT }
data class ChatAttachment(
    val name: String,
    val mimeType: String,
    val markdownText: String? = null,
    val imageBase64: String? = null,
    val serviceName: String? = null,
    val sendToModel: Boolean = true,
)
data class ChatMessage(
    val id: String = newId(),
    val role: ChatRole,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val attachments: List<ChatAttachment> = emptyList(),
)
data class PendingPlanChange(
    val id: String = newId(),
    val kind: PlanChangeKind,
    val plan: TrainingPlan,
    val previousPlan: TrainingPlan? = null,
    val expectedUpdatedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)
enum class PlanChangeKind { CREATE, UPDATE, DELETE }
enum class ExerciseChangeKind { CREATE, UPDATE, DELETE }
data class PendingExerciseChange(
    val id: String = newId(),
    val kind: ExerciseChangeKind,
    val exercise: Exercise,
    val previousExercise: Exercise? = null,
    val createdAt: Long = System.currentTimeMillis(),
)
data class StoreSnapshot(
    val exercises: List<Exercise> = emptyList(),
    val plans: List<TrainingPlan> = emptyList(),
    val workouts: List<WorkoutSession> = emptyList(),
    val activeWorkout: WorkoutSession? = null,
    val settings: UserSettings = UserSettings(),
    val memory: List<MemoryNote> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val coachMemory: String = "",
    val coachMemoryThroughMessageId: String? = null,
    val conversationSummary: String = "",
    val summaryThrough: Long = 0,
    val pendingPlanChanges: List<PendingPlanChange> = emptyList(),
    val pendingExerciseChanges: List<PendingExerciseChange> = emptyList(),
    val inactiveWorkouts: List<WorkoutSession> = emptyList(),
) {
    fun session(id: String): WorkoutSession? = activeWorkout?.takeIf { it.id == id }
        ?: inactiveWorkouts.find { it.id == id } ?: workouts.find { it.id == id }
}

/** A transaction transforms the latest snapshot, preventing lost concurrent UI updates. */
interface CoachRepository {
    val snapshots: Flow<StoreSnapshot>
    suspend fun update(transform: (StoreSnapshot) -> StoreSnapshot)
    suspend fun searchMessages(query: String, limit: Int = 8): List<String>
}

interface StarLogRepository : CoachRepository {
    suspend fun exportBackup(): String
    /** Validate the entire document before atomically replacing any local data. */
    suspend fun importBackup(json: String)
}
