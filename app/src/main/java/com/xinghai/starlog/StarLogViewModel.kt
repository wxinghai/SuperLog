package com.xinghai.starlog

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.xinghai.starlog.data.ExerciseImportCodec
import com.xinghai.starlog.data.ExerciseImportResult
import com.xinghai.starlog.data.RoomStarLogRepository
import com.xinghai.starlog.ai.*
import com.xinghai.starlog.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job

class StarLogViewModel(private val repository: StarLogRepository) : ViewModel() {
    private var coachService: CoachService? = null
    private var coachRequestJob: Job? = null
    private var providerStore: AiProviderStore? = null
    val coachProgress = MutableStateFlow<String?>(null)
    val coachBusy = MutableStateFlow(false)
    private val eventChannel = Channel<String>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()
    private val destinationChannel = Channel<String>(Channel.BUFFERED)
    val destinations = destinationChannel.receiveAsFlow()
    val loadError = MutableStateFlow<String?>(null)
    val snapshot = repository.snapshots.map<StoreSnapshot, StoreSnapshot?> { it }
        .catch { e -> loadError.value = e.message ?: "无法读取本机数据库" }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    // Preserve user-action order even when IO dispatchers schedule tasks concurrently.
    private data class Mutation(val transform: (StoreSnapshot) -> StoreSnapshot, val destination: String? = null)
    private val changes = Channel<Mutation>(Channel.UNLIMITED)
    init {
        viewModelScope.launch {
            for (block in changes) {
                try {
                    repository.update(block.transform)
                    block.destination?.let { destinationChannel.send(it) }
                }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { eventChannel.send(e.message ?: "保存失败，请重试") }
            }
        }
    }
    private fun change(destination: String? = null, block: (StoreSnapshot) -> StoreSnapshot) {
        changes.trySend(Mutation(block, destination))
    }
    fun savePlan(plan: TrainingPlan) = change { CalendarEngine.savePlan(it, plan) }
    fun deletePlan(id: String) = change { CalendarEngine.deletePlan(it, id) }
    fun addExercise(exercise: Exercise) = change { ExerciseLibraryEngine.add(it, exercise) }
    fun deleteExercise(id: String) = change { ExerciseLibraryEngine.delete(it, id) }
    fun openPlanWorkout(planId: String) = change("edit-plan:$planId") { CalendarEngine.start(it, planId) }
    fun startScheduledWorkout(planId: String) = change("edit-plan:$planId") { state ->
        val opened = CalendarEngine.start(state, planId)
        val session = (listOfNotNull(opened.activeWorkout) + opened.inactiveWorkouts).first { it.planId == planId }
        if (session.exercises.isEmpty()) opened else CalendarEngine.editSession(opened, session.id) { CalendarEngine.beginWorkout(it, session.id) }
    }
    fun startNewWorkout(calendarDate: String) {
        val id = newId()
        change("workout:$id") { CalendarEngine.startNew(it, calendarDate, id = id) }
    }
    fun beginWorkout(id: String) = change { state ->
        if (state.workouts.any { it.id == id }) CalendarEngine.resumeCompleted(state, id)
        else CalendarEngine.editSession(state, id) { CalendarEngine.beginWorkout(it, id) }
    }
    fun continueWorkout(id: String) = change("workout:$id") { state ->
        CalendarEngine.editSession(state, id) { CalendarEngine.resumeWorkout(it) }
    }
    fun saveWorkoutAndReturn(session: WorkoutSession) = change("calendar") { state ->
        CalendarEngine.editSession(state, session.id) { CalendarEngine.saveAndReturn(it, checkNotNull(it.activeWorkout)) }
    }
    fun updateWorkout(session: WorkoutSession, baseline: WorkoutSession) = change { state ->
        CalendarEngine.applyEditorUpdate(state, session, baseline)
    }
    fun finishWorkout(id: String) = change("celebrate:$id") { state ->
        requireNotNull(state.session(id)) { "找不到这条训练记录" }
        CalendarEngine.editSession(state, id) { CalendarEngine.finish(it) }
    }
    private fun changeRest(transform: (WorkoutSession) -> WorkoutSession) {
        val sessionId = snapshot.value?.activeWorkout?.id ?: return
        change { state ->
            val current = state.activeWorkout
            if (current == null || current.id != sessionId) state
            else state.copy(activeWorkout = transform(current))
        }
    }
    fun toggleRestPause() = changeRest { RestTimerEngine.togglePause(it) }
    fun adjustRest(deltaSeconds: Int) = changeRest { RestTimerEngine.adjustActiveRest(it, deltaSeconds) }
    fun adjustExerciseRest(id: String, exerciseId: String, deltaSeconds: Int) = change { state ->
        CalendarEngine.editSession(state, id) { it.copy(activeWorkout = RestTimerEngine.adjustExerciseRest(checkNotNull(it.activeWorkout), exerciseId, deltaSeconds)) }
    }
    fun skipRest() = changeRest { RestTimerEngine.skip(it) }
    fun dismissExpiredRest(sessionId: String, deadline: Long) = change { state ->
        val current = state.activeWorkout
        if (current == null) state else {
            val dismissed = RestTimerEngine.dismissExpiredRest(current, sessionId, deadline)
            if (dismissed == current) state else state.copy(activeWorkout = dismissed)
        }
    }
    fun discardWorkout(id: String) = change("calendar") { state ->
        if (state.workouts.any { it.id == id }) CalendarEngine.deleteRecord(state, id)
        else CalendarEngine.editSession(state, id) { it.copy(activeWorkout = null) }
    }
    fun deleteEditedPlan(id: String) = change("calendar") { state ->
        val draft = requireNotNull(state.session(id))
        require(!draft.hasStarted) { "训练状态已变更，请重新打开" }
        val withoutDraft = CalendarEngine.editSession(state, id) { it.copy(activeWorkout = null) }
        CalendarEngine.deletePlan(withoutDraft, requireNotNull(draft.planId))
    }
    fun deleteWorkout(id: String) = change { CalendarEngine.deleteRecord(it, id) }
    fun saveSettings(settings: UserSettings) = change { it.copy(settings = settings) }
    fun remember(content: String) = change {
        require(content.isNotBlank() && content.length <= 2000) { "记忆内容应为 1–2000 字" }
        it.copy(memory = it.memory + MemoryNote(content = content.trim()))
    }
    fun forget(id: String) = change { it.copy(memory = it.memory.filterNot { m -> m.id == id }) }
    fun updateMemory(id: String, content: String) = change {
        require(content.isNotBlank() && content.length <= 2000) { "记忆内容应为 1–2000 字" }
        it.copy(memory = it.memory.map { memory ->
            if (memory.id == id) memory.copy(content = content.trim(), updatedAt = System.currentTimeMillis()) else memory
        })
    }
    fun clearMessages() {
        cancelCoachRequest()
        change {
            it.copy(messages = emptyList(), conversationSummary = "", summaryThrough = 0,
                coachMemoryThroughMessageId = null, pendingPlanChanges = emptyList(), pendingExerciseChanges = emptyList())
        }
    }
    suspend fun sendCoachMessage(text: String, attachments: List<ChatAttachment> = emptyList()) {
        val service = checkNotNull(coachService) { "训练助手尚未初始化" }
        val requestJob = currentCoroutineContext().job
        coachRequestJob = requestJob
        coachBusy.value = true
        try {
            service.send(text, attachments)
        } finally {
            if (coachRequestJob === requestJob) {
                coachRequestJob = null
                coachBusy.value = false
            }
        }
    }
    fun cancelCoachRequest() { coachRequestJob?.cancel() }
    suspend fun confirmCoachChange(id: String, confirm: Boolean): String =
        checkNotNull(coachService) { "训练助手尚未初始化" }.confirmChange(id, confirm)
    fun configureCoach(context: Context) {
        if (coachService != null) return
        val store = AiProviderStore(context.applicationContext)
        providerStore = store
        coachService = CoachService(repository, OpenAiCompatibleCoachGateway(store))
        viewModelScope.launch { coachService?.progress?.collect { coachProgress.value = it } }
    }
    fun supportsVisionAttachments(): Boolean {
        val store = checkNotNull(providerStore)
        return store.supportsVision(store.read())
    }
    fun providerStore(): AiProviderStore = checkNotNull(providerStore)
    suspend fun exportBackup() = repository.exportBackup()
    suspend fun importBackup(json: String) = repository.importBackup(json)
    suspend fun importExercises(json: String): ExerciseImportResult {
        val incoming = withContext(Dispatchers.Default) { ExerciseImportCodec.decode(json) }
        var added = 0
        repository.update { state ->
            val newExercises = ExerciseImportCodec.newExercises(state.exercises, incoming)
            added = newExercises.size
            state.copy(exercises = state.exercises + newExercises)
        }
        return ExerciseImportResult(added, incoming.size - added)
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                StarLogViewModel(RoomStarLogRepository(context.applicationContext)) as T
        }
    }
}


