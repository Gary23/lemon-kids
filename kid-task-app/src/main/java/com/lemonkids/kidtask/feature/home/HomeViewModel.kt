package com.lemonkids.kidtask.feature.home

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.Category
import com.lemonkids.shared.model.Task
import com.lemonkids.shared.model.TaskStatus
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.CategoryRepository
import com.lemonkids.shared.repository.RewardRepository
import com.lemonkids.shared.repository.TaskRepository
import com.lemonkids.kidtask.ui.components.TaskUiItem
import com.lemonkids.kidtask.util.KidTtsManager
import com.lemonkids.kidtask.util.TaskTtsTextFormatter
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import java.time.LocalDate
import javax.inject.Inject

data class HomeUiState(
    /** 今日任务 */
    val todayTasks: List<TaskUiItem> = emptyList(),
    /** 家长端配置的任务分类，保持配置创建顺序及稳定的分类标识。 */
    val categories: List<Category> = emptyList(),
    val points: Int = 0,
    /** 首次真实积分流结果到达前，不能把默认 0 解释为账户余额。 */
    val isPointsLoaded: Boolean = false,
    val isPointsLoadTimedOut: Boolean = false,
    val previousPoints: Int = 0,
    val earnedPoints: Int = 0,
    val showPointsAnimation: Boolean = false,
    val allTasksDoneToday: Boolean = false,
    val showCelebration: Boolean = false,
    val isLoading: Boolean = false,
    /** 顶栏手动刷新中；仅驱动刷新按钮旋转，不遮挡已有任务列表。 */
    val isManualRefreshing: Boolean = false,
    /** 首屏任务和分类均已取得首次结果（或加载超时），才能渲染分类列表。 */
    val isInitialDataReady: Boolean = false,
    /** 分类读取失败：保留已有分类继续使用，同时提示可重试，不退出首页。 */
    val categoriesLoadFailed: Boolean = false,
    /** 已本地反馈、正在同步到服务端的任务；不再用全屏加载遮挡列表。 */
    val syncingTaskIds: Set<String> = emptySet(),
    val confirmDialogTaskId: String? = null,
    val undoDialogTaskId: String? = null,
    val actionError: String? = null,
    val orderError: String? = null,
    /** null 表示尚未手动排序，继续使用默认分类顺序。 */
    val pendingOrderIds: List<String>? = null
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val taskRepository: TaskRepository,
    private val authRepository: AuthRepository,
    private val categoryRepository: CategoryRepository,
    private val rewardRepository: RewardRepository,
    private val ttsManager: KidTtsManager,
    @ApplicationContext private val appContext: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState(isLoading = true))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var celebrateShownToday = false
    private var lastCelebrateDate: String = ""
    /** 首屏需同时等待任务与分类，避免两个独立请求先后返回导致分类重排。 */
    private var initialTasksLoaded = false
    private var initialCategoriesLoaded = false
    private var initialLoadTimedOut = false
    private var categoriesFamilyId: String? = null
    private var categoriesJob: Job? = null
    private val manualRefreshCoordinator = ManualRefreshCoordinator()
    private var manualRefreshJob: Job? = null
    /** 等待仓库返回新快照期间保留本地状态，避免旧的轮询结果把卡片改回去。 */
    private val optimisticTaskStatuses = mutableMapOf<String, TaskStatus>()
    private val taskActions = TaskActionRunner()
    private var taskChildId: String? = null
    private var latestTaskStatuses: Map<String, TaskStatus> = emptyMap()
    private val orderStore = HomeTaskOrderStore(appContext)
    private val orderWriteMutex = Mutex()
    private var orderWriteRevision = 0L
    private var orderChildId: String? = null
    private var orderDate: String? = null
    private var lastPrefetchedTodaySignature: List<String> = emptyList()

    init {
        loadData()
    }

    private fun loadData() {
        viewModelScope.launch {
            val userId = authRepository.currentUserId ?: return@launch
            val user = authRepository.observeCurrentUser().first() ?: return@launch
            taskChildId = userId
            loadOrderFor(userId, LocalDate.now().toString())

            user.familyId?.takeIf { it.isNotBlank() }?.let { familyId ->
                startCategories(familyId)
            } ?: run {
                // 未加入家庭的账号没有分类数据源，不应让首屏一直等待。
                initialCategoriesLoaded = true
            }

            launch {
                // 观察所有任务（非删除），在内存中分类过滤
                taskRepository.observeChildTasks(userId).collect { tasks ->
                    if (!isCurrentTaskUser(userId)) return@collect
                    manualRefreshCoordinator.onTasksEmitted()
                    latestTaskStatuses = tasks.associate { it.id to it.status }
                    val today = LocalDate.now()
                    val todayStr = today.toString()
                    loadOrderFor(userId, todayStr)
                    reconcileOptimisticStatuses(tasks)
                    val displayedTasks = tasks.map { task ->
                        optimisticTaskStatuses[task.id]?.let { task.copy(status = it) } ?: task
                    }

                    val todayDomainTasks = displayedTasks.filter { it.dueDate == todayStr }
                    val todayTasks = todayDomainTasks
                        .map { it.toUiItem() }
                        .sortedWith(taskSort)

                    initialTasksLoaded = true
                    val isInitialDataReady = initialCategoriesLoaded || initialLoadTimedOut

                    val pendingIds = todayTasks.filterNot { it.status == "DONE" || it.status == "VERIFIED" }
                        .map { it.id }.toSet()
                    _uiState.value.pendingOrderIds?.let { saved ->
                        val pruned = saved.filter { it in pendingIds }
                        if (pruned != saved) {
                            _uiState.value = _uiState.value.copy(pendingOrderIds = pruned)
                            val revision = ++orderWriteRevision
                            viewModelScope.launch {
                                if (!writeOrder(userId, todayStr, pruned, revision) &&
                                    revision == orderWriteRevision) {
                                    _uiState.value = _uiState.value.copy(orderError = "排序保存失败，请重试")
                                }
                            }
                        }
                    }

                    val allDone = todayTasks.isNotEmpty() && todayTasks.all {
                        it.status == "DONE" || it.status == "VERIFIED"
                    }
                    if (lastCelebrateDate != todayStr) {
                        celebrateShownToday = false
                        lastCelebrateDate = todayStr
                    }
                    val shouldCelebrate = allDone && _uiState.value.syncingTaskIds.isEmpty() &&
                        !celebrateShownToday && _uiState.value.todayTasks.isNotEmpty()
                    if (shouldCelebrate) celebrateShownToday = true

                    _uiState.value = _uiState.value.copy(
                        isLoading = !isInitialDataReady,
                        isInitialDataReady = isInitialDataReady,
                        todayTasks = todayTasks,
                        allTasksDoneToday = allDone,
                        showCelebration = if (shouldCelebrate) true else _uiState.value.showCelebration
                    )
                    val todaySignature = todayDomainTasks.map {
                        "${it.id}|${TaskTtsTextFormatter.buildSpokenText(it.title, it.description)}"
                    }
                    if (todaySignature != lastPrefetchedTodaySignature) {
                        lastPrefetchedTodaySignature = todaySignature
                        ttsManager.prefetch(todayDomainTasks)
                    }
                }
            }

            // 超时兜底：首次加载超过 8 秒仍无数据，退出 loading 显示空状态
            launch {
                kotlinx.coroutines.delay(8000)
                if (!initialTasksLoaded || !initialCategoriesLoaded) {
                    initialLoadTimedOut = true
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isInitialDataReady = true
                    )
                }
            }

            launch {
                rewardRepository.getCurrentPoints(userId).collect { points ->
                    manualRefreshCoordinator.onPointsEmitted()
                    _uiState.value = _uiState.value.copy(
                        points = points,
                        isPointsLoaded = true,
                        isPointsLoadTimedOut = false
                    )
                }
            }

            launch {
                kotlinx.coroutines.delay(8000)
                if (!_uiState.value.isPointsLoaded) {
                    _uiState.value = _uiState.value.copy(isPointsLoadTimedOut = true)
                }
            }
        }
    }

    /**
     * 分类是首页的辅助数据：读取失败只提示并退避重试，保留已展示的分类和任务，
     * 绝不让一次请求超时终止页面或进程。
     */
    private fun startCategories(familyId: String) {
        categoriesFamilyId = familyId
        categoriesJob?.cancel()
        categoriesJob = viewModelScope.launch {
            categoryRepository.observeCategories(familyId).collectKeepingLastValue(
                onValue = { categories ->
                    initialCategoriesLoaded = true
                    val isInitialDataReady = initialTasksLoaded || initialLoadTimedOut
                    _uiState.value = _uiState.value.copy(
                        categories = categories.filter { it.name.isNotBlank() },
                        categoriesLoadFailed = false,
                        isLoading = !isInitialDataReady,
                        isInitialDataReady = isInitialDataReady
                    )
                },
                onRecovered = {
                    _uiState.value = _uiState.value.copy(categoriesLoadFailed = false)
                },
                onFailure = { error, _ ->
                    Log.w(TAG, "分类读取失败，保留已展示内容 (${error.javaClass.simpleName})")
                    // 失败也代表分类已给出首次结论，避免首屏继续等满 8 秒。
                    initialCategoriesLoaded = true
                    val isInitialDataReady = initialTasksLoaded || initialLoadTimedOut
                    _uiState.value = _uiState.value.copy(
                        categoriesLoadFailed = true,
                        isLoading = !isInitialDataReady,
                        isInitialDataReady = isInitialDataReady
                    )
                }
            )
        }
    }

    /** 用户点击“重试”或回到前台时重新订阅分类；先取消旧订阅，避免并发重复请求。 */
    fun retryCategories() {
        val familyId = categoriesFamilyId ?: return
        startCategories(familyId)
    }

    /** 在今日任务列表中查找指定 ID 的任务 */
    private fun findTaskById(taskId: String): TaskUiItem? =
        _uiState.value.todayTasks.find { it.id == taskId }

    fun markTaskDone(taskId: String) {
        performTaskAction(taskId, completing = true)
    }

    fun confirmTaskDone(taskId: String) = performTaskAction(taskId, completing = true)

    fun markTaskUndo(taskId: String) {
        performTaskAction(taskId, completing = false)
    }

    fun confirmTaskUndo(taskId: String) = performTaskAction(taskId, completing = false)

    private fun performTaskAction(taskId: String, completing: Boolean) {
        val task = findTaskById(taskId) ?: return
        if (taskId in _uiState.value.syncingTaskIds) return
        if (completing == (task.status == "DONE" || task.status == "VERIFIED")) return
        if (!taskActions.tryStart(taskId)) return
        _uiState.value = _uiState.value.copy(
            confirmDialogTaskId = null,
            undoDialogTaskId = null,
            actionError = null,
            syncingTaskIds = _uiState.value.syncingTaskIds + taskId
        )
        // 立即进入 try/finally，即使 ViewModel 恰在取消中，也能释放入口占位。
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val originalStatus = TaskStatus.entries.firstOrNull { it.name == task.status } ?: TaskStatus.PENDING
            var operationUserId: String? = null
            suspend fun restoreTaskIfCurrent() {
                if (operationUserId?.let { isCurrentTaskUser(it) } == true) {
                    optimisticTaskStatuses.remove(taskId)
                    updateTaskStatusInUi(taskId, latestTaskStatuses[taskId] ?: originalStatus)
                }
            }
            taskActions.execute(
                taskId = taskId,
                request = {
                    val userId = authRepository.currentUserId
                        ?: authRepository.observeCurrentUser().first()?.uid
                        ?: throw IllegalStateException("No current task user")
                    check(taskChildId == null || taskChildId == userId) { "Task account changed" }
                    operationUserId = userId
                    applyOptimisticStatus(taskId, if (completing) TaskStatus.VERIFIED else TaskStatus.PENDING)
                    if (completing) taskRepository.completeTask(taskId, userId)
                    else taskRepository.undoCompleteTask(taskId, userId, task.rewardPoints)
                },
                onSuccess = {
                    if (operationUserId?.let { isCurrentTaskUser(it) } == true) {
                        if (completing) {
                            removeCompletedFromOrder(taskId)
                            _uiState.value = _uiState.value.copy(
                                previousPoints = _uiState.value.points,
                                earnedPoints = task.rewardPoints,
                                showPointsAnimation = true
                            )
                        } else appendUndoneToOrder(taskId)
                        // 总积分只接受权威积分流，不用每次操作的旧快照覆盖并发结果。
                        rewardRepository.requestPointsRefresh()
                    }
                },
                onFailure = {
                    restoreTaskIfCurrent()
                    if (operationUserId == null || operationUserId?.let { isCurrentTaskUser(it) } == true) {
                        _uiState.value = _uiState.value.copy(actionError = taskActionFailureMessage(completing))
                        rewardRepository.requestPointsRefresh()
                        // 只读刷新核验响应不确定的结果；绝不在这里重放完成/撤销请求。
                        launch {
                            try { taskRepository.refreshTasks() }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { /* 操作错误已展示，保留原任务等待下次刷新。 */ }
                        }
                    }
                },
                onCancelled = { restoreTaskIfCurrent() },
                onFinished = {
                    _uiState.value = _uiState.value.copy(syncingTaskIds = _uiState.value.syncingTaskIds - taskId)
                }
            )
        }
    }

    private suspend fun isCurrentTaskUser(userId: String): Boolean =
        (authRepository.currentUserId ?: authRepository.observeCurrentUser().first()?.uid) == userId

    fun dismissConfirmDialog() { _uiState.value = _uiState.value.copy(confirmDialogTaskId = null) }
    fun dismissActionError() { _uiState.value = _uiState.value.copy(actionError = null) }
    fun dismissOrderError() { _uiState.value = _uiState.value.copy(orderError = null) }
    fun dismissUndoDialog() { _uiState.value = _uiState.value.copy(undoDialogTaskId = null) }
    fun dismissCelebration() { _uiState.value = _uiState.value.copy(showCelebration = false) }
    fun dismissPointsAnimation() { _uiState.value = _uiState.value.copy(showPointsAnimation = false) }

    /** 前台恢复时重新建立有效会话并刷新任务；无论请求结果如何都不能无限显示加载动画。 */
    fun refreshAfterForeground() {
        viewModelScope.launch {
            if (_uiState.value.todayTasks.isEmpty()) {
                _uiState.value = _uiState.value.copy(isLoading = true)
            }
            taskRepository.refreshTasks()
            rewardRepository.requestPointsRefresh()
            if (_uiState.value.categoriesLoadFailed) retryCategories()
            kotlinx.coroutines.delay(8_000)
            if (_uiState.value.isLoading) {
                _uiState.value = _uiState.value.copy(isLoading = false)
            }
        }
    }

    /** 顶栏手动刷新：并发拉取任务、积分与分类，带防重入、最短 500ms 旋转及 5,000ms 超时兜底。 */
    fun refreshManually() {
        if (_uiState.value.isManualRefreshing) return
        if (!manualRefreshCoordinator.tryStart()) return
        _uiState.value = _uiState.value.copy(isManualRefreshing = true)
        manualRefreshJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manualRefreshCoordinator.execute(
                trigger = {
                    viewModelScope.launch {
                        try {
                            taskRepository.refreshTasks()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Log.w(TAG, "手动刷新任务失败 (${error.javaClass.simpleName})")
                        }
                    }
                    rewardRepository.requestPointsRefresh()
                    if (categoriesFamilyId != null) {
                        retryCategories()
                    }
                },
                onFinished = {
                    _uiState.value = _uiState.value.copy(isManualRefreshing = false)
                }
            )
        }
    }

    private fun loadOrderFor(childId: String, date: String) {
        if (orderChildId == childId && orderDate == date) return
        orderChildId = childId
        orderDate = date
        _uiState.value = _uiState.value.copy(pendingOrderIds = orderStore.read(childId, date))
    }

    private suspend fun writeOrder(childId: String, date: String, ids: List<String>, revision: Long): Boolean =
        orderWriteMutex.withLock {
            if (revision != orderWriteRevision) return@withLock true
            runCatching { withContext(Dispatchers.IO) { orderStore.write(childId, date, ids) } }
                .getOrDefault(false)
        }

    fun savePendingOrder(ids: List<String>) {
        val childId = orderChildId ?: return
        val date = orderDate ?: return
        val pendingIds = _uiState.value.todayTasks.filterNot {
            it.status == "DONE" || it.status == "VERIFIED"
        }.map { it.id }.toSet()
        val cleanIds = ids.filter { it in pendingIds }.distinct()
        val previous = _uiState.value.pendingOrderIds
        _uiState.value = _uiState.value.copy(pendingOrderIds = cleanIds, orderError = null)
        val revision = ++orderWriteRevision
        viewModelScope.launch {
            if (!writeOrder(childId, date, cleanIds, revision) && orderChildId == childId &&
                orderDate == date && revision == orderWriteRevision) {
                _uiState.value = _uiState.value.copy(
                    pendingOrderIds = previous,
                    orderError = "排序保存失败，请重试"
                )
            }
        }
    }

    private fun removeCompletedFromOrder(taskId: String) {
        val current = _uiState.value.pendingOrderIds ?: return
        if (taskId !in current) return
        savePendingOrder(current - taskId)
    }

    private fun appendUndoneToOrder(taskId: String) {
        val current = _uiState.value.pendingOrderIds ?: buildHomeTaskLayout(
            _uiState.value.todayTasks.filterNot { it.id == taskId },
            _uiState.value.categories.map { it.name }
        ).pending.map { it.id }
        savePendingOrder((current - taskId) + taskId)
    }

    private fun reconcileOptimisticStatuses(tasks: List<Task>) {
        val latestStatusById = tasks.associate { it.id to it.status }
        optimisticTaskStatuses.entries.removeAll { (taskId, expectedStatus) ->
            latestStatusById[taskId] == expectedStatus ||
                (expectedStatus == TaskStatus.VERIFIED && latestStatusById[taskId] == TaskStatus.DONE)
        }
    }

    private fun applyOptimisticStatus(taskId: String, status: TaskStatus) {
        optimisticTaskStatuses[taskId] = status
        updateTaskStatusInUi(taskId, status)
    }

    private fun updateTaskStatusInUi(taskId: String, status: TaskStatus) {
        fun List<TaskUiItem>.withUpdatedStatus() = map { task ->
            if (task.id == taskId) task.copy(status = status.name) else task
        }
        _uiState.value = _uiState.value.copy(
            todayTasks = _uiState.value.todayTasks.withUpdatedStatus()
        )
    }

    private fun Task.toUiItem() = TaskUiItem(
        id = id, title = title, description = description,
        status = status.name, category = category,
        dueDate = dueDate, dueTime = dueTime, rewardPoints = rewardPoints, penaltyPoints = penaltyPoints,
        sourceCategoryId = sourceCategoryId
    )
}

