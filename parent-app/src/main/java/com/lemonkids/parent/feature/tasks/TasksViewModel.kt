package com.lemonkids.parent.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import android.util.Log
import com.lemonkids.shared.model.Category
import com.lemonkids.shared.model.CategoryTaskTemplate
import com.lemonkids.shared.model.Task
import com.lemonkids.shared.model.TaskRecurrenceType
import com.lemonkids.shared.model.TaskTemplate
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.CategoryRepository
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.repository.TaskRepository
import com.lemonkids.shared.repository.TaskTemplateRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import javax.inject.Inject

data class TasksUiState(
    val tasks: List<TaskUiItem> = emptyList(),
    val editingTask: TaskEditData? = null,
    val childUsers: List<ChildUserInfo> = emptyList(),
    val isLoading: Boolean = false,
    val isSavingEdit: Boolean = false,
    val errorMessage: String? = null,
    val viewMode: ViewMode = ViewMode.LIST,
    val selectedDate: LocalDate = LocalDate.now(ZoneId.of("Asia/Shanghai")),
    /** 日历：日期 → 该日所有任务（已按 end_date 展开） */
    val monthTasks: Map<LocalDate, List<Task>> = emptyMap(),
    /** 日历下方选中的日任务列表 */
    val selectedDateTasks: List<TaskUiItem> = emptyList(),
    val categories: List<Category> = emptyList(),
    val taskTemplates: List<TaskTemplate> = emptyList(),
    val categoryTaskTemplates: List<CategoryTaskTemplate> = emptyList(),
    val sourceLoading: Boolean = true,
    val sourceLoadError: String? = null,
    val isManageMode: Boolean = false,
    val selectedTaskIds: Set<String> = emptySet(),
    val isSortMode: Boolean = false,
    val isSubmittingSort: Boolean = false,
    val sortBaselineIdsByChild: Map<String, List<String>> = emptyMap(),
    val sortDraftIdsByChild: Map<String, List<String>> = emptyMap(),
    val sortErrorMessage: String? = null
)

enum class ViewMode { LIST, CALENDAR }

private const val TASKS_VIEW_MODEL_TAG = "TasksViewModel"

data class TaskUiItem(
    val id: String,
    val title: String,
    val description: String = "",
    val status: String,
    val category: String,
    val rewardPoints: Int,
    val penaltyPoints: Int = 2,
    val dueDate: String,
    val dueTime: String? = null,
    val childId: String = "",
    val childName: String = "",
    val categoryName: String = "",
    val sortOrder: Int = 0,
    val createdAt: String = ""
)

data class TaskEditData(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val rewardPoints: Int = 5,
    val penaltyPoints: Int = 2,
    val dueDate: String = LocalDate.now().toString(),
    val endDate: String = LocalDate.now().toString(),
    val dueTime: String? = null,
    val childId: String = "",
    val categoryName: String = "默认",
    val growthDomain: String? = null,
    val status: com.lemonkids.shared.model.TaskStatus = com.lemonkids.shared.model.TaskStatus.PENDING,
    val recurrenceType: TaskRecurrenceType = TaskRecurrenceType.NONE,
    val recurrenceWeekdays: Set<Int> = emptySet(),
    val recurrenceEndDate: String? = null,
    val recurrenceSeriesId: String? = null
)

