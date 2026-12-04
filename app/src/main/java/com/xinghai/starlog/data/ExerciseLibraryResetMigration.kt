package com.xinghai.starlog.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE plan_exercises ADD COLUMN targetsJson TEXT NOT NULL DEFAULT '[]'")
        db.execSQL("ALTER TABLE plan_exercises ADD COLUMN weightUnit TEXT NOT NULL DEFAULT 'KG'")
    }
}

/** One-time catalog reset. Workout rows keep their saved names, sets and timer state. */
internal val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM plan_exercises")
        db.execSQL("DELETE FROM exercises")
        db.execSQL("UPDATE store_metadata SET revision = revision + 1")
    }
}

internal val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS assistant_state (id INTEGER NOT NULL, coachMemory TEXT NOT NULL, conversationSummary TEXT NOT NULL, summaryThrough INTEGER NOT NULL, pendingChangesJson TEXT NOT NULL, PRIMARY KEY(id))")
    }
}

internal val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE workouts ADD COLUMN hasStarted INTEGER NOT NULL DEFAULT 1")
    }
}

internal val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE chat_messages ADD COLUMN attachmentsJson TEXT NOT NULL DEFAULT '[]'")
    }
}

internal val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE memory_notes ADD COLUMN kind TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE memory_notes ADD COLUMN memoryKey TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE assistant_state ADD COLUMN coachMemoryThroughMessageId TEXT NOT NULL DEFAULT ''")
    }
}

internal val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS chat_messages_fts USING FTS4(`messageId` TEXT NOT NULL, `searchTerms` TEXT NOT NULL, tokenize=unicode61, notindexed=`messageId`)")
        db.query("SELECT id, content FROM chat_messages").use { cursor ->
            while (cursor.moveToNext()) {
                db.execSQL("INSERT INTO chat_messages_fts(messageId, searchTerms) VALUES (?, ?)",
                    arrayOf(cursor.getString(0), memorySearchTerms(cursor.getString(1))))
            }
        }
    }
}

