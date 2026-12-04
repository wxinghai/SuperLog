package com.xinghai.starlog.ai

import com.xinghai.starlog.domain.*
import com.xinghai.starlog.data.memorySearchTerms
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachMemoryTest {
    @Test fun firstMarkdownHandoffReachesTheModelWithNoPresetPlansOrMemory() = runBlocking {
        val repository = MemoryTestRepository()
        val document = ChatAttachment("handoff.md", "text/markdown", markdownText = "# Handoff\n\nDocument-only marker.")
        val gateway = object : ToolCapableAiCoachGateway {
            override suspend fun nextTurn(request: CoachRequest, prior: List<JSONObject>): ModelTurn {
                if (request.memoryMaintenance) return ModelTurn("NO_MEMORY_CHANGE")
                assertTrue(request.context.plans.isEmpty())
                assertTrue(request.context.memory.isEmpty())
                assertTrue(request.context.coachMemory.isEmpty())
                assertEquals(document, request.attachments.single())
                assertEquals(document.markdownText, prior.single().getJSONArray("attachments").getJSONObject(0).getString("markdownText"))
                return ModelTurn("收到文档。")
            }
        }
        CoachService(repository, gateway).send("请阅读交接文档", listOf(document))
        val result = repository.snapshots.first()
        assertEquals(document, result.messages.first().attachments.single())
        assertEquals("收到文档。", result.messages.last().content)
    }

    @Test
    fun explicitMemoryWritesArePersistentAndReplaceByKindAndKey() = runBlocking {
        val repository = MemoryTestRepository()
        val service = CoachService(repository, MemoryTestGateway())

        val first = JSONObject().put("operations", org.json.JSONArray().put(JSONObject()
            .put("action", "UPSERT").put("kind", "PROGRAM_RULE").put("key", "12-week bench cycle")
            .put("content", "12 周卧推计划，每周按完成情况调整")))
        val second = JSONObject().put("operations", org.json.JSONArray().put(JSONObject()
            .put("action", "UPSERT").put("kind", "PROGRAM_RULE").put("key", "12-week bench cycle")
            .put("content", "前 4 周增加次数，之后逐步增加重量")))

        service.executeMemoryToolForTest(first)
        service.executeMemoryToolForTest(second)

        val memory = repository.snapshots.first().memory.single()
        assertEquals("前 4 周增加次数，之后逐步增加重量", memory.content)
        assertEquals("PROGRAM_RULE", memory.kind)
        assertEquals("12-week bench cycle", memory.key)
    }

    @Test fun globalAgreementIsAvailableToAnotherModelAfterChatIsCleared() = runBlocking {
        val repository = MemoryTestRepository()
        repository.update { it.copy(messages = listOf(ChatMessage(role = ChatRole.ASSISTANT,
            content = "周三夜班，今后把固定事项排在其他晚上，可以吗？"))) }
        val firstModel = object : ToolCapableAiCoachGateway {
            override suspend fun nextTurn(request: CoachRequest, prior: List<JSONObject>): ModelTurn {
                if (!request.memoryMaintenance) return ModelTurn("好的。")
                assertTrue(request.prompt.contains("周三夜班"))
                assertTrue(request.prompt.contains("就按这个来"))
                val operation = JSONObject().put("action", "UPSERT").put("key", "固定值班")
                    .put("kind", "排班日历").put("content", "每周三晚值班，避开固定安排")
                return ModelTurn("", listOf(ToolCall("1", MEMORY_CHANGE_TOOL,
                    JSONObject().put("operations", org.json.JSONArray().put(operation)))))
            }
        }
        CoachService(repository, firstModel).send("就按这个来")
        val saved = repository.snapshots.first()
        assertEquals(saved.messages.last().id, saved.coachMemoryThroughMessageId)
        repository.update { it.copy(messages = emptyList(), coachMemoryThroughMessageId = null) }
        val nextModel = object : ToolCapableAiCoachGateway {
            override suspend fun nextTurn(request: CoachRequest, prior: List<JSONObject>): ModelTurn {
                if (request.memoryMaintenance) return ModelTurn("NO_MEMORY_CHANGE")
                assertTrue(request.context.recentMessages.isEmpty())
                assertEquals("每周三晚值班，避开固定安排", request.context.memory.single().content)
                return ModelTurn("这周避开周三晚上。")
            }
        }
        CoachService(repository, nextModel).send("帮我排下周训练")
        val latest = repository.snapshots.first()
        assertEquals("这周避开周三晚上。", latest.messages.last().content)
        assertEquals(latest.messages.last().id, latest.coachMemoryThroughMessageId)
    }

    @Test
    fun chatHistorySearchIncludesChineseAdjacentTerms() {
        val indexed = memorySearchTerms("我喜欢吃三文鱼。卧推使用渐进负荷")
        assertTrue(indexed.contains("三文"))
        assertTrue(indexed.contains("文鱼"))
        assertTrue(indexed.contains("渐进"))
    }
}

private class MemoryTestGateway : ToolCapableAiCoachGateway {
    override suspend fun nextTurn(request: CoachRequest, prior: List<JSONObject>) = ModelTurn("NO_MEMORY_CHANGE")
}

private class MemoryTestRepository : StarLogRepository {
    private val state = MutableStateFlow(StoreSnapshot())
    override val snapshots: Flow<StoreSnapshot> = state
    override suspend fun update(transform: (StoreSnapshot) -> StoreSnapshot) {
        state.value = transform(state.value)
    }
    override suspend fun searchMessages(query: String, limit: Int): List<String> = emptyList()
    override suspend fun exportBackup(): String = ""
    override suspend fun importBackup(json: String) = Unit
}

private suspend fun CoachService.executeMemoryToolForTest(arguments: JSONObject) =
    executeMemoryChanges(ToolCall("test", MEMORY_CHANGE_TOOL, arguments))
