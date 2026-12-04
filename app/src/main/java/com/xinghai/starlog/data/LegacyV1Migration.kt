package com.xinghai.starlog.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.xinghai.starlog.domain.StoreSnapshot
import java.time.Instant
import java.time.ZoneId

/** Shared policy for v1 Room stores and backups; old links refer to reusable templates. */
internal object LegacyV1Migration {
    val untouchedStarterIds = setOf("starter-bodyweight-v1", "starter-dumbbell-v1")

    fun localDate(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate().toString()

    // Dates have already been derived during v1 decoding. Validate before discarding any data.
    fun unlinkLegacyPlans(snapshot: StoreSnapshot): StoreSnapshot = snapshot.copy(
        plans = snapshot.plans.filterNot { it.id in untouchedStarterIds && it.updatedAt == 0L },
        workouts = snapshot.workouts.map { it.copy(planId = null) },
        activeWorkout = snapshot.activeWorkout?.copy(planId = null),
    )
}

internal val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE plans ADD COLUMN scheduledDate TEXT NOT NULL DEFAULT '1970-01-01'")
        db.execSQL("ALTER TABLE workouts ADD COLUMN calendarDate TEXT NOT NULL DEFAULT '1970-01-01'")
        // Capture the zone once so every row uses the same local calendar during this migration.
        val zone = ZoneId.systemDefault()
        val planDates = db.query("SELECT id, updatedAt FROM plans").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0) to LegacyV1Migration.localDate(cursor.getLong(1), zone))
            }
        }
        planDates.forEach { (id, date) ->
            db.execSQL("UPDATE plans SET scheduledDate = ? WHERE id = ?", arrayOf(date, id))
        }
        val workoutDates = db.query("SELECT id, startedAt FROM workouts").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0) to LegacyV1Migration.localDate(cursor.getLong(1), zone))
            }
        }
        workoutDates.forEach { (id, date) ->
            db.execSQL("UPDATE workouts SET calendarDate = ?, planId = NULL WHERE id = ?", arrayOf(date, id))
        }
        db.execSQL("DROP TABLE plan_weekdays")
        // All legacy links, including active sessions, were cleared before removing examples.
        // Delete child rows explicitly as well: migration connections need not enable FK cascades.
        LegacyV1Migration.untouchedStarterIds.forEach { id ->
            db.execSQL("DELETE FROM plan_exercises WHERE planId IN (SELECT id FROM plans WHERE id = ? AND updatedAt = 0)", arrayOf(id))
            db.execSQL("DELETE FROM plans WHERE id = ? AND updatedAt = 0", arrayOf(id))
        }
    }
}
