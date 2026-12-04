package com.xinghai.starlog.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.xinghai.starlog.domain.*
import com.xinghai.starlog.ai.AiProviderStore
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Persistent application store. Safe to construct on the main thread; all database access,
 * transforms, and JSON work run on IO. Collect [snapshots] to initialize and observe the store.
 *
 * Transforms execute exactly once against the latest committed state while holding a shared
 * process mutex and a Room transaction. They must be quick, synchronous and free of UI effects.
 * Exceptions (including validation failures) roll the entire transaction back.
 */
class RoomStarLogRepository internal constructor(private val database: StarLogDatabase, private val app: Context? = null) : StarLogRepository {
    constructor(context: Context) : this(database(context.applicationContext), context.applicationContext)

    private val dao = database.store()

    /** Opens the store once so startup reveals storage failures before the UI renders data. */
    suspend fun prepareStore() = withStore { }

    override val snapshots: Flow<StoreSnapshot> = flow {
        withStore { /* Initialize once, even when there are no collectors yet observing revisions. */ }
        emitAll(dao.observeRevision().map { withStore { readSnapshot() } })
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun update(transform: (StoreSnapshot) -> StoreSnapshot) {
        withStore {
            val before = readSnapshot()
            val after = transform(before)
            BackupCodec.validate(after)
            if (after != before) replaceSnapshot(after, before.messages)
        }
    }

    override suspend fun exportBackup(): String = withContext(Dispatchers.IO) {
        withStore {
            val backup = BackupCodec.encode(readSnapshot())
            val context = app ?: return@withStore backup
            JSONObject(backup).put("model", BackupDocuments.modelJson(AiProviderStore(context).read())).toString()
                .also { require(it.length <= BackupCodec.MAX_DOCUMENT_CHARS) { "备份超过大小限制" } }
        }
    }

    override suspend fun importBackup(json: String) {
        withContext(Dispatchers.IO) {
            // Decode and validate EVERYTHING before opening a replacement transaction, including
            // on a new install. Invalid input must not even cause a seeding write.
            val replacement = BackupDocuments.decode(json)
            mutationMutex.withLock {
                database.withTransaction { replaceSnapshot(replacement.snapshot) }
                val context = app
                val model = replacement.model
                if (context != null && model != null) AiProviderStore(context).restore(model)
            }
        }
    }

    override suspend fun searchMessages(query: String, limit: Int): List<String> {
        val terms = memorySearchTerms(query.take(500)).split(' ').filter(String::isNotBlank).take(16)
        if (terms.isEmpty()) return emptyList()
        val quoted = terms.map { "\"$it\"" }
        return withStore {
            val maxResults = limit.coerceIn(1, 20)
            val exact = dao.searchMessages(quoted.joinToString(" AND "), maxResults)
            val matches = if (exact.isNotEmpty() || terms.size == 1) exact else
                dao.searchMessages(quoted.joinToString(" OR "), maxResults)
            matches.map { row ->
                "${if (row.role == ChatRole.USER.name) "用户" else "助手"}：${row.excerpt.take(1500)}"
            }
        }
    }

    private suspend fun <T> withStore(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            database.withTransaction {
                if (dao.metadata() == null) initializeStore()
            }
            database.withTransaction { block() }
        }
    }

    private suspend fun initializeStore() {
        if (dao.metadata() == null) replaceSnapshot(StarterData.snapshot())
    }