/** 协调顶栏手动刷新的防重入、最短 500ms 展示、双流就绪结束与 5,000ms 超时兜底。 */
internal class ManualRefreshCoordinator(
    private val minDurationMs: Long = MIN_DURATION_MS,
    private val timeoutMs: Long = TIMEOUT_MS
) {
    private val tasksEmissionCount = MutableStateFlow(0L)
    private val pointsEmissionCount = MutableStateFlow(0L)
    private var isRefreshing = false

    val currentTasksEmissionCount: Long
        get() = tasksEmissionCount.value

    val currentPointsEmissionCount: Long
        get() = pointsEmissionCount.value

    fun onTasksEmitted() {
        tasksEmissionCount.update { it + 1 }
    }

    fun onPointsEmitted() {
        pointsEmissionCount.update { it + 1 }
    }

    fun tryStart(): Boolean {
        if (isRefreshing) return false
        isRefreshing = true
        return true
    }

    suspend fun execute(
        trigger: () -> Unit,
        onFinished: () -> Unit
    ) {
        val startTasksCount = tasksEmissionCount.value
        val startPointsCount = pointsEmissionCount.value
        try {
            trigger()
            withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val minDisplayJob = launch { delay(minDurationMs) }
                    val tasksReadyJob = launch {
                        tasksEmissionCount.first { it > startTasksCount }
                    }
                    val pointsReadyJob = launch {
                        pointsEmissionCount.first { it > startPointsCount }
                    }
                    minDisplayJob.join()
                    tasksReadyJob.join()
                    pointsReadyJob.join()
                }
            }
        } finally {
            isRefreshing = false
            onFinished()
        }
    }

    companion object {
        const val MIN_DURATION_MS = 500L
        const val TIMEOUT_MS = 5_000L
    }
}

