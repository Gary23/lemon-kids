package com.lemonkids.parent.feature.tasks

import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.Category
import com.lemonkids.shared.model.CategoryTaskTemplate
import com.lemonkids.shared.model.Task
import com.lemonkids.shared.model.TaskRecurrenceType
import com.lemonkids.shared.model.TaskTemplate
import com.lemonkids.shared.model.User
import com.lemonkids.shared.model.UserRole
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.BindingCodeInfo
import com.lemonkids.shared.repository.BindingCodeResult
import com.lemonkids.shared.repository.CategoryRepository
import com.lemonkids.shared.repository.ChildCredentials
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.repository.TaskRepository
import com.lemonkids.shared.repository.TaskTemplateRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.YearMonth

@OptIn(ExperimentalCoroutinesApi::class)
class TasksViewModelSortTest {
    private val dispatcher = StandardTestDispatcher()
    private val viewModels = mutableListOf<TasksViewModel>()
    private val today = "2026-12-24"

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun teardown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private fun makeTask(id: String, childId: String, sortOrder: Int, dueDate: String = today) = Task(
        id = id,
        familyId = "fam-1",
        title = "任务-$id",
        childId = childId,
        dueDate = dueDate,
        category = "学习",
        sortOrder = sortOrder,
        createdAt = "2026-12-24T01:00:00Z"
    )

    private class FakeTaskRepository(
        private val tasksByChild: Map<String, List<Task>>,
        var monthTasksProvider: (String, Int, Int) -> List<Task> = { _, _, _ -> emptyList() },
        private val reorderHandler: (String, String, List<String>) -> Result<Unit> = { _, _, _ -> Result.success(Unit) }
    ) : TaskRepository {
        val reorderCalls = mutableListOf<Triple<String, String, List<String>>>()
        var refreshCount = 0
        var monthFetchCount = 0

        override fun observeTodayTasks(childId: String, date: String): Flow<List<Task>> = emptyFlow()
        override fun observeTasksForDate(childId: String, date: String): Flow<List<Task>> = emptyFlow()
        override fun observeChildTasks(childId: String): Flow<List<Task>> =
            MutableStateFlow(tasksByChild[childId].orEmpty())
        override fun observeDeletedTasks(familyId: String): Flow<List<Task>> = emptyFlow()
        override suspend fun refreshTasks() {
            refreshCount++
        }
        override suspend fun getMonthTasks(childId: String, year: Int, month: Int): List<Task> {
            monthFetchCount++
            return monthTasksProvider(childId, year, month)
        }
        override suspend fun createTask(task: Task): Result<String> = error("unused")
        override suspend fun createTasksFromSelection(
            childId: String,
            categoryId: String?,
            templateId: String?,
            selectedTemplateIds: List<String>?,
            dueDate: String,
            endDate: String,
            recurrenceType: TaskRecurrenceType,
            recurrenceWeekdays: List<Int>
        ): Result<List<Task>> = error("unused")
        override suspend fun updateTask(task: Task): Result<Unit> = error("unused")
        override suspend fun updateTaskDescription(taskId: String, description: String): Result<Unit> = error("unused")
        override suspend fun updateFutureTasksInSeries(seriesId: String, fromDate: String, task: Task): Result<Unit> = error("unused")
        override suspend fun deleteTask(taskId: String): Result<Unit> = error("unused")
        override suspend fun permanentlyDeleteTask(taskId: String): Result<Unit> = error("unused")
        override suspend fun restoreTask(taskId: String): Result<Unit> = error("unused")
        override suspend fun emptyRecycleBin(familyId: String): Result<Unit> = error("unused")
        override suspend fun completeTask(taskId: String, childId: String): Result<Unit> = error("unused")
        override suspend fun undoCompleteTask(taskId: String, childId: String, rewardPoints: Int): Result<Unit> = error("unused")
        override suspend fun verifyTask(taskId: String): Result<Unit> = error("unused")
        override suspend fun getTaskById(taskId: String): Result<Task> = error("unused")
        override suspend fun correctGrowthDomain(taskId: String, growthDomain: String): Result<Unit> = error("unused")
        override suspend fun reorderTasks(childId: String, dueDate: String, taskIds: List<String>): Result<Unit> {
            reorderCalls.add(Triple(childId, dueDate, taskIds))
            return reorderHandler(childId, dueDate, taskIds)
        }
    }