    private suspend fun readSnapshot(): StoreSnapshot {
        val planExercises = dao.planExercises().groupBy { it.planId }
        val workoutExercises = dao.workoutExercises().groupBy { it.workoutId }
        val sets = dao.workoutSets().groupBy { it.workoutExerciseId }
        val sessions = dao.workouts().map { row ->
            row to WorkoutSession(
                id = row.id, planId = row.planId, name = row.name, startedAt = row.startedAt,
                calendarDate = row.calendarDate,
                finishedAt = row.finishedAt, pausedAt = row.pausedAt, restPausedAt = row.restPausedAt,
                pausedDurationMs = row.pausedDurationMs, restEndsAt = row.restEndsAt, notes = row.notes,
                hasStarted = row.hasStarted,
                exercises = workoutExercises[row.id].orEmpty().map { exercise ->
                    WorkoutExercise(
                        id = exercise.id, exerciseId = exercise.exerciseId, name = exercise.name,
                        trackingType = TrackingType.valueOf(exercise.trackingType), restSeconds = exercise.restSeconds,
                        weightUnit = WeightUnit.valueOf(exercise.weightUnit),
                        sets = sets[exercise.id].orEmpty().map {
                            WorkoutSet(it.id, it.weightKg, it.reps, it.seconds, it.completed, it.completedAt, it.rpe)
                        },
                    )
                },
            )
        }
        val settings = checkNotNull(dao.settings()) { "Initialized store is missing its settings" }
        val assistantState = dao.assistantState()
        val pendingChanges = assistantState?.pendingChangesJson?.let(AssistantStateCodec::decode)
        return StoreSnapshot(
            exercises = dao.exercises().map {
                Exercise(it.id, it.name, it.muscle, it.equipment, it.instructions,
                    TrackingType.valueOf(it.trackingType), it.imageUri, it.custom)
            },
            plans = dao.plans().map { plan ->
                TrainingPlan(plan.id, plan.name, plan.notes,
                    planExercises[plan.id].orEmpty().map {
                        PlanExercise(it.id, it.exerciseId, it.sets, it.reps, it.weightKg, it.seconds, it.restSeconds,
                            BackupCodec.decodeTargets(it.targetsJson), WeightUnit.valueOf(it.weightUnit))
                    }, plan.scheduledDate, plan.updatedAt)
            },
            workouts = sessions.filter { it.second.finishedAt != null }.map { it.second },
            inactiveWorkouts = sessions.filter { !it.first.active && it.second.finishedAt == null }.map { it.second },
            activeWorkout = sessions.singleOrNull { it.first.active }?.second,
            settings = UserSettings(settings.defaultRestSeconds, settings.restSound, settings.restVibration),
            memory = dao.memory().map { MemoryNote(
                id = it.id, content = it.content, updatedAt = it.updatedAt,
                kind = it.kind,
                key = it.memoryKey,
            ) },
            messages = dao.messages().map { m ->
                val attachments = m.attachmentsJson.ifEmpty { buildString {
                    var start = 1
                    do {
                        val chunk = dao.attachmentChunk(m.id, start)
                        append(chunk)
                        val count = chunk.codePointCount(0, chunk.length)
                        start += count
                    } while (count == 240000)
                } }
                ChatMessage(m.id, ChatRole.valueOf(m.role), m.content, m.createdAt, AssistantStateCodec.decodeAttachments(attachments))
            },
            coachMemory = assistantState?.coachMemory.orEmpty(),
            coachMemoryThroughMessageId = assistantState?.coachMemoryThroughMessageId?.ifBlank { null },
            conversationSummary = assistantState?.conversationSummary.orEmpty(),
            summaryThrough = assistantState?.summaryThrough ?: 0L,
            pendingPlanChanges = pendingChanges?.plans.orEmpty(),
            pendingExerciseChanges = pendingChanges?.exercises.orEmpty(),
        )
    }

