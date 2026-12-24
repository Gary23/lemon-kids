package com.lemonkids.parent.feature.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lemonkids.parent.ui.theme.ParentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class TaskStatusFilter { ALL, PENDING, DONE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    onCreateTask: () -> Unit,
    onEditTask: (String) -> Unit,
    viewModel: TasksViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val today = remember { LocalDate.now(ZoneId.of("Asia/Shanghai")) }
    val todayString = today.toString()
    // 列表页是家长端首页，只聚焦今天；历史和未来任务统一在日历中查看。
    val todayTasks = remember(uiState.tasks, todayString) {
        sortTasksForDisplay(uiState.tasks.filter { it.dueDate == todayString })
    }
    var statusFilter by remember { mutableStateOf(TaskStatusFilter.ALL) }
    val effectiveFilter = if (uiState.isSortMode) TaskStatusFilter.ALL else statusFilter
    val canSort = remember(todayTasks, todayString) { canEnterSortMode(todayTasks, todayString) }

    val completedCount = todayTasks.count { it.status == "DONE" || it.status == "VERIFIED" }
    val pendingCount = todayTasks.count { it.status == "PENDING" }
    val earnedPoints = todayTasks
        .filter { it.status == "DONE" || it.status == "VERIFIED" }
        .sumOf { it.rewardPoints }
    val filteredTodayTasks = when (effectiveFilter) {
        TaskStatusFilter.ALL -> todayTasks
        TaskStatusFilter.PENDING -> todayTasks.filter { it.status == "PENDING" }
        TaskStatusFilter.DONE -> todayTasks.filter { it.status == "DONE" || it.status == "VERIFIED" }
    }

    val lazyListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val spacingPx = remember(density) { with(density) { 8.dp.roundToPx() } }
    val edgeZonePx = remember(density) { with(density) { 72.dp.toPx() } }
    val maxEdgeScrollPx = remember(density) { with(density) { 18.dp.toPx() } }
    val defaultItemHeightPx = remember(density) { with(density) { 92.dp.roundToPx() } }

    var draggingChildId by remember { mutableStateOf<String?>(null) }
    var draggingTaskId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    fun clearDragState() {
        draggingChildId = null
        draggingTaskId = null
        dragOffsetY = 0f
    }

    fun trySwapDraggedItem() {
        val childId = draggingChildId ?: return
        val taskId = draggingTaskId ?: return
        val latestState = viewModel.uiState.value
        if (!latestState.isSortMode || latestState.isSubmittingSort) return
        val draftIds = latestState.sortDraftIdsByChild[childId] ?: return
        val currentIndex = draftIds.indexOf(taskId)
        if (currentIndex < 0) return

        val visibleByKey = lazyListState.layoutInfo.visibleItemsInfo.associateBy { it.key }
        val heights = draftIds.map { id -> visibleByKey["task_$id"]?.size ?: defaultItemHeightPx }
        val swap = computeDragSwap(
            draggedIndex = currentIndex,
            dragOffsetY = dragOffsetY,
            itemHeights = heights,
            spacingPx = spacingPx
        ) ?: return

        val anchorIndex = lazyListState.firstVisibleItemIndex
        val anchorOffset = lazyListState.firstVisibleItemScrollOffset
        val anchorKey = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        val needsPinAnchor = anchorKey == "task_$taskId" || anchorKey == "task_${draftIds[swap.newIndex]}"

        viewModel.moveDraftTask(childId, currentIndex, swap.newIndex)
        dragOffsetY += swap.offsetDelta

        if (needsPinAnchor) {
            coroutineScope.launch {
                lazyListState.scrollToItem(anchorIndex, anchorOffset)
            }
        }
    }

    LaunchedEffect(uiState.isSortMode) {
        if (!uiState.isSortMode) clearDragState()
    }

    // 拖拽靠近视口上下边缘时自动滚动列表，便于长列表跨屏调序。
    LaunchedEffect(draggingTaskId) {
        val activeTaskId = draggingTaskId ?: return@LaunchedEffect
        while (draggingTaskId == activeTaskId) {
            val info = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "task_$activeTaskId" }
            val viewportHeight = lazyListState.layoutInfo.viewportSize.height.toFloat()
            if (info != null && viewportHeight > 0f) {
                val centerY = info.offset + info.size / 2f + dragOffsetY
                val delta = computeEdgeScrollDelta(centerY, viewportHeight, edgeZonePx, maxEdgeScrollPx)
                if (delta != 0f) {
                    val scrolled = lazyListState.scrollBy(delta)
                    if (scrolled != 0f) {
                        dragOffsetY += scrolled
                        trySwapDraggedItem()
                    }
                }
            }
            delay(16L)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Text(
                        text = if (uiState.isSortMode) "调整任务顺序" else "任务管理",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                actions = {
                    when {
                        uiState.isSortMode -> {
                            Text(
                                text = "同孩子内拖动调序",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 16.dp)
                            )
                        }
                        uiState.isManageMode -> {
                            TextButton(
                                onClick = { viewModel.batchDeleteTasks() },
                                enabled = uiState.selectedTaskIds.isNotEmpty()
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "删除${if (uiState.selectedTaskIds.isNotEmpty()) "(${uiState.selectedTaskIds.size})" else ""}",
                                    color = if (uiState.selectedTaskIds.isNotEmpty()) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { viewModel.toggleManageMode() }) {
                                Text("退出")
                            }
                        }
                        else -> {
                            ViewModeSwitch(
                                viewMode = uiState.viewMode,
                                onSelect = { target ->
                                    if (uiState.viewMode != target) viewModel.toggleViewMode()
                                }
                            )
                            if (uiState.viewMode == ViewMode.LIST) {
                                TextButton(
                                    onClick = { viewModel.toggleManageMode() },
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Text("管理", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Button(
                                onClick = onCreateTask,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ParentColors.WarmAmber,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .padding(end = 10.dp)
                                    .height(34.dp)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "新建任务", modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(2.dp))
                                Text("新建", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (uiState.viewMode == ViewMode.LIST) ParentColors.WarmSurface
                    else MaterialTheme.colorScheme.background
                ),
                windowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp)
            )

            uiState.errorMessage?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            uiState.sortErrorMessage?.let { message ->
                SortErrorBanner(
                    message = message,
                    onDismiss = { viewModel.dismissSortError() }
                )
            }

            when {
                uiState.viewMode == ViewMode.CALENDAR -> {
                    CalendarView(
                        onEditTask = onEditTask,
                        onDeleteTask = { viewModel.deleteTask(it) },
                        onCreateTask = { date ->
                            viewModel.onDateClicked(date)
                            onCreateTask()
                        },
                        viewModel = viewModel
                    )
                }
                todayTasks.isEmpty() && !uiState.isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text("\uD83C\uDF4B", fontSize = 44.sp)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "今天还没有安排任务",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "点击右上角「+ 新建」快速排程，或切换到日历查看其他日期",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        val tasksByChild = filteredTodayTasks.groupBy { it.childId }
                        val childUserOrder = uiState.childUsers.map { it.uid }
                        val orderedChildIds = childUserOrder.filter { it in tasksByChild } +
                            tasksByChild.keys.filter { it !in childUserOrder }

                        LazyColumn(
                            state = lazyListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "today_summary") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    ParentColors.WarmSurface,
                                                    MaterialTheme.colorScheme.background
                                                )
                                            )
                                        )
                                        .padding(horizontal = 16.dp, vertical = 6.dp)
                                ) {
                                    TodayProgressCard(
                                        dateLabel = today.format(DateTimeFormatter.ofPattern("M月d日")),
                                        completedCount = completedCount,
                                        totalCount = todayTasks.size,
                                        earnedPoints = earnedPoints
                                    )
                                }
                            }

                            item(key = "status_filters") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        FilterPill(
                                            label = "全部 (${todayTasks.size})",
                                            selected = effectiveFilter == TaskStatusFilter.ALL,
                                            enabled = !uiState.isSortMode,
                                            onClick = { statusFilter = TaskStatusFilter.ALL }
                                        )
                                        FilterPill(
                                            label = "待完成 ($pendingCount)",
                                            selected = effectiveFilter == TaskStatusFilter.PENDING,
                                            enabled = !uiState.isSortMode,
                                            onClick = { statusFilter = TaskStatusFilter.PENDING }
                                        )
                                        FilterPill(
                                            label = "已完成 ($completedCount)",
                                            selected = effectiveFilter == TaskStatusFilter.DONE,
                                            enabled = !uiState.isSortMode,
                                            onClick = { statusFilter = TaskStatusFilter.DONE }
                                        )
                                    }

                                    if (uiState.isSortMode) {
                                        Text(
                                            text = "排序中",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = ParentColors.WarmAmber,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                        )
                                    } else {
                                        SortEntryButton(
                                            enabled = canSort && !uiState.isManageMode && !uiState.isLoading,
                                            onClick = {
                                                statusFilter = TaskStatusFilter.ALL
                                                viewModel.enterSortMode(todayString)
                                            }
                                        )
                                    }
                                }
                            }

                            if (filteredTodayTasks.isEmpty()) {
                                item(key = "empty_filtered") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 40.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "当前筛选下暂无任务",
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            for (childId in orderedChildIds) {
                                val rawChildTasks = tasksByChild[childId] ?: continue
                                val childTasks = if (uiState.isSortMode) {
                                    applyChildSortDraft(rawChildTasks, uiState.sortDraftIdsByChild[childId])
                                } else {
                                    sortTasksForDisplay(rawChildTasks)
                                }
                                val childName = uiState.childUsers.find { it.uid == childId }?.name
                                    ?: childTasks.firstOrNull()?.childName.orEmpty().ifBlank { "孩子" }
                                item(key = "child_$childId") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 16.dp, end = 16.dp, top = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(ParentColors.WarmAmber),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                childName.take(1),
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "$childName · 今日任务",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        if (uiState.isSortMode && childTasks.size >= 2) {
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "拖动右侧手柄排序",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                items(childTasks, key = { "task_${it.id}" }) { task ->
                                    val isDragging = uiState.isSortMode && draggingTaskId == task.id
                                    val canDragItem = uiState.isSortMode && !uiState.isSubmittingSort && childTasks.size >= 2
                                    val handleModifier = if (canDragItem) {
                                        Modifier.pointerInput(uiState.isSortMode, childId, task.id) {
                                            detectDragGestures(
                                                onDragStart = {
                                                    draggingChildId = childId
                                                    draggingTaskId = task.id
                                                    dragOffsetY = 0f
                                                },
                                                onDragEnd = { clearDragState() },
                                                onDragCancel = { clearDragState() },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragOffsetY += dragAmount.y
                                                    trySwapDraggedItem()
                                                }
                                            )
                                        }
                                    } else {
                                        Modifier
                                    }

                                    TaskListItem(
                                        task = task,
                                        modifier = Modifier
                                            .padding(horizontal = 16.dp)
                                            .zIndex(if (isDragging) 1f else 0f)
                                            .graphicsLayer {
                                                translationY = if (isDragging) dragOffsetY else 0f
                                            },
                                        isManageMode = uiState.isManageMode,
                                        isSelected = uiState.selectedTaskIds.contains(task.id),
                                        isSortMode = uiState.isSortMode,
                                        isDragging = isDragging,
                                        onToggleSelect = { viewModel.toggleTaskSelection(task.id) },
                                        onEdit = { onEditTask(task.id) },
                                        onDelete = { viewModel.deleteTask(task.id) },
                                        dragHandleModifier = handleModifier
                                    )
                                }
                            }
                        }

                        if (uiState.isLoading) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(36.dp), color = ParentColors.WarmAmber)
                            }
                        }
                    }

                    if (uiState.isSortMode) {
                        SortActionBar(
                            isSubmitting = uiState.isSubmittingSort,
                            onCancel = {
                                clearDragState()
                                viewModel.cancelSortMode()
                            },
                            onSubmit = {
                                clearDragState()
                                viewModel.submitSortOrder(todayString)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SortEntryButton(
    enabled: Boolean,
    onClick: () -> Unit
) {
    val contentColor = if (enabled) MaterialTheme.colorScheme.onBackground
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (enabled) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, ParentColors.CardBorder),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.SwapVert,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "排序",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = contentColor
            )
        }
    }
}

