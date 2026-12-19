package com.lemonkids.kidtask.feature.calendar

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lemonkids.kidtask.di.KidTtsEntryPoint
import com.lemonkids.kidtask.feature.home.HomeFxController
import com.lemonkids.kidtask.feature.home.rememberHomeFxController
import com.lemonkids.kidtask.ui.components.HomeTaskCard
import com.lemonkids.kidtask.ui.components.TaskUiItem
import com.lemonkids.kidtask.ui.components.assignTaskCategoryAppearances
import com.lemonkids.kidtask.ui.components.stableTaskCategoryAppearance
import com.lemonkids.kidtask.ui.theme.Canvas
import com.lemonkids.kidtask.ui.theme.FreshMint
import com.lemonkids.kidtask.ui.theme.Lemon
import com.lemonkids.kidtask.ui.theme.SlateInk
import com.lemonkids.kidtask.ui.theme.SlateMuted
import com.lemonkids.kidtask.ui.theme.Strawberry
import dagger.hilt.android.EntryPointAccessors
import java.time.LocalDate
import java.time.YearMonth

private val WeekLabels = listOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
private val CalendarTile = Color(0xFFEDF4FF)
private val CalendarBorder = Color(0xFFE7EDF6)

@Composable
fun CalendarScreen(
    viewModel: CalendarViewModel = hiltViewModel(),
    fxController: HomeFxController = rememberHomeFxController(),
    onPointsImpact: () -> Unit = {},
    onPointsDrop: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val ttsManager = remember {
        EntryPointAccessors.fromApplication(appContext, KidTtsEntryPoint::class.java).ttsManager()
    }
    val playingTaskId by ttsManager.speakingTaskId.collectAsStateWithLifecycle()

    val selectedTasks = sortCalendarTasks(uiState.tasksByDate[uiState.selectedDate].orEmpty())
    val categoryAppearances = assignTaskCategoryAppearances(selectedTasks.map { task ->
        task.sourceCategoryId ?: task.category
    })
    val onActionFx: (String, Boolean, Offset) -> Unit = { _, completing, centerInRoot ->
        val pillCenter = fxController.pointsPillCenterInRoot
        if (completing) {
            fxController.spawnConfettiBurst(centerInRoot, count = 16)
            if (pillCenter != Offset.Zero) {
                fxController.spawnFlyStar(
                    startInRoot = centerInRoot,
                    endInRoot = pillCenter,
                    isReverse = false,
                    onArrive = onPointsImpact
                )
            } else {
                onPointsImpact()
            }
        } else {
            fxController.spawnUndoSparkles(centerInRoot)
            onPointsDrop()
            if (pillCenter != Offset.Zero) {
                fxController.spawnFlyStar(
                    startInRoot = pillCenter,
                    endInRoot = centerInRoot,
                    isReverse = true
                )
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Canvas) {
        Box(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 780.dp
                if (wide) {
                    Column(
                        Modifier.fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CalendarHeader(uiState.year, uiState.month, viewModel::shiftMonth, viewModel::goToToday)
                        Row(
                            Modifier.weight(1f).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Column(
                                Modifier.weight(7f)
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                CalendarMonthPanel(uiState, today, viewModel::selectDate)
                            }
                            Box(
                                Modifier.weight(5f)
                                    .fillMaxHeight()
                            ) {
                                if (selectedTasks.isEmpty()) {
                                    EmptyCalendarTasks()
                                } else {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.spacedBy(9.dp),
                                        contentPadding = PaddingValues(bottom = 12.dp)
                                    ) {
                                        calendarTaskItems(
                                            tasks = selectedTasks,
                                            categoryAppearances = categoryAppearances,
                                            playingTaskId = playingTaskId,
                                            syncingTaskIds = uiState.syncingTaskIds,
                                            onSpeak = { task -> ttsManager.speak(task.id, task.title, task.description) },
                                            onMarkDone = viewModel::markTaskDone,
                                            onUndo = viewModel::markTaskUndo,
                                            onActionFx = onActionFx
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "calendar_header") {
                            CalendarHeader(uiState.year, uiState.month, viewModel::shiftMonth, viewModel::goToToday)
                        }
                        item(key = "calendar_month") {
                            CalendarMonthPanel(uiState, today, viewModel::selectDate)
                        }
                        if (selectedTasks.isEmpty()) {
                            item(key = "calendar_empty") {
                                EmptyCalendarTasks()
                            }
                        } else {
                            calendarTaskItems(
                                tasks = selectedTasks,
                                categoryAppearances = categoryAppearances,
                                playingTaskId = playingTaskId,
                                syncingTaskIds = uiState.syncingTaskIds,
                                onSpeak = { task -> ttsManager.speak(task.id, task.title, task.description) },
                                onMarkDone = viewModel::markTaskDone,
                                onUndo = viewModel::markTaskUndo,
                                onActionFx = onActionFx
                            )
                        }
                    }
                }
            }
            uiState.actionError?.let { error ->
                AlertDialog(
                    onDismissRequest = viewModel::dismissActionError,
                    title = { Text("操作失败") },
                    text = { Text(error) },
                    confirmButton = { TextButton(onClick = viewModel::dismissActionError) { Text("知道了") } }
                )
            }
            if (uiState.isLoading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Lemon, modifier = Modifier.size(40.dp))
                }
            }
        }
    }
}

@Composable
private fun CalendarHeader(year: Int, month: Int, onShift: (Int) -> Unit, onToday: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = Color.White,
        border = BorderStroke(1.dp, CalendarBorder), shadowElevation = 2.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(14.dp)) {
            val narrow = maxWidth < 690.dp
            if (narrow) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MonthNavigation(year, month, onShift, onToday)
                    StatusLegend()
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    MonthNavigation(year, month, onShift, onToday)
                    StatusLegend()
                }
            }
        }
    }
}