    /** Caller holds the mutex and transaction. A single revision change invalidates observers. */
    private suspend fun replaceSnapshot(snapshot: StoreSnapshot, previousMessages: List<ChatMessage>? = null) {
        val revision = (dao.metadata()?.revision ?: 0L) + 1L
        dao.clearPlans()
        dao.clearWorkouts()
        dao.clearExercises()
        dao.clearMemory()
        dao.insertExercises(snapshot.exercises.mapIndexed { index, it ->
            ExerciseEntity(it.id, index, it.name, it.muscle, it.equipment, it.instructions,
                it.trackingType.name, it.imageUri, it.custom)
        })
        dao.insertPlans(snapshot.plans.mapIndexed { index, it ->
            PlanEntity(it.id, index, it.name, it.notes, it.updatedAt, it.scheduledDate)
        })
        dao.insertPlanExercises(snapshot.plans.flatMap { plan ->
            plan.exercises.mapIndexed { index, it ->
                PlanExerciseEntity(it.id, plan.id, index, it.exerciseId, it.sets,
                    it.reps, it.weightKg, it.seconds, it.restSeconds, BackupCodec.encodeTargets(it.targets), it.weightUnit.name)
            }
        })
        val sessions = snapshot.workouts + snapshot.inactiveWorkouts + listOfNotNull(snapshot.activeWorkout)
        dao.insertWorkouts(sessions.mapIndexed { index, it ->
            WorkoutEntity(it.id, index, it.id == snapshot.activeWorkout?.id, it.planId, it.name,
                it.startedAt, it.finishedAt, it.pausedAt, it.pausedDurationMs, it.restEndsAt, it.notes, it.calendarDate, it.restPausedAt, it.hasStarted)
        })
        dao.insertWorkoutExercises(sessions.flatMap { session ->
            session.exercises.mapIndexed { index, it ->
                WorkoutExerciseEntity(it.id, session.id, index, it.exerciseId, it.name,
                    it.trackingType.name, it.restSeconds, it.weightUnit.name)
            }
        })
        dao.insertWorkoutSets(sessions.flatMap { session ->
            session.exercises.flatMap { exercise ->
                exercise.sets.mapIndexed { index, it ->
                    WorkoutSetEntity(it.id, exercise.id, index, it.weightKg, it.reps,
                        it.seconds, it.completed, it.completedAt, it.rpe)
                }
            }
        })
        dao.putSettings(SettingsEntity(defaultRestSeconds = snapshot.settings.defaultRestSeconds,
            restSound = snapshot.settings.restSound, restVibration = snapshot.settings.restVibration))
        dao.insertMemory(snapshot.memory.mapIndexed { index, it ->
            MemoryEntity(it.id, index, it.content, it.updatedAt, it.kind, it.key)
        })
        replaceMessages(snapshot.messages, previousMessages)
        dao.putAssistantState(AssistantStateEntity(coachMemory = snapshot.coachMemory,
            conversationSummary = snapshot.conversationSummary, summaryThrough = snapshot.summaryThrough,
            pendingChangesJson = AssistantStateCodec.encode(AssistantStateCodec.PendingChanges(
                plans = snapshot.pendingPlanChanges, exercises = snapshot.pendingExerciseChanges,
            )), coachMemoryThroughMessageId = snapshot.coachMemoryThroughMessageId.orEmpty()))
        dao.putMetadata(StoreMetadata(revision = revision))
    }

    private suspend fun replaceMessages(messages: List<ChatMessage>, previous: List<ChatMessage>?) {
        val appendOnly = previous != null && previous.size <= messages.size &&
            messages.subList(0, previous.size) == previous
        val start = if (appendOnly) checkNotNull(previous).size else {
            dao.clearMessageSearch()
            dao.clearMessages()
            0
        }
        val newMessages = messages.drop(start)
        if (newMessages.isEmpty()) return
        dao.insertMessages(newMessages.mapIndexed { index, message ->
            MessageEntity(message.id, start + index, message.role.name, message.content,
                message.createdAt, AssistantStateCodec.encodeAttachments(message.attachments))
        })
        newMessages.forEach { message -> dao.indexChatMessageSearch(message.id, memorySearchTerms(message.content)) }
    }

    companion object {
        const val DATABASE_NAME = "starlog.db"
        internal val migrations = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
            MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
            MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14)
        // Shared even by separately constructed repositories; no per-instance stale state cache.
        private val mutationMutex = Mutex()
        @Volatile private var instance: StarLogDatabase? = null
        private fun database(context: Context): StarLogDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context, StarLogDatabase::class.java, DATABASE_NAME)
                .addMigrations(*migrations)
                // Deliberately no destructive fallback.
                .build().also { instance = it }
        }
    }
}
