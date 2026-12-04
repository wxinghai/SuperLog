package com.xinghai.starlog.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import java.util.UUID
import com.xinghai.starlog.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomMemorySearchTest {
    private lateinit var database: StarLogDatabase
    private lateinit var repository: RoomStarLogRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, StarLogDatabase::class.java)
            .addMigrations(*RoomStarLogRepository.migrations)
            .allowMainThreadQueries()
            .build()
        repository = RoomStarLogRepository(database)
    }

    @After fun tearDown() {
        database.close()
    }

    @Test fun chineseChatHistoryCanBeRecalledAfterTheConversationIsSummarized() = runBlocking {
        repository.update { state -> state.copy(messages = listOf(
            ChatMessage(id = "user-memory", role = ChatRole.USER, content = "会议项目名是银杏手册，卧推采用十二周周期渐进训练"),
        ), summaryThrough = System.currentTimeMillis(), conversationSummary = "讨论了工作及训练。") }

        val results = repository.searchMessages("银杏手册 十二周", limit = 5)

        assertTrue(results.any { it.contains("银杏手册") && it.contains("十二周") })
        repository.update { it.copy(messages = emptyList()) }
        assertTrue(repository.searchMessages("银杏手册", limit = 5).isEmpty())
    }

    @Test fun versionEightMigrationBuildsAnIndexOverExistingMessages() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val schema = instrumentation.context.assets.open("com.xinghai.starlog.data.StarLogDatabase/8.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("database")
        }
        val name = "starlog-v8-${UUID.randomUUID()}.db"
        try {
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                val entities = schema.getJSONArray("entities")
                for (index in 0 until entities.length()) {
                    val table = entities.getJSONObject(index)
                    fun sql(statement: String) = statement.replace("\u0024{TABLE_NAME}", table.getString("tableName"))
                    old.execSQL(sql(table.getString("createSql")))
                    val indices = table.optJSONArray("indices") ?: continue
                    for (i in 0 until indices.length()) old.execSQL(sql(indices.getJSONObject(i).getString("createSql")))
                }
                old.execSQL("INSERT INTO store_metadata VALUES (1, 1)")
                old.execSQL("INSERT INTO settings VALUES (1, 90, 1, 1)")
                old.execSQL("INSERT INTO memory_notes VALUES ('m', 0, '旧习惯', 1)")
                old.execSQL("INSERT INTO chat_messages(rowid,id,position,role,content,createdAt,attachmentsJson) VALUES (42,'old',0,'USER','原来的周三夜班',1,'[]')")
                old.version = 8
            }
            val migrated = Room.databaseBuilder(context, StarLogDatabase::class.java, name)
                .addMigrations(*RoomStarLogRepository.migrations).build()
            try {
                val store = RoomStarLogRepository(migrated)
                assertEquals("旧习惯", store.snapshots.first().memory.single().content)
                assertEquals(listOf("用户：原来的周三夜班"), store.searchMessages("周三夜班"))
            } finally { migrated.close() }
        } finally { context.deleteDatabase(name) }
    }
}
