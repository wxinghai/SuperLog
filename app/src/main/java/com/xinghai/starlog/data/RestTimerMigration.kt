package com.xinghai.starlog.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Existing active and historical timers retain their deadlines and start unpaused. */
internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workouts ADD COLUMN restPausedAt INTEGER")
    }
}

/** Version 4 adds per-exercise weight display unit and optional per-set RPE. */
internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workout_exercises ADD COLUMN weightUnit TEXT NOT NULL DEFAULT 'KG'")
        db.execSQL("ALTER TABLE workout_sets ADD COLUMN rpe REAL")
    }
}