    private class FakeAuthRepository(private val children: List<ChildUserInfo>) : AuthRepository {
        override val currentUserId: String = "p1"
        override val isLoggedIn: Boolean = true
        override val hasAuthSession: Boolean = true
        override suspend fun restoreSession(): Result<User?> = Result.success(null)
        override suspend fun signUp(email: String, password: String, user: User): Result<User> = error("unused")
        override suspend fun signIn(email: String, password: String): Result<User> = error("unused")
        override suspend fun signOut() {}
        override fun observeCurrentUser(): Flow<User?> =
            flowOf(User(uid = "p1", familyId = "fam-1", role = UserRole.PARENT))
        override suspend fun updateUser(user: User): Result<Unit> = error("unused")
        override suspend fun createChildAccount(childName: String, familyId: String, inviteCode: String): Result<ChildCredentials> = error("unused")
        override suspend fun fetchChildUsers(familyId: String): Result<List<ChildUserInfo>> = Result.success(children)
        override suspend fun fetchParentUser(familyId: String): Result<ChildUserInfo?> = Result.success(null)
        override suspend fun deleteChildUser(childUid: String): Result<Unit> = error("unused")
        override suspend fun updateAvatar(userId: String, avatarUrl: String): Result<Unit> = error("unused")
        override suspend fun uploadAndSetAvatar(userId: String, imageBytes: ByteArray, fileName: String): Result<String> = error("unused")
        override suspend fun updateName(userId: String, newName: String): Result<Unit> = error("unused")
        override suspend fun refreshUserInfo(userId: String): Result<ChildUserInfo> = error("unused")
        override suspend fun generateBindingCode(childUid: String?, childName: String?, type: String): Result<String> = error("unused")
        override suspend fun getChildBindingCodes(familyId: String): Result<List<BindingCodeInfo>> = error("unused")
        override suspend fun exchangeBindingCode(code: String, deviceId: String, type: String, forceRebind: Boolean): Result<BindingCodeResult> = error("unused")
        override suspend fun signInWithEmailPassword(email: String, password: String): Result<User> = error("unused")
        override fun childPassword(childUid: String): String = ""
    }

    private fun createViewModel(
        children: List<ChildUserInfo>,
        taskRepo: FakeTaskRepository
    ): TasksViewModel {
        val categoryRepo = Proxy.newProxyInstance(
            CategoryRepository::class.java.classLoader,
            arrayOf(CategoryRepository::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "observeCategories" -> flowOf(emptyList<Category>())
                "observeCategoryTaskTemplates" -> flowOf(emptyList<CategoryTaskTemplate>())
                else -> emptyFlow<Any>()
            }
        } as CategoryRepository

        val templateRepo = Proxy.newProxyInstance(
            TaskTemplateRepository::class.java.classLoader,
            arrayOf(TaskTemplateRepository::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "observeTemplates" -> flowOf(emptyList<TaskTemplate>())
                else -> emptyFlow<Any>()
            }
        } as TaskTemplateRepository

        return TasksViewModel(
            taskRepository = taskRepo,
            authRepository = FakeAuthRepository(children),
            categoryRepository = categoryRepo,
            taskTemplateRepository = templateRepo,
            appContext = ContextWrapper(null)
        ).also {
            it.todayProvider = { LocalDate.parse(today) }
            viewModels.add(it)
        }
    }