/** 两个任务页面共用的写入入口：不重试写操作，取消不转成业务失败。 */
internal class TaskActionRunner {
    private val runningTaskIds = mutableSetOf<String>()

    fun tryStart(taskId: String): Boolean = runningTaskIds.add(taskId)

    suspend fun execute(
        taskId: String,
        request: suspend () -> Result<Unit>,
        onSuccess: suspend () -> Unit,
        onFailure: suspend (Throwable) -> Unit,
        onCancelled: suspend () -> Unit = {},
        onFinished: () -> Unit
    ) {
        try {
            coroutineContext.ensureActive()
            val result = try {
                request().also { it.exceptionOrNull()?.let { error -> if (error is CancellationException) throw error } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
            coroutineContext.ensureActive()
            result.fold(onSuccess = { onSuccess() }, onFailure = { onFailure(it) })
        } catch (cancelled: CancellationException) {
            try { onCancelled() } finally { throw cancelled }
        } finally {
            runningTaskIds.remove(taskId)
            onFinished()
        }
    }
}

/** 不向孩子展示数据库响应、请求头或用户标识；先刷新核验，再由用户决定重试。 */
internal fun taskActionFailureMessage(completing: Boolean): String =
    if (completing) "任务完成结果未能确认，请检查网络或恢复登录后刷新查看，再决定是否重试。"
    else "任务撤销结果未能确认，请检查网络或恢复登录后刷新查看，再决定是否重试。"

private const val TAG = "HomeViewModel"

private val taskSort = compareBy<TaskUiItem> {
    when (it.status) { "PENDING" -> 0; "DONE", "VERIFIED" -> 1; else -> 2 }
}
