package com.xinghai.starlog.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RoomV4MigrationTest {
    @Test fun v4CatalogIsClearedWhilePlansWorkoutHistoryAndOtherDataSurvive() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "starlog-v4-reset-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        try {
            path.parentFile!!.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
                V2SchemaFixture.create(db)
                db.execSQL("ALTER TABLE workouts ADD COLUMN restPausedAt INTEGER")
                db.execSQL("ALTER TABLE workout_exercises ADD COLUMN weightUnit TEXT NOT NULL DEFAULT 'KG'")
                db.execSQL("ALTER TABLE workout_sets ADD COLUMN rpe REAL")
                db.execSQL("INSERT INTO store_metadata VALUES (1, 12)")
                db.execSQL("INSERT INTO exercises VALUES ('custom', 0, '动作', '核心', '自重', '', 'REPS', NULL, 1)")
                db.execSQL("INSERT INTO plans VALUES ('plan', 0, '计划', '备注', 100, '2026-11-30')")
                db.execSQL("INSERT INTO plan_exercises VALUES ('target', 'plan', 0, 'custom', 3, 8, 20, 0, 60)")
                db.execSQL("INSERT INTO workouts VALUES ('history', 0, 0, 'plan', '历史训练', 1000, 2000, NULL, 0, NULL, '完成', '2026-11-30', NULL)")
                db.execSQL("INSERT INTO workout_exercises VALUES ('workout-ex', 'history', 0, 'custom', '动作快照', 'REPS', 60, 'KG')")
                db.execSQL("INSERT INTO workout_sets VALUES ('set', 'workout-ex', 0, 20, 8, 0, 1, 1500, 7.5)")
                db.execSQL("INSERT INTO settings VALUES (1, 45, 0, 1)")
                db.execSQL("INSERT INTO memory_notes VALUES ('memory', 0, '偏好', 1000)")
                db.execSQL("INSERT INTO chat_messages VALUES ('message', 0, 'USER', '消息', 1000)")
                db.execSQL("UPDATE room_master_table SET identity_hash = 'd90be836d34f69514197798764602ed6' WHERE id = 42")
                db.version = 4
            }

            val migrated = Room.databaseBuilder(context, StarLogDatabase::class.java, name)
                .addMigrations(*RoomStarLogRepository.migrations).build()
            try {
                val snapshot = RoomStarLogRepository(migrated).snapshots.first()
                assertTrue(snapshot.exercises.isEmpty())
                assertEquals("plan", snapshot.plans.single().id)
                assertTrue(snapshot.plans.single().exercises.isEmpty())
                assertEquals("history", snapshot.workouts.single().id)
                assertEquals("动作快照", snapshot.workouts.single().exercises.single().name)
                assertEquals(7.5, snapshot.workouts.single().exercises.single().sets.single().rpe!!, 0.0)
                assertEquals(45, snapshot.settings.defaultRestSeconds)
                assertEquals("偏好", snapshot.memory.single().content)
                assertEquals("消息", snapshot.messages.single().content)
                assertEquals(13L, migrated.store().metadata()!!.revision)
                assertEquals(DATABASE_VERSION, migrated.openHelper.readableDatabase.version)
                migrated.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
