package com.xinghai.starlog.data

import android.database.sqlite.SQLiteDatabase

/** Frozen v2 schema, including its Room identity hash, used to exercise the actual upgrade. */
internal object V2SchemaFixture {
    fun create(database: SQLiteDatabase) {
        statements.forEach { database.execSQL(it) }
        database.version = 2
    }

    private val statements = listOf(
        "CREATE TABLE IF NOT EXISTS `store_metadata` (`id` INTEGER NOT NULL, `revision` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `exercises` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, `muscle` TEXT NOT NULL, `equipment` TEXT NOT NULL, `instructions` TEXT NOT NULL, `trackingType` TEXT NOT NULL, `imageUri` TEXT, `custom` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `plans` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, `notes` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `scheduledDate` TEXT NOT NULL DEFAULT '1970-01-01', PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `plan_exercises` (`id` TEXT NOT NULL, `planId` TEXT NOT NULL, `position` INTEGER NOT NULL, `exerciseId` TEXT NOT NULL, `sets` INTEGER NOT NULL, `reps` INTEGER NOT NULL, `weightKg` REAL NOT NULL, `seconds` INTEGER NOT NULL, `restSeconds` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`planId`) REFERENCES `plans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_plan_exercises_planId` ON `plan_exercises` (`planId`)",
        "CREATE TABLE IF NOT EXISTS `workouts` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `active` INTEGER NOT NULL, `planId` TEXT, `name` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, `finishedAt` INTEGER, `pausedAt` INTEGER, `pausedDurationMs` INTEGER NOT NULL, `restEndsAt` INTEGER, `notes` TEXT NOT NULL, `calendarDate` TEXT NOT NULL DEFAULT '1970-01-01', PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `workout_exercises` (`id` TEXT NOT NULL, `workoutId` TEXT NOT NULL, `position` INTEGER NOT NULL, `exerciseId` TEXT NOT NULL, `name` TEXT NOT NULL, `trackingType` TEXT NOT NULL, `restSeconds` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`workoutId`) REFERENCES `workouts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_workout_exercises_workoutId` ON `workout_exercises` (`workoutId`)",
        "CREATE TABLE IF NOT EXISTS `workout_sets` (`id` TEXT NOT NULL, `workoutExerciseId` TEXT NOT NULL, `position` INTEGER NOT NULL, `weightKg` REAL NOT NULL, `reps` INTEGER NOT NULL, `seconds` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `completedAt` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`workoutExerciseId`) REFERENCES `workout_exercises`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_workout_sets_workoutExerciseId` ON `workout_sets` (`workoutExerciseId`)",
        "CREATE TABLE IF NOT EXISTS `settings` (`id` INTEGER NOT NULL, `defaultRestSeconds` INTEGER NOT NULL, `restSound` INTEGER NOT NULL, `restVibration` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `memory_notes` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `content` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '93c38cfe22acb809f3d944ffc2de198d')",
    )
}
