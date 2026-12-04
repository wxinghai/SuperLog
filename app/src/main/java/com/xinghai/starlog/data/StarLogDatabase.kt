package com.xinghai.starlog.data

import androidx.room.*
import androidx.room.Fts4
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "store_metadata")
internal data class StoreMetadata(@PrimaryKey val id: Int = 1, val revision: Long)

internal val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS native_migration (id INTEGER NOT NULL, legacyStorageOnly INTEGER NOT NULL, pendingModel TEXT, PRIMARY KEY(id))")
    }
}

/** v12 kept a marker for the retired legacy-webview import; nothing reads it any more. */
internal val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS native_migration")
    }
}

/** Remove unused built-in starter exercises so the library can be populated by the user or AI. */
internal val MIGRATION_13_14 = object : androidx.room.migration.Migration(13, 14) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            """
            DELETE FROM exercises
            WHERE custom = 0
              AND id NOT IN (SELECT DISTINCT exerciseId FROM plan_exercises)
              AND id NOT IN (
                  SELECT DISTINCT we.exerciseId
                  FROM workout_exercises we
                  INNER JOIN workouts w ON w.id = we.workoutId
                  WHERE w.finishedAt IS NULL
              )
            """.trimIndent(),
        )
        db.execSQL("UPDATE store_metadata SET revision = revision + 1")
    }
}

@Entity(tableName = "exercises")
internal data class ExerciseEntity(
    @PrimaryKey val id: String, val position: Int, val name: String, val muscle: String,
    val equipment: String, val instructions: String, val trackingType: String,
    val imageUri: String?, val custom: Boolean,
)

@Entity(tableName = "plans")
internal data class PlanEntity(
    @PrimaryKey val id: String, val position: Int, val name: String, val notes: String,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "'1970-01-01'") val scheduledDate: String,
)