@Composable
private fun SortErrorBanner(
    message: String,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFFFEF2F2),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.3f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = message,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp)
            ) {
                Text("知道了", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun SortActionBar(
    isSubmitting: Boolean,
    onCancel: () -> Unit,
    onSubmit: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp
    ) {
        Column {
            HorizontalDivider(color = ParentColors.CardBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !isSubmitting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                ) {
                    Text("取消", fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onSubmit,
                    enabled = !isSubmitting,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ParentColors.WarmAmber,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("提交中", fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("提交", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewModeSwitch(
    viewMode: ViewMode,
    onSelect: (ViewMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(modifier = Modifier.padding(2.dp)) {
            ViewModeSegment("今日", viewMode == ViewMode.LIST) { onSelect(ViewMode.LIST) }
            ViewModeSegment("日历", viewMode == ViewMode.CALENDAR) { onSelect(ViewMode.CALENDAR) }
        }
    }
}

@Composable
private fun ViewModeSegment(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        shadowElevation = if (selected) 1.dp else 0.dp,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun TodayProgressCard(
    dateLabel: String,
    completedCount: Int,
    totalCount: Int,
    earnedPoints: Int
) {
    val progress = if (totalCount > 0) completedCount.toFloat() / totalCount.toFloat() else 0f
    val percent = (progress * 100).toInt()

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, ParentColors.WarmBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(Color.White, ParentColors.WarmSurface)
                    )
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "今日任务进度 · $dateLabel",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$completedCount / $totalCount",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ParentColors.StarSurface
                    ) {
                        Text(
                            text = "已获 +$earnedPoints ⭐",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ParentColors.StarText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Box(modifier = Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 6.dp.toPx()
                    drawArc(
                        color = ParentColors.WarmBorder,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = strokeWidth)
                    )
                    drawArc(
                        color = ParentColors.WarmAmber,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
                Text(
                    text = "$percent%",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParentColors.StarText
                )
            }
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bgColor = when {
        selected -> MaterialTheme.colorScheme.onBackground
        !enabled -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.surface
    }
    val textColor = when {
        selected -> Color.White
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        border = if (selected) null else BorderStroke(1.dp, ParentColors.CardBorder),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}
