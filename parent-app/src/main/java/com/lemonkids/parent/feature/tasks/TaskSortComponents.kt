package com.lemonkids.parent.feature.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.lemonkids.parent.ui.theme.ParentColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 首页与日历共用的任务列表拖拽排序控制器。 */
@Stable
class TaskDragSortController(
    private val lazyListState: LazyListState,
    private val coroutineScope: CoroutineScope,
    private val spacingPx: Int,
    private val edgeZonePx: Float,
    private val maxEdgeScrollPx: Float,
    private val defaultItemHeightPx: Int,
    private val onMoveTask: (childId: String, fromIndex: Int, toIndex: Int) -> Unit
) {
    internal var currentIsSortMode by mutableStateOf(false)
    internal var currentIsSubmittingSort by mutableStateOf(false)
    internal var currentDraftIdsByChild by mutableStateOf<Map<String, List<String>>>(emptyMap())

    var draggingChildId by mutableStateOf<String?>(null)
        private set
    var draggingTaskId by mutableStateOf<String?>(null)
        private set
    var dragOffsetY by mutableFloatStateOf(0f)
        private set

    fun clearDragState() {
        draggingChildId = null
        draggingTaskId = null
        dragOffsetY = 0f
    }

    internal fun trySwapDraggedItem() {
        val childId = draggingChildId ?: return
        val taskId = draggingTaskId ?: return
        if (!currentIsSortMode || currentIsSubmittingSort) return
        val draftIds = currentDraftIdsByChild[childId] ?: return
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

        onMoveTask(childId, currentIndex, swap.newIndex)
        dragOffsetY += swap.offsetDelta

        if (needsPinAnchor) {
            coroutineScope.launch {
                lazyListState.scrollToItem(anchorIndex, anchorOffset)
            }
        }
    }

    fun isDragging(taskId: String): Boolean = currentIsSortMode && draggingTaskId == taskId

    fun itemModifier(taskId: String, horizontalPadding: Dp = 0.dp): Modifier {
        val active = isDragging(taskId)
        return Modifier
            .padding(horizontal = horizontalPadding)
            .zIndex(if (active) 1f else 0f)
            .graphicsLayer {
                translationY = if (active) dragOffsetY else 0f
            }
    }

    fun dragHandleModifier(childId: String, taskId: String, childTaskCount: Int): Modifier {
        val canDragItem = currentIsSortMode && !currentIsSubmittingSort && childTaskCount >= 2
        if (!canDragItem) return Modifier
        return Modifier.pointerInput(currentIsSortMode, currentIsSubmittingSort, childId, taskId) {
            detectDragGestures(
                onDragStart = {
                    draggingChildId = childId
                    draggingTaskId = taskId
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
    }

    internal suspend fun runEdgeScrollLoop(activeTaskId: String) {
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
}

@Composable
fun rememberTaskDragSortController(
    lazyListState: LazyListState,
    isSortMode: Boolean,
    isSubmittingSort: Boolean,
    sortDraftIdsByChild: Map<String, List<String>>,
    onMoveTask: (childId: String, fromIndex: Int, toIndex: Int) -> Unit,
    spacingDp: Dp = 8.dp
): TaskDragSortController {
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val spacingPx = remember(density, spacingDp) { with(density) { spacingDp.roundToPx() } }
    val edgeZonePx = remember(density) { with(density) { 72.dp.toPx() } }
    val maxEdgeScrollPx = remember(density) { with(density) { 18.dp.toPx() } }
    val defaultItemHeightPx = remember(density) { with(density) { 92.dp.roundToPx() } }

    val controller = remember(lazyListState, coroutineScope, spacingPx, edgeZonePx, maxEdgeScrollPx, defaultItemHeightPx) {
        TaskDragSortController(
            lazyListState = lazyListState,
            coroutineScope = coroutineScope,
            spacingPx = spacingPx,
            edgeZonePx = edgeZonePx,
            maxEdgeScrollPx = maxEdgeScrollPx,
            defaultItemHeightPx = defaultItemHeightPx,
            onMoveTask = onMoveTask
        )
    }
    controller.currentIsSortMode = isSortMode
    controller.currentIsSubmittingSort = isSubmittingSort
    controller.currentDraftIdsByChild = sortDraftIdsByChild

    LaunchedEffect(isSortMode, isSubmittingSort) {
        if (!isSortMode || isSubmittingSort) {
            controller.clearDragState()
        }
    }

    LaunchedEffect(controller.draggingTaskId) {
        val activeTaskId = controller.draggingTaskId ?: return@LaunchedEffect
        controller.runEdgeScrollLoop(activeTaskId)
    }

    return controller
}

@Composable
fun SortEntryButton(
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
fun SortErrorBanner(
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
fun SortActionBar(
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
