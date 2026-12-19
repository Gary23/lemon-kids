package com.lemonkids.parent.feature.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lemonkids.parent.ui.theme.ParentColors
import com.lemonkids.shared.model.TaskStatus
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth

private enum class Density { NONE, LIGHT, MEDIUM, HEAVY }

@Composable
fun CalendarView(
    onEditTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onDeleteCategoryTasks: (String, List<String>) -> Unit,
    onCreateTask: (LocalDate) -> Unit,
    viewModel: TasksViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val yearMonth = remember(uiState.selectedDate) { YearMonth.from(uiState.selectedDate) }
    val today = remember { LocalDate.now(ZoneId.of("Asia/Shanghai")) }

    Column(modifier = Modifier.fillMaxSize()) {
        // ===== 日历网格（可滚动） =====
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.55f)
                .padding(horizontal = 12.dp)
        ) {
            item { MonthHeader(yearMonth, { viewModel.changeMonth(yearMonth.minusMonths(1)) }, { viewModel.changeMonth(yearMonth.plusMonths(1)) }); Spacer(Modifier.height(6.dp)) }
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
                                    day = dayNum, isToday = date == today,
                                    isSelected = date == uiState.selectedDate,
                                    density = density,
                                    allCompleted = allCompleted,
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
        val selTasks = uiState.selectedDateTasks
        val selDate = uiState.selectedDate
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.45f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (selTasks.isEmpty()) {
                Text("这一天没有任务", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp))
            } else {
                val tasksByChild = selTasks.groupBy { it.childId }
                val orderedChildIds = uiState.childUsers.map { it.uid }.filter { it in tasksByChild } +
                    tasksByChild.keys.filter { it !in uiState.childUsers.map { child -> child.uid } }
                val categoryNames = uiState.categories.map { it.name }
                orderedChildIds.forEachIndexed { childIndex, childId ->
                    val childTasks = tasksByChild[childId] ?: return@forEachIndexed
                    val childName = uiState.childUsers.find { it.uid == childId }?.name
                        ?: childTasks.firstOrNull()?.childName.orEmpty().ifBlank { "孩子" }
                    Text(
                        "$childName ${selDate.monthValue}月${selDate.dayOfMonth}日 任务",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))

                    val tasksByCategory = childTasks.groupBy { it.categoryName }
                    val orderedCategoryNames = categoryNames.filter { it in tasksByCategory } +
                        tasksByCategory.keys.filter { it !in categoryNames }
                    orderedCategoryNames.forEach { categoryName ->
                        val categoryTasks = tasksByCategory[categoryName] ?: return@forEach
                        val displayName = when (categoryName) {
                            "other", "" -> "默认"
                            else -> categoryName
                        }
                        val cancellableIds = categoryTasks.filter { it.isCancellableByParent() }.map { it.id }
                        CalendarCategoryHeader(
                            name = displayName,
                            pendingCount = cancellableIds.size,
                            onDeletePending = {
                                onDeleteCategoryTasks(
                                    "$childName「$displayName」分类",
                                    cancellableIds
                                )
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        categoryTasks.forEach { task ->
                            CalendarTaskRow(
                                task = task,
                                onEdit = { onEditTask(task.id) },
                                onDelete = { onDeleteTask(task.id) }
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                    if (childIndex < orderedChildIds.lastIndex) Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

/** 分类只是视觉分隔；不提供展开或收起，右侧只删除当前选中日期的未完成任务。 */
@Composable
private fun CalendarCategoryHeader(
    name: String,
    pendingCount: Int,
    onDeletePending: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        TextButton(onClick = onDeletePending, enabled = pendingCount > 0) {
            Text(
                "删除未完成${if (pendingCount > 0) "($pendingCount)" else ""}",
                fontSize = 12.sp,
                color = if (pendingCount > 0) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MonthHeader(yearMonth: YearMonth, onPrev: () -> Unit, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrev) { Text("◀", fontSize = 18.sp) }
        Text("${yearMonth.year}年 ${yearMonth.monthValue}月", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        IconButton(onClick = onNext) { Text("▶", fontSize = 18.sp) }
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
private fun RowScope.DayCell(day: Int, isToday: Boolean, isSelected: Boolean, density: Density, allCompleted: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val bgColor = when {
        isSelected -> ParentColors.WarmAmber
        isToday -> ParentColors.WarmSurface
        else -> MaterialTheme.colorScheme.surface
    }
    val textColor = when {
        isSelected -> Color.White
        isToday -> ParentColors.StarText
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
            .clickable(onClick = onClick),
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

@Composable
private fun CalendarTaskRow(task: TaskUiItem, onEdit: () -> Unit, onDelete: () -> Unit) {
    val canCancel = task.status == "PENDING" && runCatching {
        LocalDate.parse(task.dueDate) >= LocalDate.now(ZoneId.of("Asia/Shanghai"))
    }.getOrDefault(false)
    val (statusText, statusTextColor, statusBgColor) = when (task.status) {
        "DONE" -> Triple("已完成", ParentColors.OnSuccess, ParentColors.SuccessSurface)
        "VERIFIED" -> Triple("已通过", ParentColors.OnSuccess, ParentColors.SuccessSurface)
        "EXPIRED" -> Triple("已过期", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
        "REJECTED" -> Triple("已驳回", MaterialTheme.colorScheme.error, Color(0xFFFEF2F2))
        else -> Triple("待完成", ParentColors.Pending, ParentColors.PendingSurface)
    }

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ParentColors.CardBorder),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = RoundedCornerShape(999.dp), color = statusBgColor) {
                        Text(statusText, fontSize = 10.sp, color = statusTextColor, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Edit, contentDescription = "编辑", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                    }
                    if (canCancel) {
                        IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f), modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
            if (task.description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text("当天描述：${task.description}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(6.dp), color = ParentColors.StarSurface) {
                    Text("+${task.rewardPoints} ⭐", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ParentColors.StarText, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                if (task.dueTime != null) { Text("🕐 ${task.dueTime}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (task.childName.isNotEmpty()) { Text(task.childName, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