@Composable
private fun MonthNavigation(year: Int, month: Int, onShift: (Int) -> Unit, onToday: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MonthButton("上个月", Icons.Filled.ChevronLeft) { onShift(-1) }
        Surface(shape = CircleShape, color = CalendarTile) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.DateRange, contentDescription = null, tint = SlateInk, modifier = Modifier.size(17.dp))
                Text("${year} 年 ${month} 月", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = SlateInk)
            }
        }
        MonthButton("下个月", Icons.Filled.ChevronRight) { onShift(1) }
        Surface(shape = CircleShape, color = Lemon, modifier = Modifier.clickable(role = Role.Button, onClick = onToday)) {
            Text("回到今天", Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                color = SlateInk, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

@Composable
private fun MonthButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Surface(shape = CircleShape, color = CalendarTile,
        modifier = Modifier.size(38.dp).clickable(role = Role.Button, onClick = onClick)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = SlateInk, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun StatusLegend() {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendPill(FreshMint, "已全部达成")
        LegendPill(Lemon, "部分打卡")
        LegendPill(Color(0xFFCBD5E1), "未来 / 休息")
    }
}

@Composable
private fun LegendPill(color: Color, label: String) {
    Surface(shape = CircleShape, color = CalendarTile) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Text(label, fontSize = 10.sp, color = SlateMuted, maxLines = 1)
        }
    }
}

@Composable
private fun CalendarMonthPanel(state: CalendarUiState, today: LocalDate, onSelect: (String) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = Color.White,
        border = BorderStroke(1.dp, CalendarBorder), shadowElevation = 2.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                WeekLabels.forEachIndexed { index, label ->
                    Text(label, Modifier.weight(1f), textAlign = TextAlign.Center,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = if (index == 0 || index == 6) Strawberry else SlateInk)
                }
            }
            val month = YearMonth.of(state.year, state.month)
            val offset = month.atDay(1).dayOfWeek.value % 7
            val first = month.atDay(1).minusDays(offset.toLong())
            val count = ((offset + month.lengthOfMonth() + 6) / 7) * 7
            (0 until count).map { first.plusDays(it.toLong()) }.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    week.forEach { date ->
                        val inMonth = YearMonth.from(date) == month
                        val summary = dayTaskSummary(state.tasksByDate[date.toString()].orEmpty())
                        DayCell(date, summary, today, date.toString() == state.selectedDate, inMonth,
                            state.pomodoroCountsByDate[date.toString()], Modifier.weight(1f)) { onSelect(date.toString()) }
                    }
                }
            }
            Surface(shape = RoundedCornerShape(14.dp), color = CalendarTile, modifier = Modifier.fillMaxWidth()) {
                Text("点击日期查看真实任务记录和未来安排", Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    fontSize = 11.sp, color = SlateMuted)
            }
        }
    }
}

