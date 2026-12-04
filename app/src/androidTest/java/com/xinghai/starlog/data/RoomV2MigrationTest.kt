package com.xinghai.starlog.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xinghai.starlog.domain.RestTimerEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RoomV2MigrationTest {
    @Test fun v2TimersMigrateUnpausedAndIndependentPauseSurvivesReopenAndBackup() = runBlocking {
        withContext(Dispatchers.IO) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val name = "starlog-v2-rest-${UUID.randomUUID()}.db"
            val path = context.getDatabasePath(name)
            path.parentFile!!.mkdirs()
            try {
                SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
                    V2SchemaFixture.create(db)
                    db.execSQL("INSERT INTO store_metadata VALUES (1, 42)")
                    db.execSQL("INSERT INTO settings VALUES (1, 90, 1, 1)")
                    db.execSQL("INSERT INTO workouts VALUES ('active', 0, 1, NULL, 'Workout', 1000, NULL, 11000, 3000, 61000, 'draft', '2026-11-28')")
                    db.execSQL("INSERT INTO workouts VALUES ('history', 1, 0, NULL, 'History', 100, 900, NULL, 0, NULL, 'saved', '2026-11-27')")
                    db.execSQL("INSERT INTO workout_exercises VALUES ('ex', 'active', 0, 'deleted-catalog-id', 'Squat', 'REPS', 60)")
                    db.execSQL("INSERT INTO workout_sets VALUES ('set', 'ex', 0, 20.5, 10, 30, 1, 1000)")
                }
                fun open() = Room.databaseBuilder(context, StarLogDatabase::class.java, name)
                    .addMigrations(*RoomStarLogRepository.migrations).build()
                val database = open()
                val backup: String
                try {
                    val repository = RoomStarLogRepository(database)
                    val migrated = repository.snapshots.first()
                    val active = migrated.activeWorkout!!
                    assertEquals(DATABASE_VERSION, database.openHelper.readableDatabase.version)
                    assertEquals(43L, database.store().metadata()!!.revision)
                    assertNull(active.restPausedAt)
                    assertEquals(61_000L, active.restEndsAt)
                    assertEquals(11_000L, active.pausedAt)
                    assertEquals(3_000L, active.pausedDurationMs)
                    assertEquals("draft", active.notes)
                    assertEquals(20.5, active.exercises.single().sets.single().weightKg, 0.0)
                    assertEquals("saved", migrated.workouts.single().notes)
                    assertNull(migrated.workouts.single().restPausedAt)
                    database.openHelper.readableDatabase.query("PRAGMA table_info(workouts)").use { cursor ->
                        var found = false
                        while (cursor.moveToNext()) {
                            if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == "restPausedAt") {
                                found = true
                                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("notnull")))
                                assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("dflt_value")))
                            }
                        }
                        assertTrue(found)
                    }
                    database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
                    repository.update { it.copy(activeWorkout = RestTimerEngine.togglePause(it.activeWorkout!!, 21_000)) }
                    backup = repository.exportBackup()
                    assertEquals(11_000L, BackupCodec.decode(backup).activeWorkout!!.restPausedAt)
                } finally { database.close() }
                val reopened = open()
                try {
                    val repository = RoomStarLogRepository(reopened)
                    assertEquals(BackupCodec.decode(backup), repository.snapshots.first())
                    repository.importBackup(backup)
                    assertEquals(backup, repository.exportBackup())
                    repository.update { it.copy(activeWorkout = RestTimerEngine.setWorkoutPaused(it.activeWorkout!!, false, 31_000)) }
                    val resumed = repository.snapshots.first().activeWorkout!!
                    assertEquals(11_000L, resumed.restPausedAt)
                    assertEquals(50_000L, RestTimerEngine.remainingMs(resumed, 41_000))
                } finally { reopened.close() }
            } finally { context.deleteDatabase(name) }
        }
    }
}
