package com.lemonkids.parent.feature.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lemonkids.parent.ui.theme.ParentColors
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
    // 列表页是家长端首页，只聚焦今天；历史和未来任务统一在日历中查看。
    val todayTasks = uiState.tasks.filter { it.dueDate == today.toString() }
    var statusFilter by remember { mutableStateOf(TaskStatusFilter.ALL) }
    var deleteRequest by remember { mutableStateOf<CategoryDeleteRequest?>(null) }

    val completedCount = todayTasks.count { it.status == "DONE" || it.status == "VERIFIED" }
    val pendingCount = todayTasks.count { it.status == "PENDING" }
    val earnedPoints = todayTasks
        .filter { it.status == "DONE" || it.status == "VERIFIED" }
        .sumOf { it.rewardPoints }
    val filteredTodayTasks = when (statusFilter) {
        TaskStatusFilter.ALL -> todayTasks
        TaskStatusFilter.PENDING -> todayTasks.filter { it.status == "PENDING" }
        TaskStatusFilter.DONE -> todayTasks.filter { it.status == "DONE" || it.status == "VERIFIED" }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Text(
                        "任务管理",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                actions = {
                    if (uiState.isManageMode) {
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
                    } else {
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

            when {
                uiState.viewMode == ViewMode.CALENDAR -> {
                    CalendarView(
                        onEditTask = onEditTask,
                        onDeleteTask = { viewModel.deleteTask(it) },
                        onDeleteCategoryTasks = { label, taskIds ->
                            deleteRequest = CategoryDeleteRequest(label, taskIds)
                        },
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
                    Box(Modifier.fillMaxSize()) {
                        val tasksByChild = filteredTodayTasks.groupBy { it.childId }
                        val orderedChildIds = uiState.childUsers.map { it.uid }.filter { it in tasksByChild } +
                            tasksByChild.keys.filter { it !in uiState.childUsers.map { child -> child.uid } }
                        val categoryKeys = tasksByChild.flatMap { (childId, tasks) ->
                            tasks.map { "$childId:${it.categoryName}" }.distinct()
                        }.toSet()

                        LazyColumn(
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
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterPill(
                                            label = "全部 (${todayTasks.size})",
                                            selected = statusFilter == TaskStatusFilter.ALL,
                                            onClick = { statusFilter = TaskStatusFilter.ALL }
                                        )
                                        FilterPill(
                                            label = "待完成 ($pendingCount)",
                                            selected = statusFilter == TaskStatusFilter.PENDING,
                                            onClick = { statusFilter = TaskStatusFilter.PENDING }
                                        )
                                        FilterPill(
                                            label = "已完成 ($completedCount)",
                                            selected = statusFilter == TaskStatusFilter.DONE,
                                            onClick = { statusFilter = TaskStatusFilter.DONE }
                                        )
                                    }

                                    val allExpanded = categoryKeys.isNotEmpty() && categoryKeys.all {
                                        uiState.expandedCategories.contains(it)
                                    }
                                    if (categoryKeys.isNotEmpty()) {
                                        Text(
                                            text = if (allExpanded) "全部折叠" else "全部展开",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { viewModel.toggleCollapseAll(categoryKeys) }
                                                .padding(horizontal = 6.dp, vertical = 4.dp)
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
                                val childTasks = tasksByChild[childId] ?: continue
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
                                    }
                                }
                                val grouped = childTasks.groupBy { it.categoryName }
                                val categoryNames = uiState.categories.map { it.name }
                                val orderedCategoryNames = categoryNames.filter { it in grouped } +
                                    grouped.keys.filter { it !in categoryNames }
                                for (categoryName in orderedCategoryNames) {
                                    val tasks = grouped[categoryName] ?: continue
                                    val displayName = when (categoryName) {
                                        "other", "" -> "默认"
                                        else -> categoryName
                                    }
                                    val categoryKey = "$childId:$categoryName"
                                    val isExpanded = uiState.expandedCategories.contains(categoryKey)
                                    val cancellableIds = tasks.filter { it.isCancellableByParent() }.map { it.id }
                                    item(key = "cat_$categoryKey") {
                                        CategoryHeader(
                                            name = displayName,
                                            count = tasks.size,
                                            pendingCount = cancellableIds.size,
                                            isExpanded = isExpanded,
                                            onClick = { viewModel.toggleCategoryExpand(categoryKey) },
                                            onDeletePending = {
                                                deleteRequest = CategoryDeleteRequest(
                                                    "$childName「$displayName」分类",
                                                    cancellableIds
                                                )
                                            }
                                        )
                                    }
                                    if (isExpanded) {
                                        items(tasks, key = { "${it.id}_${it.dueDate}" }) { task ->
                                            TaskRow(
                                                task = task,
                                                isManageMode = uiState.isManageMode,
                                                isSelected = uiState.selectedTaskIds.contains(task.id),
                                                onToggleSelect = { viewModel.toggleTaskSelection(task.id) },
                                                onEdit = { onEditTask(task.id) },
                                                onDelete = { viewModel.deleteTask(task.id) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (uiState.isLoading) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(36.dp), color = ParentColors.WarmAmber)
                            }
                        }
                    }
                }
            }
        }

        deleteRequest?.let { request ->
            AlertDialog(
                onDismissRequest = { deleteRequest = null },
                title = { Text("删除分类任务") },
                text = {
                    Text("确定删除${request.label}当天的 ${request.taskIds.size} 个未完成任务吗？已完成任务不会受影响。")
                },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.deleteTasks(request.taskIds)
                        deleteRequest = null
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { deleteRequest = null }) { Text("取消") }
                }
            )
        }
    }
}

private data class CategoryDeleteRequest(val label: String, val taskIds: List<String>)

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
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface,
        border = if (selected) null else BorderStroke(1.dp, ParentColors.CardBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun CategoryHeader(
    name: String,
    count: Int,
    pendingCount: Int,
    isExpanded: Boolean,
    onClick: () -> Unit,
    onDeletePending: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(ParentColors.Info)
            )
            Spacer(Modifier.width(8.dp))
            Text(name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.width(6.dp))
            Text("$count 项", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pendingCount > 0) {
                TextButton(
                    onClick = onDeletePending,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Text(
                        "清空未完成($pendingCount)",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Icon(
                if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun TaskRow(
    task: TaskUiItem,
    isManageMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val canCancel = task.status == "PENDING" && runCatching {
        LocalDate.parse(task.dueDate) >= LocalDate.now(ZoneId.of("Asia/Shanghai"))
    }.getOrDefault(false)
    val isDone = task.status == "DONE" || task.status == "VERIFIED"

    val (statusText, statusTextColor, statusBgColor) = when (task.status) {
        "DONE" -> Triple("已完成", ParentColors.OnSuccess, ParentColors.SuccessSurface)
        "VERIFIED" -> Triple("已通过", ParentColors.OnSuccess, ParentColors.SuccessSurface)
        "EXPIRED" -> Triple("已过期", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
        "REJECTED" -> Triple("已驳回", MaterialTheme.colorScheme.error, Color(0xFFFEF2F2))
        else -> Triple("待完成", ParentColors.Pending, ParentColors.PendingSurface)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clickable(enabled = isManageMode && canCancel || !isManageMode) {
                if (isManageMode) onToggleSelect() else onEdit()
            },
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) ParentColors.WarmAmber else ParentColors.CardBorder
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) ParentColors.WarmSurface else MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isManageMode && canCancel) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ),
                    modifier = Modifier.size(36.dp)
                )
                Spacer(Modifier.width(4.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = task.title,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = if (isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = statusBgColor
                    ) {
                        Text(
                            text = statusText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = statusTextColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                if (task.description.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = "当天描述：${task.description}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(shape = RoundedCornerShape(6.dp), color = ParentColors.StarSurface) {
                            Text(
                                "+${task.rewardPoints} ⭐",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ParentColors.StarText,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (task.dueTime != null) {
                            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Text(
                                    task.dueTime,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    if (!isManageMode) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = "编辑",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            if (canCancel) {
                                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "删除",
                                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
