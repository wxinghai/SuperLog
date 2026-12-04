package com.xinghai.starlog.data

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.xinghai.starlog.ai.AiProviderConfig
import com.xinghai.starlog.ai.AiProviderStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackupDocumentTest {
    private fun isolated(base: Context, tag: String) = object : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int) =
            base.getSharedPreferences("$tag-$name", mode)
        override fun getApplicationContext(): Context = this
    }

    private fun open(context: Context) = Room.inMemoryDatabaseBuilder(context, StarLogDatabase::class.java).build()

    @Test fun firstRunSeedsStarterCatalogInsteadOfAnEmptyJournal() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = open(context)
        try {
            val snapshot = RoomStarLogRepository(db, context).snapshots.first()
            assertTrue(snapshot.exercises.isNotEmpty())
            assertTrue(snapshot.workouts.isEmpty())
        } finally { db.close() }
    }

    @Test fun retiredPrototypePayloadIsRejectedWithoutTouchingTheJournal() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = open(context)
        try {
            val repo = RoomStarLogRepository(db, context)
            val before = repo.snapshots.first()
            val legacy = JSONObject().put("prototype", "Super Log").put("version", 1)
                .put("data", JSONObject().put("catalog", JSONArray())).toString()
            val error = runCatching { repo.importBackup(legacy) }.exceptionOrNull()
            assertTrue(error is BackupValidationException)
            assertEquals(before, repo.snapshots.first())
        } finally { db.close() }
    }

    @Test fun nativeBackupStillCarriesAndRestoresTheModelConfiguration() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val source = isolated(base, "backup-source")
        val db = open(source)
        try {
            val config = AiProviderConfig("Custom", "本地网关", "http://10.0.0.2:8000", "qwen3")
            AiProviderStore(source).restore(config)
            val backup = RoomStarLogRepository(db, source).exportBackup()
            assertEquals("qwen3", JSONObject(backup).getJSONObject("model").getString("id"))

            val target = isolated(base, "backup-target")
            val restoredDb = open(target)
            try {
                RoomStarLogRepository(restoredDb, target).importBackup(backup)
                val restored = AiProviderStore(target).read()
                assertEquals("qwen3", restored.model)
                assertEquals("http://10.0.0.2:8000", restored.baseUrl)
                assertEquals("本地网关", restored.name)
            } finally { restoredDb.close() }
        } finally { db.close() }
    }
}
