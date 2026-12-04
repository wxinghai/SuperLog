package com.xinghai.starlog.data

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xinghai.starlog.domain.*
import com.xinghai.starlog.ui.workout.WorkoutEditor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CalendarPersistenceTest {
    @Test fun datedPlanBecomesOnePersistentRecordAndOriginalTargetsSurvive() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "calendar-lifecycle-${UUID.randomUUID()}.db"
        var db = open(context, name)
        try {
            var repository = RoomStarLogRepository(db)
            repository.snapshots.first()
            repository.update { it.copy(exercises = listOf(Exercise("test-exercise", "测试动作", "核心", "自重", ""))) }
            val date = LocalDate.of(2026, 11, 27)
            val plan = TrainingPlan(id = "date-plan", name = "背部", scheduledDate = date.toString(),
                exercises = listOf(PlanExercise(id = "target", exerciseId = "test-exercise", sets = 2, reps = 8, weightKg = 40.0)))
            repository.update { CalendarEngine.savePlan(it, plan) }
            repository.update { CalendarEngine.start(it, plan.id, date.plusDays(1), 1000) }
            repository.update { state ->
                val active = state.activeWorkout!!
                CalendarEngine.update(state, active.copy(exercises = active.exercises.map { ex ->
                    ex.copy(sets = ex.sets.mapIndexed { index, set -> if (index == 0) set.copy(reps = 6, completed = true, completedAt = 2000) else set })
                }))
            }
            db.close()
            db = open(context, name)
            repository = RoomStarLogRepository(db)
            val resumed = repository.snapshots.first()
            assertEquals(date.toString(), resumed.activeWorkout!!.calendarDate)
            assertEquals(1, WorkoutEngine.completedSets(resumed.activeWorkout!!))
            repository.update { CalendarEngine.finish(it, 3000) }
            db.close()
            db = open(context, name)
            repository = RoomStarLogRepository(db)
            val finished = repository.snapshots.first()
            assertNull(finished.activeWorkout)
            assertEquals(1, finished.workouts.size)
            assertEquals(plan.id, finished.workouts.single().planId)
            assertEquals(date.toString(), finished.workouts.single().calendarDate)
            assertEquals(8, finished.plans.single().exercises.single().reps)
            assertEquals(6, finished.workouts.single().exercises.single().sets.first().reps)
            assertEquals(finished, BackupCodec.decode(repository.exportBackup()))
            repository.update { CalendarEngine.deleteRecord(it, finished.workouts.single().id) }
            val pending = repository.snapshots.first()
            assertTrue(pending.workouts.isEmpty())
            assertEquals(plan.id, pending.plans.single().id)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
    private fun open(context: Context, name: String) =
        Room.databaseBuilder(context, StarLogDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build()

    @Test fun perSetTargetsAndInterruptedWorkoutsSurviveReopenAndBackup() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "calendar-targets-${UUID.randomUUID()}.db"
        var db = open(context, name)
        try {
            var repo = RoomStarLogRepository(db)
            val today = LocalDate.now().toString()
            val ex = Exercise("bench", "卧推", "胸", "杠铃", "")
            val sets = listOf(WorkoutSet(weightKg = 60.0, reps = 10), WorkoutSet(weightKg = 70.0, reps = 6, rpe = 8.0))
            val draft = WorkoutSession(name = "胸", calendarDate = today, hasStarted = false, exercises = listOf(
                WorkoutExercise(exerciseId = ex.id, name = ex.name, weightUnit = WeightUnit.LBS, sets = sets)))
            val running = WorkoutSession(name = "A", startedAt = 1000)
            repo.update { CalendarEngine.saveAndReturn(StoreSnapshot(exercises = listOf(ex), activeWorkout = draft), draft).copy(activeWorkout = running) }
            repo.update { CalendarEngine.start(it, it.plans.single().id) }
            repo.update { state -> val id = state.inactiveWorkouts.single().id; CalendarEngine.editSession(state, id, 5000) { CalendarEngine.beginWorkout(it, id, 5000) } }
            db.close()
            db = open(context, name)
            repo = RoomStarLogRepository(db)
            val state = repo.snapshots.first()
            assertEquals(listOf(60.0, 70.0), state.plans.single().exercises.single().setTargets().map { it.weightKg })
            assertEquals(WeightUnit.LBS, state.activeWorkout!!.exercises.single().weightUnit)
            assertEquals(8.0, state.activeWorkout!!.exercises.single().sets.last().rpe!!, 0.0)
            assertEquals(5000L, state.inactiveWorkouts.single().pausedAt)
            assertEquals(state, BackupCodec.decode(repo.exportBackup()))
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun editorBulkValuesAndLegacyRowsSurviveBackupAndReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "calendar-bulk-${UUID.randomUUID()}.db"
        var db = open(context, name)
        try {
            var repository = RoomStarLogRepository(db)
            repository.snapshots.first()
            val bulk = Exercise("bulk-row", "划船", "背", "杠铃", "")
            val legacy = Exercise("legacy-row", "旧记录", "背", "自重", "")
            val active = WorkoutSession(name = "训练", hasStarted = false, exercises = listOf(
                WorkoutExercise(exerciseId = bulk.id, name = bulk.name, sets = listOf(
                    WorkoutSet(weightKg = 10.0, reps = 8),
                    WorkoutSet(weightKg = 20.0, reps = 10),
                )),
                WorkoutExercise(exerciseId = legacy.id, name = legacy.name,
                    sets = listOf(WorkoutSet(weightKg = 0.0, reps = 0, seconds = 0))),
            ))
            repository.update { it.copy(exercises = listOf(bulk, legacy), activeWorkout = active) }
            val initial = repository.snapshots.first().activeWorkout!!
            var edited: WorkoutSession? = null
            val editor = WorkoutEditor(initial, mutableStateMapOf<String, String>()) { value, _ -> edited = value }
            val bulkSlot = initial.exercises.first { it.exerciseId == bulk.id }
            editor.applySetValueToDirection(bulkSlot.id, bulkSlot.sets.first().id, "weight", "0", 1)
            editor.applySetValueToDirection(bulkSlot.id, bulkSlot.sets.first().id, "reps", "10001", 1)
            repository.update { it.copy(activeWorkout = requireNotNull(edited)) }

            val persisted = repository.snapshots.first()
            val persistedBulk = persisted.activeWorkout!!.exercises.first { it.exerciseId == bulk.id }
            val persistedLegacy = persisted.activeWorkout!!.exercises.first { it.exerciseId == legacy.id }
            assertEquals(listOf(0.0, 0.0), persistedBulk.sets.map { it.weightKg })
            assertEquals(listOf(10_001, 10_001), persistedBulk.sets.map { it.reps })
            assertEquals(active.exercises.last(), persistedLegacy)
            assertEquals(persisted, BackupCodec.decode(repository.exportBackup()))

            db.close()
            db = open(context, name)
            repository = RoomStarLogRepository(db)
            assertEquals(persisted, repository.snapshots.first())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