    @Test
    fun cancelSortModeDiscardsDraftWithoutCallingRpc() = runTest(dispatcher) {
        val repo = FakeTaskRepository(
            tasksByChild = mapOf("c1" to listOf(makeTask("t1", "c1", 0), makeTask("t2", "c1", 1)))
        )
        val vm = createViewModel(listOf(ChildUserInfo("c1", "小明", 10)), repo)
        advanceUntilIdle()

        vm.enterSortMode(today)
        assertTrue(vm.uiState.value.isSortMode)
        vm.moveDraftTask("c1", 0, 1)
        assertEquals(listOf("t2", "t1"), vm.uiState.value.sortDraftIdsByChild["c1"])

        vm.cancelSortMode()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSortMode)
        assertTrue(vm.uiState.value.sortDraftIdsByChild.isEmpty())
        assertTrue(repo.reorderCalls.isEmpty())
        assertEquals(listOf("t1", "t2"), vm.uiState.value.tasks.map { it.id })
    }

    @Test
    fun submitSortOrderSendsOnlyChangedChildrenAndUpdatesLocalOrder() = runTest(dispatcher) {
        val repo = FakeTaskRepository(
            tasksByChild = mapOf(
                "c1" to listOf(makeTask("a1", "c1", 0), makeTask("a2", "c1", 1)),
                "c2" to listOf(makeTask("b1", "c2", 0), makeTask("b2", "c2", 1))
            )
        )
        val vm = createViewModel(
            listOf(ChildUserInfo("c1", "小明", 10), ChildUserInfo("c2", "小红", 20)),
            repo
        )
        advanceUntilIdle()

        vm.enterSortMode(today)
        vm.moveDraftTask("c2", 1, 0)
        vm.submitSortOrder(today)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSortMode)
        assertNull(vm.uiState.value.sortErrorMessage)
        assertEquals(listOf(Triple("c2", today, listOf("b2", "b1"))), repo.reorderCalls)
        assertEquals(
            listOf("b2", "b1"),
            vm.uiState.value.tasks.filter { it.childId == "c2" }.map { it.id }
        )
    }

    @Test
    fun submitConflictExitsSortModeKeepsErrorAndTriggersRefresh() = runTest(dispatcher) {
        val repo = FakeTaskRepository(
            tasksByChild = mapOf("c1" to listOf(makeTask("t1", "c1", 0), makeTask("t2", "c1", 1))),
            reorderHandler = { _, _, _ ->
                Result.failure(IllegalStateException("Task list changed, please refresh and reorder again"))
            }
        )
        val vm = createViewModel(listOf(ChildUserInfo("c1", "小明", 10)), repo)
        advanceUntilIdle()

        vm.enterSortMode(today)
        vm.moveDraftTask("c1", 0, 1)
        vm.submitSortOrder(today)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSortMode)
        assertEquals(1, repo.refreshCount)
        assertNotNull(vm.uiState.value.sortErrorMessage)
        assertEquals("任务列表已变化，请刷新后重新排序", vm.uiState.value.sortErrorMessage)
    }

    @Test
    fun partialFailureUpdatesSucceededChildAndKeepsSortModeForRetry() = runTest(dispatcher) {
        val repo = FakeTaskRepository(
            tasksByChild = mapOf(
                "c1" to listOf(makeTask("a1", "c1", 0), makeTask("a2", "c1", 1)),
                "c2" to listOf(makeTask("b1", "c2", 0), makeTask("b2", "c2", 1))
            ),
            reorderHandler = { childId, _, _ ->
                if (childId == "c1") Result.success(Unit)
                else Result.failure(IllegalStateException("网络超时"))
            }
        )
        val vm = createViewModel(
            listOf(ChildUserInfo("c1", "小明", 10), ChildUserInfo("c2", "小红", 20)),
            repo
        )
        advanceUntilIdle()

        vm.enterSortMode(today)
        vm.moveDraftTask("c1", 0, 1)
        vm.moveDraftTask("c2", 0, 1)
        vm.submitSortOrder(today)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isSortMode)
        assertEquals(0, repo.refreshCount)
        assertEquals("小明已保存；小红：网络超时", vm.uiState.value.sortErrorMessage)
        assertEquals(listOf("a2", "a1"), vm.uiState.value.sortBaselineIdsByChild["c1"])
        assertEquals(
            listOf("a2", "a1"),
            vm.uiState.value.tasks.filter { it.childId == "c1" }.map { it.id }
        )
    }

    @Test
    fun sortModeAndManageModeAreMutuallyExclusive() = runTest(dispatcher) {
        val repo = FakeTaskRepository(
            tasksByChild = mapOf("c1" to listOf(makeTask("t1", "c1", 0), makeTask("t2", "c1", 1)))
        )
        val vm = createViewModel(listOf(ChildUserInfo("c1", "小明", 10)), repo)
        advanceUntilIdle()

        vm.toggleManageMode()
        assertTrue(vm.uiState.value.isManageMode)

        vm.enterSortMode(today)
        assertFalse(vm.uiState.value.isManageMode)
        assertTrue(vm.uiState.value.isSortMode)

        vm.toggleManageMode()
        assertFalse(vm.uiState.value.isManageMode)
    }

    @Test
    fun calendarViewAllowsSortForFutureDateAndRejectsPastDate() = runTest(dispatcher) {
        val pastDate = "2026-12-23"
        val futureDate = "2026-12-26"
        val monthList = listOf(
            makeTask("p1", "c1", 0, dueDate = pastDate),
            makeTask("p2", "c1", 1, dueDate = pastDate),
            makeTask("f1", "c1", 0, dueDate = futureDate),
            makeTask("f2", "c1", 1, dueDate = futureDate)
        )
        val repo = FakeTaskRepository(
            tasksByChild = emptyMap(),
            monthTasksProvider = { childId, _, _ -> if (childId == "c1") monthList else emptyList() }
        )
        val vm = createViewModel(listOf(ChildUserInfo("c1", "小明", 10)), repo)
        advanceUntilIdle()

        vm.toggleViewMode()
        advanceUntilIdle()
        assertEquals(ViewMode.CALENDAR, vm.uiState.value.viewMode)

        vm.onDateClicked(LocalDate.parse(pastDate))
        vm.enterSortMode(pastDate)
        assertFalse(vm.uiState.value.isSortMode)

        vm.onDateClicked(LocalDate.parse(futureDate))
        vm.enterSortMode(futureDate)
        assertTrue(vm.uiState.value.isSortMode)
        assertEquals(listOf("f1", "f2"), vm.uiState.value.sortDraftIdsByChild["c1"])
    }

    @Test
    fun calendarViewCancelAndSubmitUpdateSelectedDateAndMonthTasks() = runTest(dispatcher) {
        val futureDate = "2026-12-26"
        val futureLocalDate = LocalDate.parse(futureDate)
        val monthList = listOf(
            makeTask("f1", "c1", 0, dueDate = futureDate),
            makeTask("f2", "c1", 1, dueDate = futureDate)
        )
        val repo = FakeTaskRepository(
            tasksByChild = mapOf("c1" to monthList),
            monthTasksProvider = { childId, _, _ -> if (childId == "c1") monthList else emptyList() }
        )
        val vm = createViewModel(listOf(ChildUserInfo("c1", "小明", 10)), repo)
        advanceUntilIdle()

        vm.toggleViewMode()
        advanceUntilIdle()
        vm.onDateClicked(futureLocalDate)

        // 先验证取消不写库并恢复顺序
        vm.enterSortMode(futureDate)
        vm.moveDraftTask("c1", 0, 1)
        vm.cancelSortMode()
        assertFalse(vm.uiState.value.isSortMode)
        assertTrue(repo.reorderCalls.isEmpty())
        assertEquals(listOf("f1", "f2"), vm.uiState.value.selectedDateTasks.map { it.id })

        // 再验证提交同步更新 selectedDateTasks、monthTasks 与 tasks
        vm.enterSortMode(futureDate)
        vm.moveDraftTask("c1", 0, 1)
        vm.submitSortOrder(futureDate)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSortMode)
        assertNull(vm.uiState.value.sortErrorMessage)
        assertEquals(listOf(Triple("c1", futureDate, listOf("f2", "f1"))), repo.reorderCalls)
        assertEquals(listOf("f2", "f1"), vm.uiState.value.selectedDateTasks.map { it.id })
        assertEquals(listOf("f2", "f1"), vm.uiState.value.monthTasks[futureLocalDate]?.map { it.id })
        assertEquals(listOf("f2", "f1"), vm.uiState.value.tasks.filter { it.dueDate == futureDate }.map { it.id })
    }

    @Test
    fun calendarViewSortModeLocksDateMonthAndViewSwitching() = runTest(dispatcher) {
        val futureDate = "2026-12-26"
        val monthList = listOf(
            makeTask("f1", "c1", 0, dueDate = futureDate),
            makeTask("f2", "c1", 1, dueDate = futureDate)
        )
        val repo = FakeTaskRepository(
            tasksByChild = emptyMap(),
            monthTasksProvider = { childId, _, _ -> if (childId == "c1") monthList else emptyList() }
        )
        val vm = createViewModel(listOf(ChildUserInfo("c1", "小明", 10)), repo)
        advanceUntilIdle()

        vm.toggleViewMode()
        advanceUntilIdle()
        vm.onDateClicked(LocalDate.parse(futureDate))
        vm.enterSortMode(futureDate)
        assertTrue(vm.uiState.value.isSortMode)

        vm.onDateClicked(LocalDate.parse("2026-12-27"))
        vm.changeMonth(YearMonth.of(2027, 1))
        vm.toggleViewMode()

        assertEquals(LocalDate.parse(futureDate), vm.uiState.value.selectedDate)
        assertEquals(ViewMode.CALENDAR, vm.uiState.value.viewMode)
        assertTrue(vm.uiState.value.isSortMode)
    }

    @Test
    fun calendarViewSubmitConflictReloadsMonthDataAndUpdatesSelectedDate() = runTest(dispatcher) {
        val futureDate = "2026-12-26"
        var serverTasks = listOf(
            makeTask("f1", "c1", 0, dueDate = futureDate),
            makeTask("f2", "c1", 1, dueDate = futureDate)
        )
        val repo = FakeTaskRepository(
            tasksByChild = emptyMap(),
            monthTasksProvider = { childId, _, _ -> if (childId == "c1") serverTasks else emptyList() },
            reorderHandler = { _, _, _ ->
                Result.failure(IllegalStateException("Task list changed, please refresh and reorder again"))
            }
        )
        val vm = createViewModel(listOf(ChildUserInfo("c1", "小明", 10)), repo)
        advanceUntilIdle()

        vm.toggleViewMode()
        advanceUntilIdle()
        vm.onDateClicked(LocalDate.parse(futureDate))
        vm.enterSortMode(futureDate)
        vm.moveDraftTask("c1", 0, 1)

        // 模拟其他端新增了一项任务导致提交冲突
        serverTasks = serverTasks + makeTask("f3", "c1", 2, dueDate = futureDate)
        val fetchBeforeSubmit = repo.monthFetchCount
        vm.submitSortOrder(futureDate)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSortMode)
        assertEquals(1, repo.refreshCount)
        assertEquals(fetchBeforeSubmit + 1, repo.monthFetchCount)
        assertEquals("任务列表已变化，请刷新后重新排序", vm.uiState.value.sortErrorMessage)
        assertEquals(listOf("f1", "f2", "f3"), vm.uiState.value.selectedDateTasks.map { it.id })
    }
}