@Entity(
    tableName = "plan_exercises",
    foreignKeys = [ForeignKey(entity = PlanEntity::class, parentColumns = ["id"],
        childColumns = ["planId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("planId")],
)
internal data class PlanExerciseEntity(
    @PrimaryKey val id: String, val planId: String, val position: Int, val exerciseId: String,
    val sets: Int, val reps: Int, val weightKg: Double, val seconds: Int, val restSeconds: Int,
    @ColumnInfo(defaultValue = "'[]'") val targetsJson: String = "[]",
    @ColumnInfo(defaultValue = "'KG'") val weightUnit: String = "KG",
)

@Entity(tableName = "workouts")
internal data class WorkoutEntity(
    @PrimaryKey val id: String, val position: Int, val active: Boolean, val planId: String?,
    val name: String, val startedAt: Long, val finishedAt: Long?, val pausedAt: Long?,
    val pausedDurationMs: Long, val restEndsAt: Long?, val notes: String,
    @ColumnInfo(defaultValue = "'1970-01-01'") val calendarDate: String,
    val restPausedAt: Long? = null,
    @ColumnInfo(defaultValue = "1") val hasStarted: Boolean = true,
)

@Entity(
    tableName = "workout_exercises",
    foreignKeys = [ForeignKey(entity = WorkoutEntity::class, parentColumns = ["id"],
        childColumns = ["workoutId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("workoutId")],
)
internal data class WorkoutExerciseEntity(
    @PrimaryKey val id: String, val workoutId: String, val position: Int, val exerciseId: String,
    val name: String, val trackingType: String, val restSeconds: Int,
    @ColumnInfo(defaultValue = "'KG'") val weightUnit: String = "KG",
)

@Entity(
    tableName = "workout_sets",
    foreignKeys = [ForeignKey(entity = WorkoutExerciseEntity::class, parentColumns = ["id"],
        childColumns = ["workoutExerciseId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("workoutExerciseId")],
)
internal data class WorkoutSetEntity(
    @PrimaryKey val id: String, val workoutExerciseId: String, val position: Int,
    val weightKg: Double, val reps: Int, val seconds: Int, val completed: Boolean,
    val completedAt: Long?,
    val rpe: Double? = null,
)

@Entity(tableName = "settings")
internal data class SettingsEntity(
    @PrimaryKey val id: Int = 1, val defaultRestSeconds: Int, val restSound: Boolean,
    val restVibration: Boolean,
)

@Entity(tableName = "memory_notes")
internal data class MemoryEntity(
    @PrimaryKey val id: String, val position: Int, val content: String, val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val kind: String = "",
    @ColumnInfo(defaultValue = "''") val memoryKey: String = "",
)

@Entity(tableName = "chat_messages")
internal data class MessageEntity(
    @PrimaryKey val id: String, val position: Int, val role: String, val content: String,
    val createdAt: Long, @ColumnInfo(defaultValue = "'[]'") val attachmentsJson: String = "[]",
)

@Entity(tableName = "assistant_state")
internal data class AssistantStateEntity(
    @PrimaryKey val id: Int = 1,
    val coachMemory: String,
    val conversationSummary: String,
    val summaryThrough: Long,
    val pendingChangesJson: String,
    @ColumnInfo(defaultValue = "''") val coachMemoryThroughMessageId: String = "",
)

@Dao
internal interface StarLogDao {
    @Query("SELECT * FROM store_metadata WHERE id = 1")
    suspend fun metadata(): StoreMetadata?
    @Query("SELECT revision FROM store_metadata WHERE id = 1")
    fun observeRevision(): Flow<Long?>
    @Query("SELECT * FROM exercises ORDER BY position")
    suspend fun exercises(): List<ExerciseEntity>
    @Query("SELECT * FROM plans ORDER BY position")
    suspend fun plans(): List<PlanEntity>
    @Query("SELECT * FROM plan_exercises ORDER BY position")
    suspend fun planExercises(): List<PlanExerciseEntity>
    @Query("SELECT * FROM workouts ORDER BY position")
    suspend fun workouts(): List<WorkoutEntity>
    @Query("SELECT * FROM workout_exercises ORDER BY position")
    suspend fun workoutExercises(): List<WorkoutExerciseEntity>
    @Query("SELECT * FROM workout_sets ORDER BY position")
    suspend fun workoutSets(): List<WorkoutSetEntity>
    @Query("SELECT * FROM settings WHERE id = 1")
    suspend fun settings(): SettingsEntity?
    @Query("SELECT * FROM memory_notes ORDER BY position")
    suspend fun memory(): List<MemoryEntity>
    @Query("SELECT id, position, role, content, createdAt, CASE WHEN length(attachmentsJson) > 240000 THEN '' ELSE attachmentsJson END AS attachmentsJson FROM chat_messages ORDER BY position")
    suspend fun messages(): List<MessageEntity>
    @Query("SELECT substr(attachmentsJson, :start, 240000) FROM chat_messages WHERE id = :id")
    suspend fun attachmentChunk(id: String, start: Int): String
    @Query("SELECT messages.id AS messageId, messages.role AS role, messages.content AS excerpt FROM chat_messages_fts JOIN chat_messages AS messages ON messages.id = chat_messages_fts.messageId WHERE chat_messages_fts MATCH :query ORDER BY messages.position DESC LIMIT :limit")
    suspend fun searchMessages(query: String, limit: Int): List<ChatMessageSearchRow>
    @Query("INSERT INTO chat_messages_fts(messageId, searchTerms) VALUES (:messageId, :searchTerms)")
    suspend fun indexChatMessageSearch(messageId: String, searchTerms: String)
    @Query("SELECT * FROM assistant_state WHERE id = 1")
    suspend fun assistantState(): AssistantStateEntity?

    @Upsert suspend fun putMetadata(value: StoreMetadata)
    @Upsert suspend fun putSettings(value: SettingsEntity)
    @Insert suspend fun insertExercises(values: List<ExerciseEntity>)
    @Insert suspend fun insertPlans(values: List<PlanEntity>)
    @Insert suspend fun insertPlanExercises(values: List<PlanExerciseEntity>)
    @Insert suspend fun insertWorkouts(values: List<WorkoutEntity>)
    @Insert suspend fun insertWorkoutExercises(values: List<WorkoutExerciseEntity>)
    @Insert suspend fun insertWorkoutSets(values: List<WorkoutSetEntity>)
    @Insert suspend fun insertMemory(values: List<MemoryEntity>)
    @Insert suspend fun insertMessages(values: List<MessageEntity>)
    @Upsert suspend fun putAssistantState(value: AssistantStateEntity)

    // Child rows are deleted through foreign-key cascades, inside the replacement transaction.
    @Query("DELETE FROM plans") suspend fun clearPlans()
    @Query("DELETE FROM workouts") suspend fun clearWorkouts()
    @Query("DELETE FROM exercises") suspend fun clearExercises()
    @Query("DELETE FROM memory_notes") suspend fun clearMemory()
    @Query("DELETE FROM chat_messages") suspend fun clearMessages()
    @Query("DELETE FROM chat_messages_fts") suspend fun clearMessageSearch()
}

internal const val DATABASE_VERSION = 14

@Database(
    entities = [StoreMetadata::class, ExerciseEntity::class, PlanEntity::class,
        PlanExerciseEntity::class, WorkoutEntity::class,
        WorkoutExerciseEntity::class, WorkoutSetEntity::class, SettingsEntity::class,
        MemoryEntity::class, MessageEntity::class, ChatMessageSearchIndex::class, AssistantStateEntity::class],
    version = DATABASE_VERSION,
    exportSchema = true,
)
internal abstract class StarLogDatabase : RoomDatabase() {
    abstract fun store(): StarLogDao
}

internal data class ChatMessageSearchRow(val messageId: String, val role: String, val excerpt: String)
@Fts4(notIndexed = ["messageId"], tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "chat_messages_fts")
internal data class ChatMessageSearchIndex(
    @ColumnInfo(name = "messageId") val messageId: String,
    val searchTerms: String,
)
