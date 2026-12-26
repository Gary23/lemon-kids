package com.lemonkids.shared.repository.impl

import android.util.Log
import com.lemonkids.shared.auth.TaskSessionGuard
import kotlinx.coroutines.CancellationException
import com.lemonkids.shared.model.Task
import com.lemonkids.shared.model.TaskRecurrenceType
import com.lemonkids.shared.model.GrowthDomain
import com.lemonkids.shared.repository.TaskRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SupabaseTaskRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val sessionGuard: TaskSessionGuard
) : TaskRepository {

    companion object {
        private const val TAG = "SupabaseTaskRepo"
    }

    private val postgrest get() = supabase.pluginManager.getPlugin(Postgrest)
    private val auth get() = supabase.pluginManager.getPlugin(Auth)
    /** 本进程内任务写入后的即时刷新信号，避免界面只能等待轮询。 */
    private val taskRefreshEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * 编辑任务同时包含字符串、整数、可空值及星期数组。不能以 Map<String, Any?>
     * 提交：Supabase/Kotlinx Serialization 无法为 Any 推导序列化器，保存会在请求
     * 发出前失败。这里显式构造 JSON，使单日和重复日程的编辑使用同一份载荷。
     */
    private fun Task.toUpdatePayload(includeDueDate: Boolean): JsonObject {
        val fields = mutableMapOf<String, JsonElement>(
            "title" to JsonPrimitive(title),
            "category" to JsonPrimitive(category),
            "reward_points" to JsonPrimitive(rewardPoints),
            "penalty_points" to JsonPrimitive(penaltyPoints),
            "due_time" to (dueTime?.let(::JsonPrimitive) ?: JsonNull),
            "recurrence_type" to JsonPrimitive(recurrenceType.name.lowercase()),
            "recurrence_weekdays" to JsonArray(recurrenceWeekdays.map(::JsonPrimitive)),
            "recurrence_end_date" to (recurrenceEndDate?.let(::JsonPrimitive) ?: JsonNull)
        )
        fields["growth_domain"] = growthDomain?.let(::JsonPrimitive) ?: JsonNull
        // 批量同步重复日程时，每条任务必须保留自己的发生日期。
        if (includeDueDate) fields["due_date"] = JsonPrimitive(dueDate)
        return JsonObject(fields)
    }

    /**
     * 检查 auth session 是否有效，RLS 在 session 无效时会返回空列表而非报错，
     * 必须在此拦截以避免空列表覆盖已有数据
     */
    private fun isSessionValid(): Boolean = auth.currentSessionOrNull() != null

    override suspend fun refreshTasks() {
        // 应用长时间后台后 access token 可能已过期；先完成 SDK 初始化并刷新 token，
        // 再通知所有正在观察任务的页面立即重试，避免只能等下一次一分钟轮询。
        runCatching {
            if (sessionGuard.enabled) {
                sessionGuard.ensureReady()
            } else {
                auth.awaitInitialization()
                if (auth.currentSessionOrNull() != null) auth.refreshCurrentSession()
            }
        }.onFailure {
            if (it is CancellationException) throw it
            Log.w(TAG, "前台刷新任务会话失败 (${it.javaClass.simpleName})")
        }
        taskRefreshEvents.tryEmit(Unit)
    }

    override fun observeTodayTasks(childId: String, date: String): Flow<List<Task>> =
        callbackFlow {
            val fetchMutex = Mutex()
            suspend fun fetch() {
                fetchMutex.withLock { try {
                    if (!sessionGuard.enabled && !isSessionValid()) return
                    val tasks = sessionGuard.execute(childId) {
                        postgrest.from("tasks").select {
                            filter { eq("child_id", childId); eq("due_date", date) }
                            order("sort_order", Order.ASCENDING)
                            order("created_at", Order.ASCENDING)
                            order("id", Order.ASCENDING)
                        }.decodeList<Task>()
                    }
                    trySend(tasks.filter { it.deletedAt == null })
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.w(TAG, "读取当日任务失败 (${error.javaClass.simpleName})")
                } }
            }
            fetch()
            launch { taskRefreshEvents.collect { fetch() } }
            launch { while (true) { delay(120_000); fetch() } }
            awaitClose { }
        }

    override fun observeTasksForDate(childId: String, date: String): Flow<List<Task>> =
        observeTodayTasks(childId, date)

    override fun observeChildTasks(childId: String): Flow<List<Task>> = callbackFlow {
        val fetchMutex = Mutex()
        suspend fun fetch() {
            fetchMutex.withLock { try {
                if (!sessionGuard.enabled && !isSessionValid()) return
                val tasks = sessionGuard.execute(childId) {
                    postgrest.from("tasks").select {
                        filter { eq("child_id", childId) }
                        order("due_date", Order.ASCENDING)
                        order("sort_order", Order.ASCENDING)
                        order("created_at", Order.ASCENDING)
                        order("id", Order.ASCENDING)
                    }.decodeList<Task>()
                }
                trySend(tasks.filter { it.deletedAt == null })
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    // 保留上一次已展示的数据，下一次轮询或写入信号会重试。
                    Log.w(TAG, "读取孩子任务失败 (${error.javaClass.simpleName})")
                } }
        }
        fetch()
        launch { taskRefreshEvents.collect { fetch() } }
        launch { while (true) { delay(120_000); fetch() } }
        awaitClose { }
    }

    override fun observeDeletedTasks(familyId: String): Flow<List<Task>> =
        callbackFlow {
            val fetchMutex = Mutex()
            suspend fun fetch() {
                fetchMutex.withLock { try {
                    if (!isSessionValid()) return
                    val tasks = postgrest.from("tasks").select {
                        filter { eq("family_id", familyId) }
                    }.decodeList<Task>()
                    trySend(tasks.filter { it.deletedAt != null })
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.w(TAG, "读取回收站任务失败 familyId=$familyId", error)
                } }
            }
            fetch()
            launch { taskRefreshEvents.collect { fetch() } }
            launch { while (true) { delay(120_000); fetch() } }
            awaitClose { }
        }

    override suspend fun getMonthTasks(childId: String, year: Int, month: Int): List<Task> {
        val startDate = "%04d-%02d-01".format(year, month)
        val endDate = "%04d-%02d-31".format(year, month)
        val tasks = sessionGuard.execute(childId) {
            postgrest.from("tasks").select {
                filter { eq("child_id", childId); gte("due_date", startDate); lte("due_date", endDate) }
                order("due_date", Order.ASCENDING)
                order("sort_order", Order.ASCENDING)
                order("created_at", Order.ASCENDING)
                order("id", Order.ASCENDING)
            }.decodeList<Task>()
        }
        return tasks.filter { it.deletedAt == null }
    }

    override suspend fun createTask(task: Task): Result<String> = runCatching {
        postgrest.from("tasks").insert(task.copy(growthDomain = task.growthDomain ?: GrowthDomain.OTHER)) { select() }.decodeSingle<Task>().id
    }.onSuccess { taskId ->
        Log.i(TAG, "任务创建成功 taskId=$taskId childId=${task.childId} dueDate=${task.dueDate}")
    }.onFailure { error ->
        // 不记录标题和描述，避免将家庭内容写入设备日志；保留服务端异常用于排查鉴权、RLS 与字段校验问题。
        Log.e(
            TAG,
            "任务创建失败 familyId=${task.familyId} childId=${task.childId} dueDate=${task.dueDate} " +
                "recurrence=${task.recurrenceType} seriesId=${task.recurrenceSeriesId}",
            error
        )
    }

    override suspend fun createTasksFromSelection(
        childId: String,
        categoryId: String?,
        templateId: String?,
        selectedTemplateIds: List<String>?,
        dueDate: String,
        endDate: String,
        recurrenceType: TaskRecurrenceType,
        recurrenceWeekdays: List<Int>
    ): Result<List<Task>> = runCatching {
        postgrest.rpc(
            function = "create_tasks_from_selection",
            // 参数包含字符串、可空 UUID 和整数数组。显式 JSON 避免被推导为
            // Map<String, Any?>，否则 Supabase 会在请求发出前抛出序列化异常。
            parameters = JsonObject(
                mapOf(
                    "p_child_id" to JsonPrimitive(childId),
                    "p_category_id" to (categoryId?.let(::JsonPrimitive) ?: JsonNull),
                    "p_template_id" to (templateId?.let(::JsonPrimitive) ?: JsonNull),
                    "p_start_date" to JsonPrimitive(dueDate),
                    "p_end_date" to JsonPrimitive(endDate),
                    "p_recurrence_type" to JsonPrimitive(recurrenceType.name.lowercase()),
                    "p_recurrence_weekdays" to JsonArray(recurrenceWeekdays.sorted().map(::JsonPrimitive)),
                    "p_selected_template_ids" to (selectedTemplateIds?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull)
                )
            )
        ).decodeList<Task>()
    }.onSuccess { tasks ->
        Log.i(TAG, "从任务来源创建成功 childId=$childId tasks=${tasks.size}")
        taskRefreshEvents.tryEmit(Unit)
    }.onFailure { error ->
        Log.e(TAG, "从任务来源创建失败 childId=$childId categoryId=$categoryId templateId=$templateId", error)
    }

    override suspend fun updateTask(task: Task): Result<Unit> = runCatching {
        // 编辑具体任务不能抹掉排程来源；source_* 仅在创建日程时由服务端写入。
        postgrest.from("tasks").update(task.toUpdatePayload(includeDueDate = true)) {
            filter { eq("id", task.id) }
        }
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun updateTaskDescription(taskId: String, description: String): Result<Unit> = runCatching {
        postgrest.rpc(
            function = "update_daily_task_description",
            parameters = mapOf("p_task_id" to taskId, "p_description" to description.trim())
        )
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun updateFutureTasksInSeries(seriesId: String, fromDate: String, task: Task): Result<Unit> = runCatching {
        postgrest.from("tasks").update(task.toUpdatePayload(includeDueDate = false)) {
            filter {
                eq("recurrence_series_id", seriesId)
                gte("due_date", fromDate)
                eq("status", "pending")
            }
        }
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun deleteTask(taskId: String): Result<Unit> = runCatching {
        postgrest.rpc(function = "cancel_task", parameters = mapOf("p_task_id" to taskId))
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun permanentlyDeleteTask(taskId: String): Result<Unit> = runCatching {
        postgrest.rpc(function = "permanently_delete_recyclable_task", parameters = mapOf("p_task_id" to taskId))
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun restoreTask(taskId: String): Result<Unit> = runCatching {
        postgrest.rpc(function = "restore_cancelled_task", parameters = mapOf("p_task_id" to taskId))
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun emptyRecycleBin(familyId: String): Result<Unit> = runCatching {
        postgrest.rpc(
            function = "permanently_delete_recyclable_tasks",
            parameters = mapOf("p_family_id" to familyId)
        )
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun completeTask(taskId: String, childId: String): Result<Unit> =
        runCatching {
            sessionGuard.execute(childId) {
                postgrest.rpc(
                    function = "complete_task",
                    parameters = mapOf("p_task_id" to taskId, "p_child_id" to childId)
                )
                Unit
            }
        }.onFailure {
            if (it is CancellationException) throw it
            Log.w(TAG, "完成任务失败 (${it.javaClass.simpleName})")
        }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun undoCompleteTask(taskId: String, childId: String, rewardPoints: Int): Result<Unit> =
        runCatching {
            sessionGuard.execute(childId) {
                postgrest.rpc(
                    function = "undo_task_completion",
                    parameters = mapOf("p_task_id" to taskId, "p_child_id" to childId)
                )
                Unit
            }
        }.onFailure {
            if (it is CancellationException) throw it
            Log.w(TAG, "撤销任务失败 (${it.javaClass.simpleName})")
        }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun verifyTask(taskId: String): Result<Unit> = runCatching {
        postgrest.from("tasks").update(mapOf("status" to "verified")) {
            filter { eq("id", taskId) }
        }
    }

    override suspend fun getTaskById(taskId: String): Result<Task> = runCatching {
        postgrest.from("tasks").select {
            filter { eq("id", taskId) }
        }.decodeSingle<Task>()
    }

    override suspend fun correctGrowthDomain(taskId: String, growthDomain: String): Result<Unit> = runCatching {
        require(GrowthDomain.isValid(growthDomain))
        postgrest.rpc("correct_task_growth_domain", mapOf("p_task_id" to taskId, "p_growth_domain" to growthDomain))
        Unit
    }.onSuccess { taskRefreshEvents.tryEmit(Unit) }

    override suspend fun reorderTasks(
        childId: String,
        dueDate: String,
        taskIds: List<String>
    ): Result<Unit> = runCatching {
        postgrest.rpc(
            function = "reorder_tasks",
            parameters = JsonObject(
                mapOf(
                    "p_child_id" to JsonPrimitive(childId),
                    "p_due_date" to JsonPrimitive(dueDate),
                    "p_task_ids" to JsonArray(taskIds.map(::JsonPrimitive))
                )
            )
        )
        Unit
    }.onFailure {
        if (it is CancellationException) throw it
        Log.w(TAG, "更新任务排序失败 (${it.javaClass.simpleName})")
    }.onSuccess {
        taskRefreshEvents.tryEmit(Unit)
    }
}