@Composable
private fun DayCell(date: LocalDate, summary: DayTaskSummary, today: LocalDate, isSelected: Boolean,
    inMonth: Boolean, pomodoroCount: Int?, modifier: Modifier, onClick: () -> Unit) {
    val status = dayDisplayStatus(date, today, summary)
    val dotColor = when (status) {
        DayTaskStatus.COMPLETE -> FreshMint
        DayTaskStatus.PENDING -> Lemon
        DayTaskStatus.EMPTY -> Color(0xFFCBD5E1)
    }
    val label = when (status) {
        DayTaskStatus.COMPLETE -> "已全部达成"
        DayTaskStatus.PENDING -> "部分打卡"
        DayTaskStatus.EMPTY -> "未来或休息"
    }
    val stars = if (summary.completed > 0) "+${summary.earnedStars}⭐" else "--"
    val tomatoLabel = pomodoroCount?.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() }
    val base = modifier.height(72.dp).clip(RoundedCornerShape(13.dp))
        .background(if (isSelected) Lemon else CalendarTile)
        .then(if (isSelected) Modifier.border(1.dp, Color(0xFFEAB308), RoundedCornerShape(13.dp)) else Modifier)
        .semantics { contentDescription = "${date.monthValue}月${date.dayOfMonth}日，$label，得星${if (summary.completed > 0) summary.earnedStars else 0}，${if (pomodoroCount != null && pomodoroCount > 0) "番茄$pomodoroCount 个，" else ""}${if (date == today) "今天，" else ""}${if (isSelected) "已选中" else "未选中"}" }
    Column(
        modifier = if (inMonth) base.clickable(role = Role.Button, onClick = onClick).padding(7.dp)
            else base.padding(7.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top) {
            Text("${date.dayOfMonth}", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
                color = if (!inMonth) SlateMuted.copy(alpha = 0.45f) else if (date == today && !isSelected) Strawberry else SlateInk)
            if (inMonth) Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        }
        if (inMonth) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween) {
            if (tomatoLabel != null) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("🍅", fontSize = 9.sp)
                    Text(tomatoLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        color = if (isSelected) SlateInk else Strawberry, maxLines = 1)
                }
            } else {
                Spacer(Modifier.width(1.dp))
            }
            Text(stars, textAlign = TextAlign.End, fontSize = 10.sp,
                fontWeight = FontWeight.Bold, color = if (isSelected) SlateInk else SlateMuted,
                maxLines = 1)
        }
    }
}

@Composable
private fun EmptyCalendarTasks() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = CalendarTile
    ) {
        Text(
            text = "这一天没有任务，好好玩耍吧！",
            modifier = Modifier.padding(20.dp),
            color = SlateMuted,
            textAlign = TextAlign.Center
        )
    }
}

private fun LazyListScope.calendarTaskItems(
    tasks: List<TaskUiItem>,
    categoryAppearances: Map<String, Pair<Color, String>>,
    playingTaskId: String?,
    syncingTaskIds: Set<String>,
    onSpeak: (TaskUiItem) -> Unit,
    onMarkDone: (String) -> Unit,
    onUndo: (String) -> Unit,
    onActionFx: (String, Boolean, Offset) -> Unit
) {
    items(
        items = tasks,
        key = { it.id }
    ) { task ->
        val visualKey = task.sourceCategoryId ?: task.category
        val (categoryColor, _) = categoryAppearances[visualKey]
            ?: stableTaskCategoryAppearance(visualKey)
        val isDone = task.status == "DONE" || task.status == "VERIFIED"
        val isExpired = task.status == "EXPIRED" || task.status == "REJECTED"

        HomeTaskCard(
            task = task,
            isPlaying = playingTaskId == task.id,
            categoryColor = categoryColor,
            isDone = isDone,
            isExpired = isExpired,
            onSpeak = { onSpeak(task) },
            onMarkDone = onMarkDone,
            onUndo = onUndo,
            actionsEnabled = task.id !in syncingTaskIds,
            onActionFx = onActionFx,
            minHeight = 80.dp,
            modifier = Modifier.animateItem(
                placementSpec = spring(
                    stiffness = Spring.StiffnessMediumLow,
                    dampingRatio = Spring.DampingRatioLowBouncy
                )
            )
        )
    }
}