@HiltViewModel
class TasksViewModel @Inject constructor(
    private val taskRepository: TaskRepository,
    private val authRepository: AuthRepository,
    private val categoryRepository: CategoryRepository,
    private val taskTemplateRepository: TaskTemplateRepository,
    @ApplicationContext private val appContext: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(TasksUiState(isLoading = true))
    val uiState: StateFlow<TasksUiState> = _uiState.asStateFlow()

    private var hasLoadedOnce = false
    internal var todayProvider: () -> LocalDate = { LocalDate.now(ZoneId.of("Asia/Shanghai")) }
    init {
        loadData()
    }

    private fun loadData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            val user = authRepository.observeCurrentUser().first()
                ?: authRepository.restoreSession().getOrElse { error ->
                    _uiState.value = _uiState.value.copy(isLoading = false, sourceLoading = false,
                        sourceLoadError = error.message ?: "恢复登录状态失败，请重试")
                    return@launch
                }
            val familyId = user?.familyId ?: run {
                _uiState.value = _uiState.value.copy(isLoading = false, sourceLoading = false,
                    sourceLoadError = "未获取到家庭信息，请重新登录后重试")
                return@launch
            }

            authRepository.fetchChildUsers(familyId).onSuccess { children ->
                _uiState.value = _uiState.value.copy(childUsers = children)
                if (children.isNotEmpty()) {
                    observeTasksForChildren(children)
                } else {
                    _uiState.value = _uiState.value.copy(isLoading = false)
                }
            }.onFailure {
                _uiState.value = _uiState.value.copy(isLoading = false)
            }

            observeSources(familyId)
        }
    }

    private var sourcesJob: kotlinx.coroutines.Job? = null

    private fun observeSources(familyId: String) {
        sourcesJob?.cancel()
        _uiState.value = _uiState.value.copy(sourceLoading = true, sourceLoadError = null)
        sourcesJob = viewModelScope.launch {
            var loaded = 0
            fun sourceLoaded() {
                loaded++
                if (loaded >= 3) _uiState.value = _uiState.value.copy(sourceLoading = false, sourceLoadError = null)
            }
            fun sourceFailed(error: Throwable) {
                Log.e(TASKS_VIEW_MODEL_TAG, "创建来源加载失败", error)
                _uiState.value = _uiState.value.copy(sourceLoading = false,
                    sourceLoadError = "创建来源加载失败，请检查网络后重试")
            }
            launch {
                var firstValue = true
                categoryRepository.observeCategories(familyId).catch { sourceFailed(it) }.collect {
                    _uiState.value = _uiState.value.copy(categories = it)
                    if (firstValue) { sourceLoaded(); firstValue = false }
                }
            }
            launch {
                var firstValue = true
                taskTemplateRepository.observeTemplates(familyId).catch { sourceFailed(it) }.collect {
                    _uiState.value = _uiState.value.copy(taskTemplates = it)
                    if (firstValue) { sourceLoaded(); firstValue = false }
                }
            }
            launch {
                var firstValue = true
                categoryRepository.observeCategoryTaskTemplates(familyId).catch { sourceFailed(it) }.collect {
                    _uiState.value = _uiState.value.copy(categoryTaskTemplates = it)
                    if (firstValue) { sourceLoaded(); firstValue = false }
                }
            }
        }
    }

    fun retrySources() {
        if (_uiState.value.sourceLoading) return
        viewModelScope.launch {
            val user = authRepository.observeCurrentUser().first()
                ?: authRepository.restoreSession().getOrNull()
            val familyId = user?.familyId
            if (familyId == null) {
                _uiState.value = _uiState.value.copy(sourceLoading = false,
                    sourceLoadError = "登录状态未恢复，请重新登录后重试")
            } else {
                observeSources(familyId)
            }
        }
    }

    private var observeJob: kotlinx.coroutines.Job? = null
    private var observedCompletedTaskIds = emptySet<String>()

    /** 列表与日历均同时展示家庭内全部孩子；每个孩子保留独立订阅，任一数据变化即合并刷新。 */
    private fun observeTasksForChildren(children: List<ChildUserInfo>) {
        observeJob?.cancel()
        if (children.isEmpty()) {
            _uiState.value = _uiState.value.copy(isLoading = false, tasks = emptyList())
            return
        }
        observeJob = viewModelScope.launch {
            val tasksByChild = mutableMapOf<String, List<Task>>()
            children.forEach { child ->
                launch {
                    taskRepository.observeChildTasks(child.uid)
                        .catch { error ->
                            Log.e(TASKS_VIEW_MODEL_TAG, "任务列表加载失败 childId=${child.uid}", error)
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                errorMessage = "任务列表加载失败，请检查网络后重试"
                            )
                        }
                        .collect { childTasks ->
                            tasksByChild[child.uid] = childTasks
                            publishObservedTasks(tasksByChild.values.flatten(), tasksByChild.size)
                        }
                }
            }
        }
    }

    private fun publishObservedTasks(tasks: List<Task>, loadedChildCount: Int) {
        val completedIds = tasks.filter {
            it.status == com.lemonkids.shared.model.TaskStatus.DONE ||
                it.status == com.lemonkids.shared.model.TaskStatus.VERIFIED
        }.map { it.id }.toSet()
        if (hasLoadedOnce) {
            (completedIds - observedCompletedTaskIds).forEach { completedId ->
                tasks.find { it.id == completedId }?.let { task ->
                    TaskCompletionNotifier.notify(appContext, getChildName(task.childId), task.title, task.id.hashCode())
                }
            }
        }
        observedCompletedTaskIds = completedIds
        // 只有所有孩子均返回过一次数据后才完成首次加载，避免多孩子页面短暂缺段。
        val expectedChildCount = _uiState.value.childUsers.size
        val canPublish = hasLoadedOnce || loadedChildCount >= expectedChildCount
        if (canPublish) {
            hasLoadedOnce = true
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = null,
                tasks = sortTasksForDisplay(tasks.map { it.toUiItem(getChildName(it.childId)) })
            )
        }
    }

    fun refreshTasks() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            hasLoadedOnce = false
            observeJob?.cancel()
            observeTasksForChildren(_uiState.value.childUsers)
        }
    }

    fun toggleViewMode() {
        if (_uiState.value.isSortMode || _uiState.value.isSubmittingSort) return
        val next = if (_uiState.value.viewMode == ViewMode.LIST) ViewMode.CALENDAR else ViewMode.LIST
        _uiState.value = _uiState.value.copy(
            viewMode = next,
            isSortMode = false,
            sortBaselineIdsByChild = emptyMap(),
            sortDraftIdsByChild = emptyMap(),
            sortErrorMessage = null
        )
        if (next == ViewMode.CALENDAR) {
            loadMonthTasks()
        }
    }

    fun loadMonthTasks() {
        viewModelScope.launch {
            val ym = YearMonth.from(_uiState.value.selectedDate)
            loadMonthData(ym)
            refreshSelectedDateTasks()
        }
    }

    fun changeMonth(yearMonth: YearMonth) {
        if (_uiState.value.isSortMode || _uiState.value.isSubmittingSort) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(selectedDate = yearMonth.atDay(1))
            loadMonthData(yearMonth)
            refreshSelectedDateTasks()
        }
    }

    private suspend fun loadMonthData(ym: YearMonth) {
        val children = _uiState.value.childUsers
        if (children.isEmpty()) return
        val allTasks = mutableMapOf<LocalDate, MutableList<Task>>()
        for (child in children) {
            val tasks = taskRepository.getMonthTasks(child.uid, ym.year, ym.monthValue)
            for (task in tasks) {
                val date = try { LocalDate.parse(task.dueDate) } catch (_: Exception) { null }
                if (date != null && date.year == ym.year && date.monthValue == ym.monthValue) {
                    allTasks.getOrPut(date) { mutableListOf() }.add(task)
                }
            }
        }
        _uiState.value = _uiState.value.copy(monthTasks = allTasks)
    }

    fun onDateClicked(date: LocalDate) {
        if (_uiState.value.isSortMode || _uiState.value.isSubmittingSort) return
        val tasks = _uiState.value.monthTasks[date] ?: emptyList()
        _uiState.value = _uiState.value.copy(
            selectedDate = date,
            selectedDateTasks = sortTasksForDisplay(tasks.map { it.toUiItem(getChildName(it.childId)) })
        )
    }

    fun loadTaskForEdit(taskId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            taskRepository.getTaskById(taskId).fold(
                onSuccess = { task ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        editingTask = TaskEditData(
                            id = task.id,
                            title = task.title,
                            description = task.description,
                            rewardPoints = task.rewardPoints,
                            penaltyPoints = task.penaltyPoints,
                            dueDate = task.dueDate,
                            endDate = task.endDate ?: task.dueDate,
                            dueTime = task.dueTime,
                            childId = task.childId,
                            categoryName = task.category,
                            growthDomain = task.growthDomain,
                            status = task.status,
                            recurrenceType = task.recurrenceType,
                            recurrenceWeekdays = task.recurrenceWeekdays.toSet(),
                            recurrenceEndDate = task.recurrenceEndDate,
                            recurrenceSeriesId = task.recurrenceSeriesId
                        )
                    )
                },
                onFailure = {
                    _uiState.value = _uiState.value.copy(isLoading = false)
                }
            )
        }
    }

    fun initNewTask() {
        val children = _uiState.value.childUsers
        val defaultChildId = children.firstOrNull()?.uid ?: ""
        val selectedDate = _uiState.value.selectedDate.toString()
        _uiState.value = _uiState.value.copy(
            editingTask = TaskEditData(
                dueDate = selectedDate,
                endDate = selectedDate,
                childId = defaultChildId
            )
        )
    }

    fun clearEditingTask() {
        _uiState.value = _uiState.value.copy(editingTask = null)
    }

    /** 从一个分类任务包或单个模板创建任务；服务端以事务生成全部日程。 */
    fun createTask(
        categoryId: String?,
        templateId: String?,
        selectedTemplateIds: List<String>?,
        endDate: String,
        dueDate: String,
        childId: String,
        recurrenceType: TaskRecurrenceType,
        recurrenceWeekdays: Set<Int>,
        onDone: () -> Unit
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            val user = authRepository.observeCurrentUser().first()
                ?: run {
                    _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "登录状态已失效，请重新登录")
                    return@launch
                }
            val familyId = user.familyId
                ?: run {
                    _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "未获取到家庭信息，请重新登录后重试")
                    return@launch
                }

            val start = try { LocalDate.parse(dueDate) } catch (_: Exception) { null }
                ?: run {
                    _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "任务日期无效")
                    return@launch
                }
            val end = endDate.takeIf { it.isNotEmpty() }
                ?.let { try { LocalDate.parse(it) } catch (_: Exception) { null } } ?: start
            if (end.isBefore(start)) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "结束日期不能早于开始日期")
                return@launch
            }
            Log.i(
                TASKS_VIEW_MODEL_TAG,
                "开始从任务来源创建 familyId=$familyId childId=$childId recurrence=$recurrenceType"
            )
            taskRepository.createTasksFromSelection(
                childId = childId,
                categoryId = categoryId,
                templateId = templateId,
                selectedTemplateIds = selectedTemplateIds,
                dueDate = start.toString(),
                endDate = end.toString(),
                recurrenceType = recurrenceType,
                recurrenceWeekdays = recurrenceWeekdays.sorted()
            ).fold(
                onSuccess = { createdTasks ->
                Log.i(TASKS_VIEW_MODEL_TAG, "任务创建结束：全部成功 familyId=$familyId childId=$childId")
                if (_uiState.value.viewMode == ViewMode.CALENDAR) {
                    loadMonthData(YearMonth.from(_uiState.value.selectedDate))
                    refreshSelectedDateTasks()
                    _uiState.value = _uiState.value.copy(isLoading = false)
                } else {
                    // 不等 60 秒轮询：插入接口已返回每条任务的 ID，直接合并到当前列表。
                    // 后续轮询仍会以服务端数据为准，处理并发修改或排序变更。
                    val current = _uiState.value
                    val updatedTasks = (current.tasks + createdTasks.map { it.toUiItem(getChildName(it.childId)) })
                        .distinctBy { it.id }
                        .sortedWith(compareBy<TaskUiItem> { it.childName }.thenBy { it.dueDate }.then(TaskDisplayOrderComparator))
                    _uiState.value = current.copy(isLoading = false, tasks = updatedTasks)
                }
                onDone()
                },
                onFailure = { error ->
                    Log.e(TASKS_VIEW_MODEL_TAG, "任务创建失败 familyId=$familyId childId=$childId", error)
                    _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = error.message ?: "创建失败")
                }
            )
        }
    }

    /** 编辑任务：只更新当前这个任务 */
    fun updateTask(
        taskId: String,
        title: String,
        description: String,
        endDate: String,
        rewardPoints: Int,
        penaltyPoints: Int,
        dueDate: String,
        dueTime: String?,
        childId: String,
        categoryName: String,
        growthDomain: String?,
        recurrenceType: TaskRecurrenceType,
        recurrenceWeekdays: Set<Int>,
        onDone: () -> Unit
    ) {
        if (_uiState.value.isSavingEdit) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, isSavingEdit = true, errorMessage = null)
            val user = authRepository.observeCurrentUser().first() ?: run {
                _uiState.value = _uiState.value.copy(isLoading = false, isSavingEdit = false, errorMessage = "登录状态已失效，请重新登录")
                return@launch
            }
            val familyId = user.familyId ?: run {
                _uiState.value = _uiState.value.copy(isLoading = false, isSavingEdit = false, errorMessage = "未获取到家庭信息，请重新登录后重试")
                return@launch
            }
            val existing = _uiState.value.editingTask
            if (existing?.id != taskId) {
                _uiState.value = _uiState.value.copy(isLoading = false, isSavingEdit = false, errorMessage = "任务尚未加载完成，请重试")
                return@launch
            }
            val trimmedDescription = description.trim()
            val descriptionChanged = existing.description != trimmedDescription
            val attributesChanged = existing.title != title || existing.rewardPoints != rewardPoints ||
                existing.penaltyPoints != penaltyPoints || existing.dueDate != dueDate ||
                existing.endDate != endDate || existing.dueTime != dueTime ||
                existing.childId != childId || existing.categoryName != categoryName ||
                existing.growthDomain != growthDomain || existing.recurrenceType != recurrenceType ||
                existing.recurrenceWeekdays != recurrenceWeekdays
            if (descriptionChanged) {
                val descriptionResult = taskRepository.updateTaskDescription(taskId, trimmedDescription)
                if (descriptionResult.isFailure) {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isSavingEdit = false,
                        errorMessage = descriptionResult.exceptionOrNull()?.message ?: "当天任务描述保存失败，请重试"
                    )
                    return@launch
                }
                _uiState.value = _uiState.value.copy(
                    tasks = _uiState.value.tasks.map { if (it.id == taskId) it.copy(description = trimmedDescription) else it }
                )
                if (_uiState.value.viewMode == ViewMode.CALENDAR) {
                    loadMonthData(YearMonth.from(_uiState.value.selectedDate))
                    refreshSelectedDateTasks()
                }
            }
            if (!attributesChanged) {
                _uiState.value = _uiState.value.copy(isLoading = false, isSavingEdit = false)
                onDone()
                return@launch
            }

            val task = Task(
                id = taskId,
                familyId = familyId,
                title = title,
                childId = childId,
                createdBy = user.uid,
                category = categoryName,
                growthDomain = growthDomain,
                rewardPoints = rewardPoints,
                penaltyPoints = penaltyPoints,
                dueDate = dueDate,
                endDate = null,
                dueTime = dueTime,
                recurrenceType = recurrenceType,
                recurrenceWeekdays = recurrenceWeekdays.sorted(),
                recurrenceEndDate = endDate.takeIf { recurrenceType != TaskRecurrenceType.NONE }
            )
            val update = if (existing?.recurrenceSeriesId != null) {
                taskRepository.updateFutureTasksInSeries(existing.recurrenceSeriesId, dueDate, task)
            } else {
                taskRepository.updateTask(task)
            }
            update.fold(
                onSuccess = {
                    if (_uiState.value.viewMode == ViewMode.CALENDAR) {
                        loadMonthData(YearMonth.from(_uiState.value.selectedDate))
                        refreshSelectedDateTasks()
                        _uiState.value = _uiState.value.copy(isLoading = false)
                    }
                    _uiState.value = _uiState.value.copy(isSavingEdit = false)
                    onDone()
                },
                onFailure = { e ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isSavingEdit = false,
                        errorMessage = if (descriptionChanged) {
                            "当天任务描述已保存，其他任务信息更新失败：${e.message ?: "请重试"}"
                        } else e.message ?: "更新失败"
                    )
                }
            )
        }
    }

    fun deleteTask(taskId: String) {
        deleteTasks(listOf(taskId))
    }

    /** 批量取消同一日期内的任务；调用方只传入仍可由家长取消的任务。 */
    fun deleteTasks(taskIds: Collection<String>) {
        viewModelScope.launch {
            val ids = taskIds.distinct().filter { taskId ->
                _uiState.value.tasks.find { it.id == taskId }?.isCancellableByParent() == true ||
                    _uiState.value.selectedDateTasks.find { it.id == taskId }?.isCancellableByParent() == true
            }
            if (ids.isEmpty()) return@launch
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            var failed = false
            ids.forEach { taskId ->
                taskRepository.deleteTask(taskId).onFailure { failed = true }
            }
            if (_uiState.value.viewMode == ViewMode.CALENDAR) {
                loadMonthData(YearMonth.from(_uiState.value.selectedDate))
                refreshSelectedDateTasks()
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = if (failed) "部分任务删除失败，请重试" else null
                )
            } else if (failed) {
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = "部分任务删除失败，请重试")
            }
            // 列表模式的成功状态由任务订阅的即时刷新事件更新。
        }
    }

    fun toggleManageMode() {
        if (_uiState.value.isSortMode || _uiState.value.isSubmittingSort) return
        _uiState.value = _uiState.value.copy(
            isManageMode = !_uiState.value.isManageMode,
            selectedTaskIds = emptySet()
        )
    }

    fun toggleTaskSelection(taskId: String) {
        val task = _uiState.value.tasks.find { it.id == taskId } ?: return
        if (!task.isCancellableByParent()) return
        val current = _uiState.value.selectedTaskIds.toMutableSet()
        if (current.contains(taskId)) current.remove(taskId) else current.add(taskId)
        _uiState.value = _uiState.value.copy(selectedTaskIds = current)
    }

    fun batchDeleteTasks() {
        val ids = _uiState.value.selectedTaskIds
        _uiState.value = _uiState.value.copy(selectedTaskIds = emptySet())
        deleteTasks(ids)
    }

    /** 进入排序模式（支持主页今日任务与日历今天/未来选中日期）：记录各孩子基线顺序并与管理模式互斥。 */
    fun enterSortMode(targetDate: String) {
        val state = _uiState.value
        if (state.isSortMode || state.isSubmittingSort) return
        if (!isSortableDueDate(targetDate, todayProvider().toString())) return
        val sourceTasks = when (state.viewMode) {
            ViewMode.LIST -> state.tasks
            ViewMode.CALENDAR -> {
                if (targetDate != state.selectedDate.toString()) return
                state.selectedDateTasks
            }
        }
        val baseline = buildSortDraft(sourceTasks, targetDate)
        if (baseline.values.none { it.size >= 2 }) return
        _uiState.value = state.copy(
            isManageMode = false,
            selectedTaskIds = emptySet(),
            isSortMode = true,
            isSubmittingSort = false,
            sortBaselineIdsByChild = baseline,
            sortDraftIdsByChild = baseline,
            sortErrorMessage = null
        )
    }

    /** 在同一孩子草稿列表内移动任务位置。 */
    fun moveDraftTask(childId: String, fromIndex: Int, toIndex: Int) {
        val state = _uiState.value
        if (!state.isSortMode || state.isSubmittingSort) return
        val current = state.sortDraftIdsByChild[childId] ?: return
        val updated = moveItem(current, fromIndex, toIndex)
        if (updated == current) return
        _uiState.value = state.copy(
            sortDraftIdsByChild = state.sortDraftIdsByChild + (childId to updated),
            sortErrorMessage = null
        )
    }

    /** 以完整有序 ID 列表更新单个孩子的排序草稿（集合必须一致）。 */
    fun setDraftOrder(childId: String, orderedIds: List<String>) {
        val state = _uiState.value
        if (!state.isSortMode || state.isSubmittingSort) return
        val current = state.sortDraftIdsByChild[childId] ?: return
        if (orderedIds.size != current.size || orderedIds.toSet() != current.toSet()) return
        if (orderedIds == current) return
        _uiState.value = state.copy(
            sortDraftIdsByChild = state.sortDraftIdsByChild + (childId to orderedIds),
            sortErrorMessage = null
        )
    }

    /** 取消排序并丢弃草稿，恢复进入排序前顺序，不发起网络写入。 */
    fun cancelSortMode() {
        if (_uiState.value.isSubmittingSort) return
        _uiState.value = _uiState.value.copy(
            isSortMode = false,
            sortBaselineIdsByChild = emptyMap(),
            sortDraftIdsByChild = emptyMap(),
            sortErrorMessage = null
        )
    }

    fun dismissSortError() {
        _uiState.value = _uiState.value.copy(sortErrorMessage = null)
    }

    /** 提交排序变更：仅对顺序发生变化的孩子串行调用 reorderTasks RPC。 */
    fun submitSortOrder(targetDate: String) {
        val state = _uiState.value
        if (!state.isSortMode || state.isSubmittingSort) return
        if (state.viewMode == ViewMode.CALENDAR && targetDate != state.selectedDate.toString()) return
        val changed = changedChildOrders(state.sortBaselineIdsByChild, state.sortDraftIdsByChild)
        if (changed.isEmpty()) {
            cancelSortMode()
            return
        }

        _uiState.value = state.copy(isSubmittingSort = true, sortErrorMessage = null)
        viewModelScope.launch {
            val succeededOrders = mutableMapOf<String, List<String>>()
            val failureMessages = mutableListOf<String>()
            var hasConflict = false

            for ((childId, orderedIds) in changed) {
                val childLabel = getChildName(childId).ifBlank { "孩子" }
                taskRepository.reorderTasks(childId, targetDate, orderedIds).fold(
                    onSuccess = { succeededOrders[childId] = orderedIds },
                    onFailure = { error ->
                        val (friendly, isConflict) = formatSortSubmitError(error.message)
                        if (isConflict) hasConflict = true
                        val detail = if (changed.size > 1) "$childLabel：$friendly" else friendly
                        failureMessages.add(detail)
                    }
                )
            }

            // 对已成功提交的孩子乐观同步本地 sortOrder，避免刷新完成前画面跳回旧顺序。
            val currentState = _uiState.value
            val rankMap = buildMap<Pair<String, String>, Int> {
                succeededOrders.forEach { (childId, ids) ->
                    ids.forEachIndexed { index, taskId -> put(childId to taskId, index) }
                }
            }
            val updatedTasks = applySortRankToItems(currentState.tasks, targetDate, rankMap)
            val updatedSelectedDateTasks = if (targetDate == currentState.selectedDate.toString()) {
                applySortRankToItems(currentState.selectedDateTasks, targetDate, rankMap)
            } else {
                currentState.selectedDateTasks
            }
            val targetLocalDate = runCatching { LocalDate.parse(targetDate) }.getOrNull()
            val updatedMonthTasks = applySortRankToMonthTasks(currentState.monthTasks, targetLocalDate, rankMap)

            if (failureMessages.isEmpty()) {
                _uiState.value = currentState.copy(
                    tasks = updatedTasks,
                    monthTasks = updatedMonthTasks,
                    selectedDateTasks = updatedSelectedDateTasks,
                    isSortMode = false,
                    isSubmittingSort = false,
                    sortBaselineIdsByChild = emptyMap(),
                    sortDraftIdsByChild = emptyMap(),
                    sortErrorMessage = null
                )
            } else {
                val summary = buildString {
                    if (succeededOrders.isNotEmpty()) {
                        val savedNames = succeededOrders.keys.joinToString("、") { getChildName(it).ifBlank { "孩子" } }
                        append("${savedNames}已保存；")
                    }
                    append(failureMessages.joinToString("；"))
                }
                if (hasConflict) {
                    // 并发冲突说明服务端列表集合已变，退出旧草稿并触发刷新以获取权威列表。
                    _uiState.value = currentState.copy(
                        tasks = updatedTasks,
                        monthTasks = updatedMonthTasks,
                        selectedDateTasks = updatedSelectedDateTasks,
                        isSortMode = false,
                        isSubmittingSort = false,
                        sortBaselineIdsByChild = emptyMap(),
                        sortDraftIdsByChild = emptyMap(),
                        sortErrorMessage = summary
                    )
                    taskRepository.refreshTasks()
                    if (currentState.viewMode == ViewMode.CALENDAR) {
                        loadMonthData(YearMonth.from(currentState.selectedDate))
                        refreshSelectedDateTasks()
                    }
                } else {
                    _uiState.value = currentState.copy(
                        tasks = updatedTasks,
                        monthTasks = updatedMonthTasks,
                        selectedDateTasks = updatedSelectedDateTasks,
                        isSubmittingSort = false,
                        sortBaselineIdsByChild = currentState.sortBaselineIdsByChild + succeededOrders,
                        sortErrorMessage = summary
                    )
                }
            }
        }
    }

    private fun applySortRankToItems(
        items: List<TaskUiItem>,
        targetDate: String,
        rankMap: Map<Pair<String, String>, Int>
    ): List<TaskUiItem> {
        if (rankMap.isEmpty()) return items
        return sortTasksForDisplay(
            items.map { task ->
                if (task.dueDate != targetDate) task
                else rankMap[task.childId to task.id]?.let { task.copy(sortOrder = it) } ?: task
            }
        )
    }

    private fun applySortRankToMonthTasks(
        monthTasks: Map<LocalDate, List<Task>>,
        targetLocalDate: LocalDate?,
        rankMap: Map<Pair<String, String>, Int>
    ): Map<LocalDate, List<Task>> {
        if (rankMap.isEmpty() || targetLocalDate == null) return monthTasks
        val existing = monthTasks[targetLocalDate] ?: return monthTasks
        val updated = existing.map { task ->
            rankMap[task.childId to task.id]?.let { task.copy(sortOrder = it) } ?: task
        }.sortedWith(compareBy<Task>({ it.sortOrder }, { it.createdAt }, { it.id }))
        return monthTasks + (targetLocalDate to updated)
    }

    private fun getChildName(childId: String) =
        _uiState.value.childUsers.find { it.uid == childId }?.name ?: ""

    /** 根据当前 monthTasks 刷新 selectedDateTasks */
    private fun refreshSelectedDateTasks() {
        val date = _uiState.value.selectedDate
        val tasks = _uiState.value.monthTasks[date] ?: emptyList()
        _uiState.value = _uiState.value.copy(
            selectedDateTasks = sortTasksForDisplay(tasks.map { it.toUiItem(getChildName(it.childId)) })
        )
    }

    private fun Task.toUiItem(childName: String) = TaskUiItem(
        id = id, title = title, description = description,
        status = status.name, category = category,
        rewardPoints = rewardPoints, penaltyPoints = penaltyPoints,
        dueDate = dueDate, dueTime = dueTime,
        childId = childId, childName = childName,
        categoryName = category,
        sortOrder = sortOrder,
        createdAt = createdAt
    )

}

fun TaskUiItem.isCancellableByParent(): Boolean =
    status == "PENDING" && runCatching { LocalDate.parse(dueDate) >= LocalDate.now(ZoneId.of("Asia/Shanghai")) }.getOrDefault(false)
