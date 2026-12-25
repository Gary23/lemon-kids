package com.lemonkids.parent.feature.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lemonkids.parent.ui.theme.ParentColors
import com.lemonkids.shared.model.TaskStatus
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private enum class Density { NONE, LIGHT, MEDIUM, HEAVY }

@Composable
fun CalendarView(
    onEditTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onCreateTask: (LocalDate) -> Unit,
    viewModel: TasksViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val yearMonth = remember(uiState.selectedDate) { YearMonth.from(uiState.selectedDate) }
    val today = remember { LocalDate.now(ZoneId.of("Asia/Shanghai")) }
    val todayString = today.toString()
    val selDate = uiState.selectedDate
    val selDateString = selDate.toString()
    val selTasks = uiState.selectedDateTasks
    val isCalendarLocked = uiState.isSortMode || uiState.isSubmittingSort
    val canSort = remember(selTasks, selDateString, todayString) {
        canEnterSortModeOnDate(selTasks, selDateString, todayString)
    }

    val lazyListState = rememberLazyListState()
    val dragSortController = rememberTaskDragSortController(
        lazyListState = lazyListState,
        isSortMode = uiState.isSortMode,
        isSubmittingSort = uiState.isSubmittingSort,
        sortDraftIdsByChild = uiState.sortDraftIdsByChild,
        onMoveTask = viewModel::moveDraftTask
    )

    Column(modifier = Modifier.fillMaxSize()) {
        // ===== 日历网格（可滚动） =====
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.55f)
                .padding(horizontal = 12.dp)
        ) {
            item {
                MonthHeader(
                    yearMonth = yearMonth,
                    enabled = !isCalendarLocked,
                    onPrev = { viewModel.changeMonth(yearMonth.minusMonths(1)) },
                    onNext = { viewModel.changeMonth(yearMonth.plusMonths(1)) }
                )
                Spacer(Modifier.height(6.dp))
            }
            item { WeekHeaderRow(); Spacer(Modifier.height(2.dp)) }

            val daysInMonth = yearMonth.lengthOfMonth()
            val firstDayOfWeek = yearMonth.atDay(1).dayOfWeek.value
            val startOffset = firstDayOfWeek % 7
            val totalCells = startOffset + daysInMonth
            val rows = (totalCells + 6) / 7

            for (row in 0 until rows) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        for (col in 0..6) {
                            val cellIndex = row * 7 + col
                            val dayNum = cellIndex - startOffset + 1
                            if (dayNum in 1..daysInMonth) {
                                val date = yearMonth.atDay(dayNum)
                                val tasks = uiState.monthTasks[date]
                                val density = when {
                                    tasks == null || tasks.isEmpty() -> Density.NONE
                                    tasks.size <= 2 -> Density.LIGHT
                                    tasks.size <= 4 -> Density.MEDIUM
                                    else -> Density.HEAVY
                                }
                                val allCompleted = tasks != null && tasks.isNotEmpty() &&
                                    tasks.all { it.status == TaskStatus.DONE || it.status == TaskStatus.VERIFIED }
                                DayCell(
                                    day = dayNum,
                                    isToday = date == today,
                                    isSelected = date == selDate,
                                    density = density,
                                    allCompleted = allCompleted,
                                    enabled = !isCalendarLocked,
                                    onClick = { viewModel.onDateClicked(date) },
                                    onLongClick = { onCreateTask(date) }
                                )
                            } else {
                                Box(Modifier.weight(1f).height(44.dp))
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(4.dp)) }
        }

        HorizontalDivider()

        // ===== 选中日任务列表（固定区域） =====
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.45f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${selDate.monthValue}月${selDate.dayOfMonth}日 任务",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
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
                        onClick = { viewModel.enterSortMode(selDateString) }
                    )
                }
            }

            if (selTasks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 16.dp)
                ) {
                    Text(
                        "这一天没有任务",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            } else {
                val tasksByChild = selTasks.groupBy { it.childId }
                val childUserOrder = uiState.childUsers.map { it.uid }
                val orderedChildIds = childUserOrder.filter { it in tasksByChild } +
                    tasksByChild.keys.filter { it !in childUserOrder }

                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                                    .padding(top = 4.dp),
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
                                    "$childName · 当日任务",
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
                            TaskListItem(
                                task = task,
                                modifier = dragSortController.itemModifier(task.id),
                                isSortMode = uiState.isSortMode,
                                isDragging = dragSortController.isDragging(task.id),
                                onEdit = { onEditTask(task.id) },
                                onDelete = { onDeleteTask(task.id) },
                                dragHandleModifier = dragSortController.dragHandleModifier(
                                    childId = childId,
                                    taskId = task.id,
                                    childTaskCount = childTasks.size
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthHeader(
    yearMonth: YearMonth,
    enabled: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val arrowColor = if (enabled) MaterialTheme.colorScheme.onSurface
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrev, enabled = enabled) { Text("◀", fontSize = 18.sp, color = arrowColor) }
        Text("${yearMonth.year}年 ${yearMonth.monthValue}月", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        IconButton(onClick = onNext, enabled = enabled) { Text("▶", fontSize = 18.sp, color = arrowColor) }
    }
}

@Composable
private fun WeekHeaderRow() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf("日", "一", "二", "三", "四", "五", "六").forEach {
            Text(it, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RowScope.DayCell(
    day: Int,
    isToday: Boolean,
    isSelected: Boolean,
    density: Density,
    allCompleted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val bgColor = when {
        isSelected -> ParentColors.WarmAmber
        isToday -> ParentColors.WarmSurface
        else -> MaterialTheme.colorScheme.surface
    }
    val textColor = when {
        isSelected -> Color.White
        isToday -> ParentColors.StarText
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val dotColor = when (density) {
        Density.NONE -> null
        Density.LIGHT, Density.MEDIUM, Density.HEAVY -> when {
            isSelected -> Color.White.copy(alpha = 0.85f)
            allCompleted -> ParentColors.Success
            else -> ParentColors.WarmAmber
        }
    }
    Box(
        modifier = Modifier.weight(1f).height(42.dp).padding(2.dp)
            .clip(RoundedCornerShape(10.dp)).background(bgColor)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                day.toString(),
                fontSize = 14.sp,
                fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
                color = textColor
            )
            dotColor?.let { c -> Spacer(Modifier.height(2.dp)); Box(Modifier.size(5.dp).clip(CircleShape).background(c)) }
        }
    }
}
