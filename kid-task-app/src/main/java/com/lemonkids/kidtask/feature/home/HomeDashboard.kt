package com.lemonkids.kidtask.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lemonkids.kidtask.feature.pomodoro.PomodoroActions
import com.lemonkids.kidtask.feature.pomodoro.PomodoroSidePanel
import com.lemonkids.kidtask.feature.pomodoro.PomodoroUiState
import com.lemonkids.kidtask.ui.components.HomeTaskCard
import com.lemonkids.kidtask.ui.components.TaskUiItem
import com.lemonkids.kidtask.ui.components.assignTaskCategoryAppearances
import com.lemonkids.kidtask.ui.components.stableTaskCategoryAppearance
import com.lemonkids.kidtask.ui.theme.FreshMint
import com.lemonkids.kidtask.ui.theme.KidTaskTheme
import com.lemonkids.kidtask.ui.theme.Lemon
import com.lemonkids.kidtask.ui.theme.LemonBorder
import com.lemonkids.kidtask.ui.theme.SlateInk
import com.lemonkids.kidtask.ui.theme.SlateMuted
import com.lemonkids.kidtask.ui.theme.Strawberry
import com.lemonkids.kidtask.ui.theme.StrawberrySoft

@Composable
fun HomeDashboard(
    state: HomeUiState,
    playingTaskId: String?,
    pomodoro: PomodoroUiState,
    pomodoroActions: PomodoroActions = PomodoroActions(),
    onSpeak: (TaskUiItem) -> Unit,
    onMarkDone: (String) -> Unit,
    onUndo: (String) -> Unit,
    onActionFx: (taskId: String, completing: Boolean, centerInRoot: Offset) -> Unit = { _, _, _ -> },
    onPomodoroCelebrate: (Offset) -> Unit = {},
    onRetryCategories: () -> Unit = {}
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        val pomoWidth = if (maxWidth >= 900.dp) 186.dp else 156.dp

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 左侧：2×5 统一任务网格区
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.isInitialDataReady || (state.isLoading && state.todayTasks.isEmpty())) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Lemon)
                    }
                } else {
                    if (state.categoriesLoadFailed) {
                        CategoriesLoadFailedBanner(onRetry = onRetryCategories)
                    }

                    val layout = buildHomeTaskLayout(state.todayTasks, state.categories.map { it.name }, null)
                    val orderedTasks = layout.pending + layout.completed
                    val totalEarnedPoints = state.todayTasks.sumOf { it.rewardPoints }

                    AnimatedVisibility(
                        visible = state.allTasksDoneToday && state.todayTasks.isNotEmpty(),
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        AllDoneCelebrationStrip(totalEarnedPoints = totalEarnedPoints)
                    }

                    if (orderedTasks.isEmpty()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            EmptyHomeTasks()
                        }
                    } else {
                        val categoryIds = state.categories.associate { it.name to it.id }
                        val categoryAppearances = assignTaskCategoryAppearances(state.todayTasks.map { task ->
                            task.sourceCategoryId ?: categoryIds[task.category] ?: task.category
                        })

                        BoxWithConstraints(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            val verticalGap = 8.dp
                            val fitsOneScreen = orderedTasks.size <= 10
                            val cardHeight = if (fitsOneScreen) {
                                ((maxHeight - verticalGap * 4) / 5f).coerceIn(68.dp, 124.dp)
                            } else {
                                80.dp
                            }

                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(verticalGap),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                userScrollEnabled = !fitsOneScreen || maxHeight < 372.dp
                            ) {
                                items(
                                    items = orderedTasks,
                                    key = { it.id }
                                ) { task ->
                                    val visualKey = task.sourceCategoryId ?: categoryIds[task.category] ?: task.category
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
                                        actionsEnabled = task.id !in state.syncingTaskIds,
                                        onActionFx = onActionFx,
                                        minHeight = cardHeight,
                                        modifier = Modifier.animateItem(
                                            placementSpec = spring(
                                                stiffness = Spring.StiffnessMediumLow,
                                                dampingRatio = Spring.DampingRatioNoBouncy
                                            )
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 右侧：常驻精简番茄钟区
            PomodoroSidePanel(
                state = pomodoro,
                onStartFocus = pomodoroActions.onStartFocus,
                onStartBreak = pomodoroActions.onStartBreak,
                onPauseResume = pomodoroActions.onPauseResume,
                onReset = pomodoroActions.onReset,
                onStopAlert = pomodoroActions.onStopAlert,
                onApplySettings = pomodoroActions.onApplySettings,
                onCelebrateCenter = onPomodoroCelebrate,
                modifier = Modifier.width(pomoWidth)
            )
        }
    }
}

@Composable
private fun AllDoneCelebrationStrip(totalEarnedPoints: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFF86EFAC))
    ) {
        Row(
            modifier = Modifier
                .background(Brush.horizontalGradient(listOf(Color(0xFFDCFCE7), Color(0xFFFEF9C3))))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "🎉 太棒了！今天的任务已经全部完成啦！",
                color = Color(0xFF14532D),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = buildAnnotatedString {
                    append("今日共收获 ⭐ ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Black)) {
                        append("$totalEarnedPoints")
                    }
                    append(" 积分")
                },
                color = Color(0xFF14532D),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** 分类读取失败只影响分组展示，不能挡住任务操作，因此放在内容顶部并提供重试入口。 */
@Composable
private fun CategoriesLoadFailedBanner(onRetry: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = StrawberrySoft,
        border = BorderStroke(1.dp, Strawberry)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "分类暂时无法加载，任务仍可正常使用",
                modifier = Modifier.weight(1f),
                color = SlateInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "重试",
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onRetry)
                    .semantics { contentDescription = "重新加载任务分类" }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                color = Strawberry,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun EmptyHomeTasks() {
    Surface(shape = RoundedCornerShape(24.dp), color = Color.White, border = BorderStroke(1.dp, LemonBorder)) {
        Column(modifier = Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = FreshMint, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(10.dp))
            Text("今天还没有任务～", color = SlateInk, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text("新任务出现时会自动显示在这里", color = SlateMuted, fontSize = 13.sp)
        }
    }
}

@Preview(name = "今日任务 · 横屏平板", widthDp = 1024, heightDp = 640, showBackground = true)
@Composable
private fun HomeDashboardTabletPreview() {
    val previewTasks = listOf(
        TaskUiItem("1", "朗读语文课文", "朗读《小蝌蚪找妈妈》两遍，注意标点停顿和感情起伏，声音要洪亮不漏字", "PENDING", "语文", dueTime = "18:00", rewardPoints = 10, penaltyPoints = 0),
        TaskUiItem("2", "口算练习 2 页", "完成第 18-19 页 100 以内进位加法，做完自己检查一遍再找爸爸批改", "PENDING", "数学", dueTime = null, rewardPoints = 15, penaltyPoints = 0),
        TaskUiItem("3", "整理书包和文具", "削好铅笔放进笔袋", "DONE", "习惯", dueTime = null, rewardPoints = 5, penaltyPoints = 0)
    )
    KidTaskTheme {
        HomeDashboard(
            state = HomeUiState(todayTasks = previewTasks, points = 128, isInitialDataReady = true),
            playingTaskId = null,
            pomodoro = PomodoroUiState().let { it.copy(countsByDate = mapOf(it.todayDate to 2)) },
            onSpeak = {},
            onMarkDone = {},
            onUndo = {}
        )
    }
}
