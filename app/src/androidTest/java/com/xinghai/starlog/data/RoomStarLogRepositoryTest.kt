package com.xinghai.starlog.data

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xinghai.starlog.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RoomStarLogRepositoryTest {
    private lateinit var context: Context
    private lateinit var name: String
    private lateinit var database: StarLogDatabase
    private lateinit var repository: RoomStarLogRepository

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        name = "starlog-test-${UUID.randomUUID()}.db"
        openDatabase()
    }

    @After fun tearDown() {
        database.close()
        context.deleteDatabase(name)
    }

    private fun openDatabase() {
        database = Room.databaseBuilder(context, StarLogDatabase::class.java, name)
            .addMigrations(*RoomStarLogRepository.migrations).build()
        repository = RoomStarLogRepository(database)
    }

    @Test fun allDataAndActiveTimerStateSurviveCloseAndReopen() = runBlocking {
        val seed = repository.snapshots.first()
        val original = seed.copy(
            exercises = listOf(Exercise("builtin-squat", "深蹲", "腿部", "自重", ""),
                Exercise("builtin-plank", "平板支撑", "核心", "自重", "", TrackingType.TIME)),
            plans = listOf(TrainingPlan(id = "dated-plan", name = "未来计划", scheduledDate = "2040-02-29",
                notes = "本周计划", updatedAt = 50,
                exercises = listOf(PlanExercise("target-ex", "builtin-squat", 4, 12, 25.5)))),
            workouts = listOf(WorkoutSession(id = "history", planId = "deleted-plan", name = "已完成", startedAt = 10,
                finishedAt = 500, calendarDate = "2025-12-31", exercises = listOf(WorkoutExercise("old-ex", "deleted-ex", "已删除的动作",
                    sets = listOf(WorkoutSet("old-set", 10.5, 12, 0, true, 400)))))),
            activeWorkout = WorkoutSession(id = "active", planId = "dated-plan", name = "正在训练", startedAt = 600, calendarDate = "2040-02-29",
                pausedAt = 800, pausedDurationMs = 50, restEndsAt = 1000, restPausedAt = 750, notes = "计时保留",
                exercises = listOf(WorkoutExercise("active-ex", "builtin-plank", "平板支撑", TrackingType.TIME, 30,
                    listOf(WorkoutSet("set-2", 0.0, 0, 40), WorkoutSet("set-1", 0.0, 0, 20, true, 700))))),
            settings = UserSettings(42, false, false),
            memory = listOf(MemoryNote("m2", "第二条", 900), MemoryNote("m1", "第一条", 800)),
            messages = listOf(ChatMessage("c1", ChatRole.USER, "测试消息", 1000),
                ChatMessage("c2", ChatRole.ASSISTANT, "回复消息", 1100)),
        )
        repository.update { original }
        val backup = repository.exportBackup()
        database.close()
        openDatabase()
        assertEquals(original, repository.snapshots.first())
        assertEquals(backup, repository.exportBackup())
    }

    @Test fun concurrentRestExtensionsTransformLatestTimerAndPreserveIndependentPause() = runBlocking {
        repository.update { it.copy(activeWorkout = WorkoutSession(id = "timer", name = "Workout",
            startedAt = 1_000, restEndsAt = 61_000, restPausedAt = 11_000)) }
        val second = RoomStarLogRepository(database)
        coroutineScope {
            repeat(20) { index ->
                launch(Dispatchers.Default) {
                    val target = if (index % 2 == 0) repository else second
                    target.update { it.copy(activeWorkout = RestTimerEngine.extend(it.activeWorkout!!, now = 21_000)) }
                }
            }
            launch(Dispatchers.Default) {
                second.update { it.copy(activeWorkout = it.activeWorkout!!.copy(notes = "concurrent draft")) }
            }
        }
        val active = repository.snapshots.first().activeWorkout!!
        assertEquals(361_000L, active.restEndsAt)
        assertEquals(11_000L, active.restPausedAt)
        assertNull(active.pausedAt)
        assertEquals("concurrent draft", active.notes)
        assertEquals(350_000L, RestTimerEngine.remainingMs(active, 91_000))
    }

    @Test fun concurrentRepositoryInstancesTransformLatestCommittedState() = runBlocking {
        repository.update { it.copy(memory = emptyList()) }
        val secondRepository = RoomStarLogRepository(database)
        coroutineScope {
            repeat(40) { index ->
                launch(Dispatchers.Default) {
                    val repo = if (index % 2 == 0) repository else secondRepository
                    repo.update { current ->
                        current.copy(memory = current.memory + MemoryNote("note-$index", "记录 $index", index.toLong()))
                    }
                }
            }
        }
        val notes = repository.snapshots.first().memory
        assertEquals(40, notes.size)
        assertEquals((0 until 40).map { "note-$it" }.toSet(), notes.map { it.id }.toSet())
    }

    @Test fun invalidImportLeavesEveryRowUnchanged() = runBlocking {
        repository.update { it.copy(memory = listOf(MemoryNote("keep", "保留", 0))) }
        val before = repository.exportBackup()
        val invalid = before.replace("\"defaultRestSeconds\":90", "\"defaultRestSeconds\":-1")
        try { repository.importBackup(invalid); fail("Invalid import succeeded") }
        catch (_: BackupValidationException) { }
        assertEquals(before, repository.exportBackup())
    }

    @Test fun invalidImportIntoUninitializedStoreDoesNotSeed() = runBlocking {
        try { repository.importBackup("{}"); fail("Invalid import succeeded") }
        catch (_: BackupValidationException) { }
        assertNull(database.store().metadata())
        assertTrue(database.store().exercises().isEmpty())
    }

    @Test fun emptyImportedStoreRemainsEmptyOnReopen() = runBlocking {
        repository.snapshots.first()
        repository.importBackup(BackupCodec.encode(StoreSnapshot()))
        database.close()
        openDatabase()
        assertEquals(StoreSnapshot(), repository.snapshots.first())
        assertTrue(database.store().planExercises().isEmpty())
    }

    @Test fun deletingAllDataThroughUpdateDoesNotReseedOnReopen() = runBlocking {
        repository.snapshots.first()
        repository.update { StoreSnapshot() }
        database.close()
        openDatabase()
        assertEquals(StoreSnapshot(), repository.snapshots.first())
    }

    @Test fun databaseFailureDuringReplacementRollsBackAlreadyWrittenRows() = runBlocking {
        val before = repository.exportBackup()
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_test_memory BEFORE INSERT ON memory_notes " +
                "BEGIN SELECT RAISE(ABORT, 'simulated write failure'); END",
        )
        val replacement = StoreSnapshot(memory = listOf(MemoryNote("fail", "触发失败", 0)))
        try { repository.importBackup(BackupCodec.encode(replacement)); fail("Failed write committed") }
        catch (_: android.database.sqlite.SQLiteException) { }
        assertEquals(before, repository.exportBackup())
    }

    @Test fun failedTransformsAndInvalidUpdatesRollBack() = runBlocking {
        repository.update { it.copy(
            exercises = listOf(Exercise("test-exercise", "测试动作", "核心", "自重", "")),
            plans = listOf(TrainingPlan(name = "日期计划",
                exercises = listOf(PlanExercise(exerciseId = "test-exercise"))))) }
        val before = repository.exportBackup()
        try { repository.update { throw IllegalStateException("transform failed") }; fail("Transform succeeded") }
        catch (_: IllegalStateException) { }
        try { repository.update { it.copy(exercises = emptyList()) }; fail("Invalid references accepted") }
        catch (_: BackupValidationException) { }
        try { repository.update { throw CancellationException("cancelled") }; fail("Cancellation ignored") }
        catch (_: CancellationException) { }
        assertEquals(before, repository.exportBackup())
    }

    @Test fun importReplacesAllCollectionsAndRemovesOldChildRows() = runBlocking {
        repository.update { it.copy(activeWorkout = WorkoutSession(id = "old", name = "旧训练", startedAt = 0,
            exercises = listOf(WorkoutExercise("old-ex", "builtin-squat", "深蹲", sets = listOf(WorkoutSet("old-set")))))) }
        val replacement = StoreSnapshot(settings = UserSettings(30), memory = listOf(MemoryNote("new", "新数据", 0)))
        repository.importBackup(BackupCodec.encode(replacement))
        assertEquals(replacement, repository.snapshots.first())
        assertTrue(database.store().workoutExercises().isEmpty())
        assertTrue(database.store().workoutSets().isEmpty())
        assertTrue(database.store().planExercises().isEmpty())
    }

    @Test fun existingObserverReceivesOnlyCommittedCompleteSnapshots() = runBlocking {
        repository.snapshots.first()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5000) { repository.snapshots.first { it.memory.any { note -> note.id == "observable" } } }
        }
        repository.update { it.copy(memory = listOf(MemoryNote("observable", "可观察", 0)), settings = UserSettings(33)) }
        val observed = waiting.await()
        assertEquals(33, observed.settings.defaultRestSeconds)
        assertEquals("observable", observed.memory.single().id)
        assertEquals(StarterData.snapshot().exercises, observed.exercises)
    }

    @Test fun mainThreadCallerDoesNotExecuteTransformOnMainThread() = runBlocking {
        withContext(Dispatchers.Main) {
            repository.update {
                assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
                it.copy(settings = UserSettings(22))
            }
            assertEquals(22, BackupCodec.decode(repository.exportBackup()).settings.defaultRestSeconds)
        }
    }
}
