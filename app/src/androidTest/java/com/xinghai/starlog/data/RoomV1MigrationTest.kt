package com.xinghai.starlog.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xinghai.starlog.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RoomV1MigrationTest {
    @Test fun realV1FileMigratesAllDataAndMatchesLegacyBackupImport() = migrationTest(editedStarter = false)

    @Test fun editedStarterSurvivesAlongsideCustomPlans() = migrationTest(editedStarter = true)

    private suspend fun <T> StarLogDatabase.withClose(block: suspend (StarLogDatabase) -> T): T =
        try { block(this) } finally { close() }

    private fun migrationTest(editedStarter: Boolean) = runBlocking {
        withContext(Dispatchers.IO) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val name = "starlog-v1-migration-${UUID.randomUUID()}.db"
            val previousZone = TimeZone.getDefault()
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            try {
                val original = fixture(editedStarter)
                createV1Database(context, name, original)
                val expected = original.copy(
                    exercises = emptyList(),
                    plans = original.plans.filterNot {
                        it.id in setOf("starter-bodyweight-v1", "starter-dumbbell-v1") && it.updatedAt == 0L
                    }.map { it.copy(
                        exercises = emptyList(),
                        scheduledDate = localDate(it.updatedAt),
                    ) },
                    workouts = original.workouts.map { it.copy(planId = null, calendarDate = localDate(it.startedAt)) },
                    activeWorkout = original.activeWorkout!!.let { it.copy(planId = null, calendarDate = localDate(it.startedAt)) },
                )
                // Opening the v1 file invokes Room's real schema validation after all migrations.
                open(context, name).withClose { database ->
                    val repository = RoomStarLogRepository(database)
                    val actual = repository.snapshots.first()
                    assertEquals(expected, actual)
                    val imported = BackupCodec.decode(legacyBackup(original))
                    val legacyImport = imported.copy(
                        exercises = emptyList(),
                        plans = imported.plans.map { it.copy(exercises = emptyList()) },
                    )
                    assertEquals(legacyImport, actual)
                    assertEquals(listOf("2026-11-27", "2026-11-28", "2026-11-27"), actual.workouts.map { it.calendarDate })
                    assertEquals("2026-11-27", actual.activeWorkout!!.calendarDate)
                    assertEquals(74L, database.store().metadata()!!.revision)
                    assertEquals(DATABASE_VERSION, database.openHelper.readableDatabase.version)
                    database.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'plan_weekdays'").use {
                        assertFalse(it.moveToFirst())
                    }
                    database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use {
                        assertFalse(it.moveToFirst())
                    }
                    assertTrue(database.store().exercises().isEmpty())
                    assertTrue(database.store().planExercises().isEmpty())
                    assertEquals(expected, BackupCodec.decode(repository.exportBackup()))
                }
                open(context, name).withClose { database ->
                    val repository = RoomStarLogRepository(database)
                    assertEquals(expected, repository.snapshots.first())
                    repository.update { it.copy(settings = it.settings.copy(defaultRestSeconds = 37)) }
                    assertEquals(expected.copy(settings = expected.settings.copy(defaultRestSeconds = 37)), repository.snapshots.first())
                }
            } finally {
                TimeZone.setDefault(previousZone)
                context.deleteDatabase(name)
            }
        }
    }

    private fun open(context: Context, name: String): StarLogDatabase =
        Room.databaseBuilder(context, StarLogDatabase::class.java, name)
            .addMigrations(*RoomStarLogRepository.migrations).build()

    private fun localDate(timestamp: Long): String =
        Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    private fun fixture(editedStarter: Boolean): StoreSnapshot {
        val start = Instant.parse("2026-11-28T01:30:00Z").toEpochMilli()
        fun plan(id: String, updatedAt: Long) = TrainingPlan(id = id, name = "保留计划 $id", notes = "原始目标",
            exercises = listOf(PlanExercise("target-$id", "custom", 5, 12, 17.5, 45, 75)),
            scheduledDate = "2040-02-29", updatedAt = updatedAt)
        fun workout(id: String, planId: String, startedAt: Long, active: Boolean = false) = WorkoutSession(
            id = id, planId = planId, name = "训练 $id", startedAt = startedAt,
            finishedAt = if (active) null else startedAt + 5000,
            pausedAt = if (active) startedAt + 1000 else null,
            pausedDurationMs = 250, restEndsAt = if (active) startedAt + 9000 else null,
            notes = "保留记录", calendarDate = "2040-02-29",
            exercises = listOf(WorkoutExercise("exercise-$id", "deleted-exercise", "历史名称", TrackingType.TIME, 30,
                listOf(WorkoutSet("set-$id", 9.5, 3, 40, true, startedAt + 500)))),
        )
        return StoreSnapshot(
            exercises = listOf(Exercise("custom", "自定义动作", "核心", "弹力带", "动作说明", TrackingType.TIME,
                "content://local/user-image", true)),
            plans = listOf(plan("custom-plan", start), plan("starter-bodyweight-v1", 0),
                plan("starter-dumbbell-v1", if (editedStarter) start else 0), plan("custom-epoch-plan", 0)),
            workouts = listOf(workout("first", "custom-plan", start), workout("second", "custom-plan", start + 86_400_000),
                workout("starter-history", "starter-bodyweight-v1", start)),
            activeWorkout = workout("active", "starter-dumbbell-v1", start, active = true),
            settings = UserSettings(41, false, true),
            memory = listOf(MemoryNote("memory", "训练偏好", start)),
            messages = listOf(ChatMessage("message", ChatRole.ASSISTANT, "对话记录", start)),
        )
    }

    private fun createV1Database(context: Context, name: String, snapshot: StoreSnapshot) {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            V1SchemaFixture.create(db)
            db.execSQL("INSERT INTO store_metadata VALUES (1, 73)")
            snapshot.exercises.forEachIndexed { index, it ->
                db.execSQL("INSERT INTO exercises VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>(it.id, index, it.name, it.muscle, it.equipment, it.instructions, it.trackingType.name, it.imageUri, if (it.custom) 1 else 0))
            }
            snapshot.plans.forEachIndexed { index, plan ->
                db.execSQL("INSERT INTO plans VALUES (?, ?, ?, ?, ?)", arrayOf<Any?>(plan.id, index, plan.name, plan.notes, plan.updatedAt))
                db.execSQL("INSERT INTO plan_weekdays VALUES (?, 1)", arrayOf<Any?>(plan.id))
                db.execSQL("INSERT INTO plan_weekdays VALUES (?, 5)", arrayOf<Any?>(plan.id))
                plan.exercises.forEachIndexed { position, it ->
                    db.execSQL("INSERT INTO plan_exercises VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(it.id, plan.id, position, it.exerciseId, it.sets, it.reps, it.weightKg, it.seconds, it.restSeconds))
                }
            }
            (snapshot.workouts + listOfNotNull(snapshot.activeWorkout)).forEachIndexed { index, session ->
                db.execSQL("INSERT INTO workouts VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>(session.id, index, if (session.id == snapshot.activeWorkout?.id) 1 else 0, session.planId, session.name,
                        session.startedAt, session.finishedAt, session.pausedAt, session.pausedDurationMs, session.restEndsAt, session.notes))
                session.exercises.forEachIndexed { position, exercise ->
                    db.execSQL("INSERT INTO workout_exercises VALUES (?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(exercise.id, session.id, position, exercise.exerciseId, exercise.name, exercise.trackingType.name, exercise.restSeconds))
                    exercise.sets.forEachIndexed { setPosition, it ->
                        db.execSQL("INSERT INTO workout_sets VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(it.id, exercise.id, setPosition, it.weightKg, it.reps, it.seconds, if (it.completed) 1 else 0, it.completedAt))
                    }
                }
            }
            snapshot.settings.let {
                db.execSQL("INSERT INTO settings VALUES (1, ?, ?, ?)", arrayOf<Any?>(it.defaultRestSeconds, if (it.restSound) 1 else 0, if (it.restVibration) 1 else 0))
            }
            snapshot.memory.forEachIndexed { index, it ->
                db.execSQL("INSERT INTO memory_notes VALUES (?, ?, ?, ?)", arrayOf<Any?>(it.id, index, it.content, it.updatedAt))
            }
            snapshot.messages.forEachIndexed { index, it ->
                db.execSQL("INSERT INTO chat_messages VALUES (?, ?, ?, ?, ?)", arrayOf<Any?>(it.id, index, it.role.name, it.content, it.createdAt))
            }
        }
    }

    private fun legacyBackup(snapshot: StoreSnapshot): String {
        // Encode with links cleared to bypass the v2 uniqueness rule, then restore the v1 links.
        val root = Json.parseToJsonElement(BackupCodec.encode(snapshot.copy(
            workouts = snapshot.workouts.map { it.copy(planId = null) },
            activeWorkout = snapshot.activeWorkout?.copy(planId = null),
        ))).jsonObject
        val data = root.getValue("data").jsonObject
        val links = (snapshot.workouts + listOfNotNull(snapshot.activeWorkout)).associate { it.id to it.planId }
        fun workout(element: JsonElement): JsonElement {
            val obj = element.jsonObject
            val exercises = JsonArray(obj.getValue("exercises").jsonArray.map { ex ->
                val exObj = ex.jsonObject
                val sets = JsonArray(exObj.getValue("sets").jsonArray.map { JsonObject(it.jsonObject - "rpe") })
                JsonObject((exObj - "weightUnit") + ("sets" to sets))
            })
            return JsonObject((obj - "calendarDate" - "restPausedAt" - "hasStarted") + mapOf(
                "planId" to JsonPrimitive(links[obj.getValue("id").jsonPrimitive.content]),
                "exercises" to exercises,
            ))
        }
        val legacyData = JsonObject(mapOf(
            "exercises" to data.getValue("exercises"),
            "settings" to data.getValue("settings"),
            "memory" to JsonArray(data.getValue("memory").jsonArray.map { JsonObject(it.jsonObject - "kind" - "key") }),
            "messages" to JsonArray(data.getValue("messages").jsonArray.map { JsonObject(it.jsonObject - "attachments") }),
            "plans" to JsonArray(data.getValue("plans").jsonArray.map {
                val plan = it.jsonObject
                val exercises = plan.getValue("exercises").jsonArray.map { ex -> JsonObject(ex.jsonObject - "weightUnit" - "targets") }
                JsonObject((plan - "scheduledDate") + mapOf("exercises" to JsonArray(exercises),
                    "weekdays" to JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(5)))))
            }),
            "workouts" to JsonArray(data.getValue("workouts").jsonArray.map(::workout)),
            "activeWorkout" to workout(data.getValue("activeWorkout")),
        ))
        return JsonObject(mapOf("format" to JsonPrimitive("starlog"), "version" to JsonPrimitive(1), "data" to legacyData)).toString()
    }
}
