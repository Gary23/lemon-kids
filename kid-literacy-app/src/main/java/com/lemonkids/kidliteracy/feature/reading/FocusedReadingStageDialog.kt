package com.lemonkids.kidliteracy.feature.reading

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.lemonkids.kidliteracy.R
import com.lemonkids.kidliteracy.ui.components.CarrotRecorderPenIcon
import com.lemonkids.kidliteracy.ui.components.LocalGardenLayoutScale
import com.lemonkids.kidliteracy.ui.components.ZootopiaPawWatermark
import com.lemonkids.kidliteracy.ui.components.ZpdBadgeRail
import com.lemonkids.kidliteracy.ui.components.ZpdPoliceBadgeIcon
import com.lemonkids.kidliteracy.ui.theme.Background
import com.lemonkids.kidliteracy.ui.theme.Coral
import com.lemonkids.kidliteracy.ui.theme.CoralLight
import com.lemonkids.kidliteracy.ui.theme.EvaluationErrorRed
import com.lemonkids.kidliteracy.ui.theme.Ink
import com.lemonkids.kidliteracy.ui.theme.Leaf
import com.lemonkids.kidliteracy.ui.theme.LeafLight
import com.lemonkids.kidliteracy.ui.theme.Sky
import com.lemonkids.kidliteracy.ui.theme.SkyLight
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

private enum class FocusedStagePhase {
    READY,
    RECORDING,
    EVALUATING,
    STAR_CELEBRATE,
    ROUND_COMPLETE,
    NEUTRAL_RETRY,
    WRONG_RETRY,
    ALL_DONE
}

private data class ConfettiParticle(
    val angleRad: Double,
    val speed: Float,
    val radius: Float,
    val color: Color
)

/**
 * 弹窗模式包装器（兼容保留）。
 */
@Composable
internal fun FocusedReadingStageDialog(
    characterWord: String,
    items: List<ReadingStageItem>,
    onDismiss: () -> Unit,
    onPointRead: (ReadingTarget, Char, Int) -> Unit,
    onStopPlayback: () -> Unit,
    onCorrectReadings: (ReadingTarget, Int) -> Int,
    onParentPass: suspend () -> Result<Unit>
) {
    Dialog(
        onDismissRequest = {
            onStopPlayback()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            FocusedReadingStagePanel(
                characterWord = characterWord,
                items = items,
                embedded = false,
                onDismiss = onDismiss,
                onPointRead = onPointRead,
                onStopPlayback = onStopPlayback,
                onCorrectReadings = onCorrectReadings,
                onParentPass = onParentPass,
                modifier = Modifier
                    .widthIn(max = 600.dp * LocalGardenLayoutScale.current)
                    .fillMaxWidth()
            )
        }
    }
}

/**
 * 疯狂动物城主题单层闯关式朗读舞台（适配千问音频评测，支持页面内嵌与弹窗双模式）：
 * - 左右分栏「今日认字」右侧直接内嵌，按 主字 → 词1 → 词2 → … → 句 顺序闯关；
 * - 顶栏单行展示大号步骤胶囊与 ZPD 黄金警徽（点亮时播放旋转弹跳与金色光环动画）；
 * - 焦点大字卡下方配放大 1.5 倍的 3D 朱迪&尼克 + 伴读气泡 + 朱迪胡萝卜录音笔/声波区；
 * - 顶部字/词/句胶囊与底部「下一项 →」随时可自由切换；一字完成自动切换下个字时自动开麦监听；
 * - 最后一关完成时若有未满星项，弹出二次确认支持“回去重读”或“确认通过”。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FocusedReadingStagePanel(
    characterWord: String,
    items: List<ReadingStageItem>,
    embedded: Boolean = true,
    autoStartListening: Boolean = false,
    onAutoStartConsumed: () -> Unit = {},
    onDismiss: () -> Unit = {},
    onCharacterAllDone: (() -> Unit)? = null,
    onPointRead: (ReadingTarget, Char, Int) -> Unit,
    onStopPlayback: () -> Unit,
    onCorrectReadings: (ReadingTarget, Int) -> Int,
    onParentPass: suspend () -> Result<Unit>,
    onEvaluateAudio: (suspend (ReadingTarget, ByteArray, Int) -> CloudReadingEvaluationResult)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val evaluationViewModel: ReadingEvaluationViewModel? = if (onEvaluateAudio == null) hiltViewModel() else null
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val scale = LocalGardenLayoutScale.current

    var stageState by remember(characterWord) { mutableStateOf(ReadingStageState.initial(items)) }
    // 同步外部进度更新（如跨设备同步或通过记录补满），保留本次会话内的 attempted/wrong 标记。
    LaunchedEffect(items) {
        val countMap = items.associate { it.key to it.correctReadings }
        stageState = stageState.syncExternalCounts(countMap)
    }

    var phase by remember(characterWord) { mutableStateOf(FocusedStagePhase.READY) }
    var speechDetected by remember(characterWord) { mutableStateOf(false) }
    var liveAmplitude by remember(characterWord) { mutableFloatStateOf(0f) }
    var statusMessage by remember(characterWord) { mutableStateOf("") }
    var lastLitStarIndex by remember(characterWord) { mutableIntStateOf(-1) }
    var pointReadCharIndex by remember(characterWord) { mutableStateOf<Int?>(null) }
    var isContentPressed by remember(characterWord) { mutableStateOf(false) }
    var showIssueConfirm by remember(characterWord) { mutableStateOf(false) }
    var isSubmittingPass by remember(characterWord) { mutableStateOf(false) }
    var passErrorMessage by remember(characterWord) { mutableStateOf<String?>(null) }
    var confettiTrigger by remember(characterWord) { mutableIntStateOf(0) }

    val audioCapture = remember(characterWord) { AudioCaptureController() }
    var attemptId by remember(characterWord) { mutableIntStateOf(0) }
    var transitionJob by remember(characterWord) { mutableStateOf<Job?>(null) }
    var pendingAutoStartAfterPermission by remember(characterWord) { mutableStateOf(false) }

    // 动效状态
    val dialogEnterScale = remember { Animatable(0.92f) }
    val dialogEnterAlpha = remember { Animatable(0f) }
    val cardSlideX = remember { Animatable(0f) }
    val cardPulseScale = remember { Animatable(1f) }
    val cardShakeX = remember { Animatable(0f) }

    LaunchedEffect(characterWord) {
        launch { dialogEnterScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)) }
        launch { dialogEnterAlpha.animateTo(1f, tween(220)) }
    }

    fun cancelActiveWork() {
        attemptId++
        transitionJob?.cancel()
        transitionJob = null
        audioCapture.cancel()
        liveAmplitude = 0f
        speechDetected = false
    }

    DisposableEffect(characterWord) {
        onDispose { cancelActiveWork() }
    }

    fun triggerCardSlideIn() {
        scope.launch {
            cardSlideX.snapTo(42f)
            cardSlideX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium))
        }
    }

    fun triggerCardPulse() {
        scope.launch {
            cardPulseScale.snapTo(1f)
            cardPulseScale.animateTo(1.07f, tween(150, easing = FastOutSlowInEasing))
            cardPulseScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
        }
    }

    fun triggerCardShake() {
        scope.launch {
            cardShakeX.snapTo(0f)
            for (offset in listOf(-12f, 12f, -7f, 6f, 0f)) {
                cardShakeX.animateTo(offset, tween(64))
            }
        }
    }

    lateinit var startRecordingForCurrent: (skipLeadInTapNoise: Boolean) -> Unit

    fun finishCaptureAndEvaluate(expectedAttemptId: Int, manualStop: Boolean, autoStopReason: AutoStopReason?) {
        if (expectedAttemptId != attemptId || phase != FocusedStagePhase.RECORDING) return
        val item = stageState.currentItem
        phase = FocusedStagePhase.EVALUATING
        liveAmplitude = 0f
        statusMessage = "正在听写判断…"

        transitionJob?.cancel()
        transitionJob = scope.launch {
            val trimmed = audioCapture.stopAndTrim(tailDelayMs = 0L, manualStop = manualStop)
            if (expectedAttemptId != attemptId) return@launch
            Log.i(
                "ReadingEvaluation",
                "stage capture targetType=${item.target.targetType} target=${item.target.displayText} " +
                    "manualStop=$manualStop autoReason=${autoStopReason ?: "-"} valid=${trimmed.isValidSpeech} " +
                    "durMs=${trimmed.durationMs}->${trimmed.trimmedDurationMs} peakDbfs=${"%.2f".format(trimmed.peakDbfs)}"
            )
            if (autoStopReason == AutoStopReason.NO_SPEECH_TIMEOUT || !trimmed.isValidSpeech) {
                phase = FocusedStagePhase.NEUTRAL_RETRY
                statusMessage = "没听到声音，大声读一遍吧"
                return@launch
            }

            val result = onEvaluateAudio?.invoke(
                item.target,
                trimmed.wavBytes,
                trimmed.trimmedDurationMs
            ) ?: evaluationViewModel!!.evaluateReadingAudio(
                target = item.target,
                wavBytes = trimmed.wavBytes,
                audioDurationMs = trimmed.trimmedDurationMs
            )
            if (expectedAttemptId != attemptId) return@launch

            when (result.decision) {
                CloudReadingDecision.PASS -> {
                    val updatedCount = onCorrectReadings(item.target, 1)
                    stageState = stageState.recordPass(updatedCount)
                    val refreshed = stageState.currentItem
                    lastLitStarIndex = (refreshed.correctReadings - 1).coerceAtLeast(0)

                    if (!refreshed.isCompleted) {
                        // 单字未满星：两段式视觉节拍防抢读（亮星庆祝停麦 1050ms → 大字轻弹脉冲自动开麦）
                        phase = FocusedStagePhase.STAR_CELEBRATE
                        statusMessage = "真棒！点亮第 ${refreshed.correctReadings} 颗星 ✨"
                        delay(1_050L)
                        if (expectedAttemptId != attemptId) return@launch
                        lastLitStarIndex = -1
                        triggerCardPulse()
                        startRecordingForCurrent(false)
                    } else {
                        // 本关满星！播放礼花
                        phase = FocusedStagePhase.ROUND_COMPLETE
                        confettiTrigger++
                        if (!stageState.isLast) {
                            statusMessage = "太棒啦！马上进入下一关 →"
                            delay(1_150L)
                            if (expectedAttemptId != attemptId) return@launch
                            lastLitStarIndex = -1
                            pointReadCharIndex = null
                            stageState = stageState.goNext()
                            triggerCardSlideIn()
                            if (stageState.currentItem.isCompleted) {
                                phase = FocusedStagePhase.READY
                                statusMessage = ""
                            } else {
                                startRecordingForCurrent(false)
                            }
                        } else if (stageState.allCompleted) {
                            statusMessage = "太棒啦！全部读完啦 🎉"
                            delay(1_150L)
                            if (expectedAttemptId != attemptId) return@launch
                            phase = FocusedStagePhase.ALL_DONE
                            confettiTrigger++
                            statusMessage = "太棒啦！「$characterWord」黄金警徽全部点亮！"
                            delay(1_250L)
                            if (expectedAttemptId != attemptId) return@launch
                            cancelActiveWork()
                            if (embedded) {
                                onCharacterAllDone?.invoke()
                            } else {
                                onDismiss()
                            }
                        } else {
                            statusMessage = "这一关满星啦！点击「完成」结算吧"
                        }
                    }
                }
                CloudReadingDecision.FAIL_RETRY_FULL,
                CloudReadingDecision.TRIGGER_WORD_RECHECK -> {
                    stageState = stageState.recordWrong(result.wrongCharacterIndexes)
                    phase = FocusedStagePhase.WRONG_RETRY
                    statusMessage = "有字没读准，长按汉字听读音，或先切下一项"
                    triggerCardShake()
                }
                CloudReadingDecision.RETRY_NEUTRAL -> {
                    phase = FocusedStagePhase.NEUTRAL_RETRY
                    statusMessage = result.userMessage.ifBlank { "网络有点慢，再读一遍吧" }
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && pendingAutoStartAfterPermission) {
            pendingAutoStartAfterPermission = false
            startRecordingForCurrent(true)
        } else if (!granted) {
            pendingAutoStartAfterPermission = false
            phase = FocusedStagePhase.NEUTRAL_RETRY
            statusMessage = "需要麦克风权限才能开始朗读"
        }
    }

    startRecordingForCurrent = { skipLeadInTapNoise ->
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingAutoStartAfterPermission = true
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            onStopPlayback()
            cancelActiveWork()
            pointReadCharIndex = null
            lastLitStarIndex = -1
            val currentAttemptId = attemptId
            val item = stageState.currentItem
            val vadConfig = AutoVadConfig.forTargetType(
                targetType = item.target.targetType,
                skipLeadInTapNoise = skipLeadInTapNoise
            )
            val started = audioCapture.start(
                vadConfig = vadConfig,
                onAmplitude = { amp ->
                    mainHandler.post {
                        if (currentAttemptId == attemptId && phase == FocusedStagePhase.RECORDING) {
                            liveAmplitude = amp
                        }
                    }
                },
                onSpeechDetected = {
                    mainHandler.post {
                        if (currentAttemptId == attemptId && phase == FocusedStagePhase.RECORDING) {
                            speechDetected = true
                            statusMessage = "正在听你读…"
                        }
                    }
                },
                onAutoStop = { reason ->
                    mainHandler.post {
                        if (currentAttemptId == attemptId && phase == FocusedStagePhase.RECORDING) {
                            finishCaptureAndEvaluate(
                                expectedAttemptId = currentAttemptId,
                                manualStop = false,
                                autoStopReason = reason
                            )
                        }
                    }
                },
                onError = { err ->
                    mainHandler.post {
                        if (currentAttemptId == attemptId) {
                            liveAmplitude = 0f
                            speechDetected = false
                            phase = FocusedStagePhase.NEUTRAL_RETRY
                            statusMessage = err
                        }
                    }
                }
            )
            if (started) {
                phase = FocusedStagePhase.RECORDING
                speechDetected = false
                statusMessage = if (item.target.targetType == "character" && item.requiredReadings > 1) {
                    val roundNum = (item.correctReadings + 1).coerceAtMost(item.requiredReadings)
                    "请读第 $roundNum 遍…"
                } else {
                    "请大声读出来…"
                }
            }
        }
    }

    LaunchedEffect(characterWord) {
        if (autoStartListening) {
            delay(260L)
            onAutoStartConsumed()
            if (!stageState.currentItem.isCompleted && phase == FocusedStagePhase.READY) {
                startRecordingForCurrent(false)
            }
        }
    }

    fun switchToIndex(targetIndex: Int) {
        if (!stageState.canJumpTo(targetIndex) || targetIndex == stageState.currentIndex) return
        onStopPlayback()
        cancelActiveWork()
        pointReadCharIndex = null
        lastLitStarIndex = -1
        stageState = stageState.jumpTo(targetIndex)
        phase = FocusedStagePhase.READY
        statusMessage = ""
        triggerCardSlideIn()
    }

    fun handlePointRead(char: Char, charIndex: Int) {
        cancelActiveWork()
        pointReadCharIndex = charIndex
        phase = FocusedStagePhase.READY
        statusMessage = "正在播放「$char」的正确读音…"
        onPointRead(stageState.currentItem.target, char, charIndex)
    }

    fun handleFinishAction() {
        onStopPlayback()
        cancelActiveWork()
        when (stageState.evaluateFinishDecision()) {
            StageFinishDecision.ALL_COMPLETED -> {
                phase = FocusedStagePhase.ALL_DONE
                confettiTrigger++
                statusMessage = "太棒啦！「$characterWord」黄金警徽全部点亮！"
                transitionJob = scope.launch {
                    delay(1_150L)
                    if (embedded) onCharacterAllDone?.invoke() else onDismiss()
                }
            }
            StageFinishDecision.NEED_CONFIRM_WITH_ISSUES -> {
                passErrorMessage = null
                showIssueConfirm = true
            }
        }
    }

    val currentItem = stageState.currentItem
    val isBusy = phase == FocusedStagePhase.EVALUATING || phase == FocusedStagePhase.STAR_CELEBRATE

    val duoFloatTransition = rememberInfiniteTransition(label = "duo-float")
    val duoFloatY by duoFloatTransition.animateFloat(
        initialValue = 0f,
        targetValue = -4f,
        animationSpec = infiniteRepeatable(tween(1_800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "duo-float-y"
    )

    Surface(
        modifier = modifier
            .graphicsLayer {
                if (!embedded) {
                    scaleX = dialogEnterScale.value
                    scaleY = dialogEnterScale.value
                    alpha = dialogEnterAlpha.value
                }
            },
        shape = RoundedCornerShape(28.dp),
        color = Color(0xFFFFFDF7).copy(alpha = if (embedded) 0.72f else 0.96f),
        border = BorderStroke(2.5.dp, Color.White.copy(alpha = 0.92f)),
        shadowElevation = if (embedded) 0.dp else 18.dp
    ) {
        Box(modifier = if (embedded) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
            ZootopiaPawWatermark(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 34.dp, end = 6.dp)
                    .size(116.dp)
            )
            Column(
                modifier = Modifier
                    .then(if (embedded) Modifier.fillMaxSize() else Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. 顶部单行：左侧大号步骤胶囊 + 右侧放大 ZPD 黄金警徽
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp * scale),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        stageState.items.forEachIndexed { index, item ->
                            val isCurrent = index == stageState.currentIndex
                            val unlocked = stageState.canJumpTo(index) && !isBusy
                            val isDone = item.isCompleted
                            val hasIssue = !isDone && item.attemptedInSession
                            val bgColor = when {
                                isCurrent && isDone -> Leaf
                                isCurrent -> Color(0xFF1E5EC9)
                                isDone -> LeafLight
                                hasIssue -> Color(0xFFFFF4E0)
                                else -> Color(0xFFF2F6FC).copy(alpha = 0.96f)
                            }
                            val borderColor = when {
                                isCurrent && isDone -> Color(0xFF1F8A2E)
                                isCurrent -> Color.White
                                isDone -> Leaf
                                hasIssue -> Color(0xFFF4A926)
                                else -> Color(0xFFD0DFF0)
                            }
                            val textColor = when {
                                isCurrent -> Color.White
                                isDone -> Color(0xFF1E842D)
                                hasIssue -> Color(0xFFB36800)
                                else -> Color(0xFF4F698D)
                            }
                            val prefix = when {
                                isDone -> "✓ "
                                hasIssue -> "! "
                                else -> ""
                            }
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable(enabled = unlocked) { switchToIndex(index) },
                                shape = RoundedCornerShape(50),
                                color = bgColor,
                                border = BorderStroke(2.dp, borderColor),
                                shadowElevation = if (isCurrent) 4.dp else 0.dp
                            ) {
                                Text(
                                    text = "$prefix${item.stepLabel}",
                                    color = textColor,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    ZpdBadgeRail(
                        correctReadings = currentItem.correctReadings,
                        requiredReadings = currentItem.requiredReadings,
                        animatedBadgeIndex = lastLitStarIndex
                    )
                    if (!embedded) {
                        Spacer(Modifier.width(6.dp))
                        IconButton(
                            onClick = {
                                onStopPlayback()
                                cancelActiveWork()
                                onDismiss()
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .background(Color(0xFFF3F6FA), CircleShape)
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color(0xFF687D9F))
                        }
                    }
                }

                // 2. 中央焦点大字卡（内嵌模式占满中段弹性高度，视觉舒展）
                val cardBg by animateColorAsState(
                    targetValue = when {
                        isContentPressed -> SkyLight.copy(alpha = 0.92f)
                        phase == FocusedStagePhase.STAR_CELEBRATE ||
                            phase == FocusedStagePhase.ROUND_COMPLETE ||
                            phase == FocusedStagePhase.ALL_DONE ||
                            (phase == FocusedStagePhase.READY && currentItem.isCompleted) -> LeafLight.copy(alpha = 0.92f)
                        phase == FocusedStagePhase.WRONG_RETRY -> CoralLight.copy(alpha = 0.92f)
                        phase == FocusedStagePhase.NEUTRAL_RETRY -> Color(0xFFFFFBF0).copy(alpha = 0.92f)
                        else -> Color(0xFFFFFDF7).copy(alpha = 0.90f)
                    },
                    animationSpec = tween(220),
                    label = "focus-card-bg"
                )
                val cardBorder by animateColorAsState(
                    targetValue = when {
                        isContentPressed -> Sky
                        phase == FocusedStagePhase.RECORDING -> Sky
                        phase == FocusedStagePhase.STAR_CELEBRATE ||
                            phase == FocusedStagePhase.ROUND_COMPLETE ||
                            phase == FocusedStagePhase.ALL_DONE -> Leaf
                        phase == FocusedStagePhase.WRONG_RETRY -> Coral
                        phase == FocusedStagePhase.NEUTRAL_RETRY -> Color(0xFFF4B942)
                        else -> Color(0xFFFFE08A)
                    },
                    animationSpec = tween(220),
                    label = "focus-card-border"
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (embedded) Modifier.weight(1f) else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Top
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 132.dp * scale, max = 228.dp * scale)
                            .graphicsLayer {
                                translationX = cardSlideX.value + cardShakeX.value
                                scaleX = cardPulseScale.value
                                scaleY = cardPulseScale.value
                            },
                        shape = RoundedCornerShape(24.dp),
                        color = cardBg,
                        border = BorderStroke(2.5.dp, cardBorder)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 132.dp * scale, max = 228.dp * scale)
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            StageFocusCharacterText(
                                text = currentItem.target.displayText,
                                targetType = currentItem.target.targetType,
                                wrongIndexes = if (phase == FocusedStagePhase.WRONG_RETRY || (phase == FocusedStagePhase.READY && currentItem.hasWrong)) {
                                    currentItem.lastWrongIndexes
                                } else {
                                    emptySet()
                                },
                                pointReadIndex = pointReadCharIndex,
                                onPressChanged = { isContentPressed = it },
                                onLongPress = ::handlePointRead
                            )
                            Text(
                                text = "🐾 长按汉字听读音",
                                color = Color(0xFF7D93B2),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.align(Alignment.BottomEnd)
                            )
                        }
                    }

                    // 主字卡正下方居中：放大后的胡萝卜录音笔 / 实时朗读声波 / 状态动效
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (embedded) Modifier.weight(1f) else Modifier.padding(vertical = 12.dp * scale))
                            .padding(top = 8.dp * scale),
                        contentAlignment = Alignment.Center
                    ) {
                        when (phase) {
                            FocusedStagePhase.READY -> StageIdleCarrotPen(
                                onClick = { if (!isBusy) startRecordingForCurrent(true) }
                            )
                            FocusedStagePhase.RECORDING -> StageLiveVoiceWave(
                                speechDetected = speechDetected,
                                amplitude = liveAmplitude
                            )
                            FocusedStagePhase.EVALUATING -> StageThinkingOrbit()
                            FocusedStagePhase.STAR_CELEBRATE,
                            FocusedStagePhase.ROUND_COMPLETE -> ZpdPoliceBadgeIcon(
                                lit = true,
                                justLit = true,
                                size = 86.dp
                            )
                            FocusedStagePhase.ALL_DONE -> StageBigStarBurst("🎉")
                            FocusedStagePhase.NEUTRAL_RETRY -> StageStatusCircle(
                                glyph = "🔊",
                                topColor = Color(0xFFFFD36B),
                                bottomColor = Color(0xFFF4A926),
                                circleSize = 98.dp,
                                glyphSize = 42.sp
                            )
                            FocusedStagePhase.WRONG_RETRY -> StageStatusCircle(
                                glyph = "💡",
                                topColor = Color(0xFFFF8B7E),
                                bottomColor = Color(0xFFFF615C),
                                circleSize = 98.dp,
                                glyphSize = 42.sp
                            )
                        }
                    }
                }

                // 3. 3D 朱迪 & 尼克伴读对话气泡（移除右侧波浪后气泡更舒展）
                val effectiveMessage = statusMessage.ifBlank {
                    if (currentItem.isCompleted) {
                        "太棒啦！这一关的黄金警徽已经全部点亮啦！"
                    } else if (currentItem.target.targetType == "character") {
                        "准备好读第 ${currentItem.correctReadings + 1} 遍了吗？点亮下一枚警徽！"
                    } else {
                        "准备好大声读出来，一起拿下这一关吧！"
                    }
                }
                val messageColor = when (phase) {
                    FocusedStagePhase.STAR_CELEBRATE,
                    FocusedStagePhase.ROUND_COMPLETE,
                    FocusedStagePhase.ALL_DONE -> Color(0xFF218F2F)
                    FocusedStagePhase.NEUTRAL_RETRY -> Color(0xFFB36800)
                    FocusedStagePhase.WRONG_RETRY -> EvaluationErrorRed
                    else -> Color(0xFF1E3A63)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 114.dp * scale),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.zootopia_duo_cutout),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(width = 129.dp * scale, height = 111.dp * scale)
                            .graphicsLayer { translationY = duoFloatY }
                    )
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White.copy(alpha = 0.90f),
                        border = BorderStroke(1.8.dp, Color.White),
                        shadowElevation = 0.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "ZPD 伴读搭档 · 朱迪 & 尼克",
                                color = Color(0xFF1665D8),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = effectiveMessage,
                                color = messageColor,
                                fontSize = 17.sp,
                                lineHeight = 23.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 3
                            )
                        }
                    }
                }

                // 4. 底部三段导航栏：上一项 / 活力橙金胡萝卜笔主操作按钮 / 下一项或完成
                val canGoForward = stageState.canGoNextOrFinish() && !isBusy && phase != FocusedStagePhase.ALL_DONE
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StageSideButton(
                        text = "← 上一项",
                        enabled = !stageState.isFirst && !isBusy && phase != FocusedStagePhase.ALL_DONE,
                        highlightGreen = false,
                        onClick = { switchToIndex(stageState.currentIndex - 1) }
                    )

                    val mainBtnLabel = when (phase) {
                        FocusedStagePhase.RECORDING -> "⏹ 读完了"
                        FocusedStagePhase.EVALUATING -> "判断中…"
                        FocusedStagePhase.STAR_CELEBRATE -> "准备下一遍…"
                        FocusedStagePhase.NEUTRAL_RETRY -> "再读一遍"
                        FocusedStagePhase.WRONG_RETRY -> "重新读"
                        FocusedStagePhase.ALL_DONE -> if (embedded) "再读一遍" else "返回主页"
                        FocusedStagePhase.READY,
                        FocusedStagePhase.ROUND_COMPLETE -> if (currentItem.isCompleted) "再读一遍" else "开始朗读"
                    }
                    val mainBtnEnabled = !isBusy
                    val isRedMain = phase == FocusedStagePhase.RECORDING || phase == FocusedStagePhase.WRONG_RETRY
                    val mainBrush = if (isRedMain) {
                        Brush.verticalGradient(listOf(Color(0xFFFF6E6B), Color(0xFFE03E3E)))
                    } else {
                        Brush.verticalGradient(listOf(Color(0xFFFF9D38), Color(0xFFED6315)))
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .alpha(if (mainBtnEnabled) 1f else 0.52f)
                            .background(mainBrush, RoundedCornerShape(50))
                            .border(2.dp, Color.White, RoundedCornerShape(50))
                            .clip(RoundedCornerShape(50))
                            .clickable(enabled = mainBtnEnabled) {
                                when (phase) {
                                    FocusedStagePhase.RECORDING -> {
                                        finishCaptureAndEvaluate(
                                            expectedAttemptId = attemptId,
                                            manualStop = true,
                                            autoStopReason = null
                                        )
                                    }
                                    FocusedStagePhase.ALL_DONE -> {
                                        if (embedded) {
                                            startRecordingForCurrent(true)
                                        } else {
                                            cancelActiveWork()
                                            onDismiss()
                                        }
                                    }
                                    else -> startRecordingForCurrent(true)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (phase != FocusedStagePhase.RECORDING && phase != FocusedStagePhase.EVALUATING) {
                                CarrotRecorderPenIcon(size = 24.dp, lightBody = true)
                            }
                            Text(
                                text = mainBtnLabel,
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    StageSideButton(
                        text = if (stageState.isLast) "完成 ✓" else "下一项 →",
                        enabled = canGoForward,
                        highlightGreen = stageState.isLast && canGoForward,
                        onClick = {
                            if (stageState.isLast) {
                                handleFinishAction()
                            } else {
                                switchToIndex(stageState.currentIndex + 1)
                            }
                        }
                    )
                }
            }

            // 满星礼花 Canvas 叠层
            if (confettiTrigger > 0) {
                StageConfettiOverlay(
                    trigger = confettiTrigger,
                    modifier = Modifier.matchParentSize()
                )
            }

            // 有错二次确认浮层
            if (showIssueConfirm) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color(0x6B061A39), RoundedCornerShape(28.dp))
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = Color(0xFFFFFDF8),
                        border = BorderStroke(2.dp, Color(0xFFFFE2A8)),
                        shadowElevation = 12.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "还有没读准的内容，确认通过吗？",
                                color = Ink,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.ExtraBold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "以下内容还没点亮全部警徽，可以回去重读，或确认通过让「$characterWord」整体变绿：",
                                color = Color(0xFF556987),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                stageState.incompleteItems.forEach { item ->
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = CoralLight,
                                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.55f))
                                    ) {
                                        Text(
                                            text = "${item.target.displayText}（${item.correctReadings}/${item.requiredReadings}）",
                                            color = EvaluationErrorRed,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                            passErrorMessage?.let { err ->
                                Text(
                                    text = err,
                                    color = EvaluationErrorRed,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = {
                                        showIssueConfirm = false
                                        val firstIssue = stageState.firstIncompleteIndex()
                                        if (firstIssue != null) switchToIndex(firstIssue)
                                    },
                                    enabled = !isSubmittingPass,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    shape = RoundedCornerShape(50),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SkyLight,
                                        contentColor = Color(0xFF0878FF)
                                    )
                                ) {
                                    Text("回去重读", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                                }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            isSubmittingPass = true
                                            passErrorMessage = null
                                            onParentPass()
                                                .onSuccess {
                                                    isSubmittingPass = false
                                                    showIssueConfirm = false
                                                    phase = FocusedStagePhase.ALL_DONE
                                                    confettiTrigger++
                                                    statusMessage = "已通过！「$characterWord」已变绿 🎉"
                                                    transitionJob = scope.launch {
                                                        delay(1_100L)
                                                        if (embedded) onCharacterAllDone?.invoke() else onDismiss()
                                                    }
                                                }
                                                .onFailure { err ->
                                                    isSubmittingPass = false
                                                    passErrorMessage = err.message ?: "记录通过失败，请重试"
                                                }
                                        }
                                    },
                                    enabled = !isSubmittingPass,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    shape = RoundedCornerShape(50),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Leaf,
                                        contentColor = Color.White
                                    )
                                ) {
                                    if (isSubmittingPass) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            color = Color.White,
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("提交中…", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                                    } else {
                                        Text("确认通过", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StageSideButton(
    text: String,
    enabled: Boolean,
    highlightGreen: Boolean,
    onClick: () -> Unit
) {
    val bgBrush = if (highlightGreen) {
        Brush.verticalGradient(listOf(Color(0xFF4CD45F), Leaf))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFF6FAFF), Color(0xFFEDF5FF)))
    }
    val borderColor = if (highlightGreen) Color(0xFF218F2F) else Color(0xFFD2E1F2)
    val textColor = if (highlightGreen) Color.White else Color(0xFF29507A)
    Box(
        modifier = Modifier
            .widthIn(min = 112.dp)
            .height(48.dp)
            .alpha(if (enabled) 1f else 0.38f)
            .background(bgBrush, RoundedCornerShape(50))
            .border(1.5.dp, borderColor, RoundedCornerShape(50))
            .clip(RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = textColor, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun AnimatedStageStarRail(
    correctReadings: Int,
    requiredReadings: Int,
    animatedStarIndex: Int
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(requiredReadings) { index ->
            val lit = index < correctReadings
            val starScale = remember(index) { Animatable(1f) }
            LaunchedEffect(animatedStarIndex, lit) {
                if (lit && index == animatedStarIndex) {
                    starScale.snapTo(0.45f)
                    starScale.animateTo(
                        1f,
                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                    )
                }
            }
            Text(
                text = if (lit) "★" else "☆",
                color = if (lit) Color(0xFFFFC83D) else Color(0xFFC0D3EA),
                fontSize = 30.sp,
                lineHeight = 32.sp,
                modifier = Modifier.graphicsLayer {
                    scaleX = starScale.value
                    scaleY = starScale.value
                }
            )
        }
    }
}

@Composable
private fun StageFocusCharacterText(
    text: String,
    targetType: String,
    wrongIndexes: Set<Int>,
    pointReadIndex: Int?,
    onPressChanged: (Boolean) -> Unit,
    onLongPress: (Char, Int) -> Unit
) {
    val annotated = buildAnnotatedString {
        text.forEachIndexed { index, ch ->
            val isChinese = ch in '\u4E00'..'\u9FFF'
            val color = when {
                index == pointReadIndex -> Color(0xFF0878FF)
                isChinese && index in wrongIndexes -> EvaluationErrorRed
                else -> Ink
            }
            val bg = if (index == pointReadIndex) Sky.copy(alpha = 0.28f) else Color.Transparent
            withStyle(SpanStyle(color = color, background = bg)) { append(ch) }
        }
    }
    var layoutResult by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    fun charIndexAt(pos: Offset): Int? {
        val layout = layoutResult ?: return null
        val raw = layout.getOffsetForPosition(pos)
        return listOf(raw, raw - 1).firstOrNull { idx ->
            val c = text.getOrNull(idx) ?: return@firstOrNull false
            (c in '\u4E00'..'\u9FFF') && layout.getBoundingBox(idx).contains(pos)
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val usableWidthDp = maxWidth.value.coerceAtLeast(180f)
        val charCount = text.length.coerceAtLeast(1)
        val fontSize = when (targetType) {
            "character" -> 80.sp
            "word" -> minOf(80f, (usableWidthDp * 0.90f) / charCount).coerceAtLeast(46f).sp
            else -> minOf(44f, (usableWidthDp * 1.45f) / charCount.coerceAtMost(8)).coerceAtLeast(28f).sp
        }
        val lineHeight = when (targetType) {
            "character" -> 88.sp
            else -> (fontSize.value * 1.15f).sp
        }

        Text(
            text = annotated,
            style = TextStyle(
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = if (targetType == "character") 0.sp else 2.sp,
                textAlign = TextAlign.Center
            ),
            onTextLayout = { layoutResult = it },
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(text) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val pressedIndex = charIndexAt(down.position)
                        if (pressedIndex != null) onPressChanged(true)
                        val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                        val upOrCancel = withTimeoutOrNull(longPressTimeout) {
                            waitForUpOrCancellation()
                        }
                        if (upOrCancel == null && pressedIndex != null) {
                            val ch = text.getOrNull(pressedIndex)
                            if (ch != null) onLongPress(ch, pressedIndex)
                            waitForUpOrCancellation()
                        }
                        onPressChanged(false)
                    }
                }
        )
    }
}

@Composable
private fun StageIdleCarrotPen(onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "idle-carrot")
    val ringScale by transition.animateFloat(
        initialValue = 1.02f,
        targetValue = 1.22f,
        animationSpec = infiniteRepeatable(tween(1_500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "idle-carrot-ring"
    )
    Box(
        modifier = Modifier
            .size(144.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(132.dp)
                .graphicsLayer { scaleX = ringScale; scaleY = ringScale }
                .background(Color(0xFFFF9D38).copy(alpha = 0.24f), CircleShape)
        )
        Surface(
            modifier = Modifier.size(118.dp),
            shape = CircleShape,
            color = Color(0xFFFFFDF5),
            border = BorderStroke(3.dp, Color.White),
            shadowElevation = 6.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                CarrotRecorderPenIcon(size = 88.dp)
            }
        }
    }
}

@Composable
private fun StageLiveVoiceWave(speechDetected: Boolean, amplitude: Float) {
    val smoothAmp by animateFloatAsState(
        targetValue = if (speechDetected) amplitude.coerceIn(0.12f, 1f) else 0.08f,
        animationSpec = tween(90),
        label = "smooth-amp"
    )
    val idleTransition = rememberInfiniteTransition(label = "voice-idle")
    val idleScale by idleTransition.animateFloat(
        initialValue = 1.04f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(tween(1_200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "voice-idle-scale"
    )
    val innerScale = if (speechDetected) 1.08f + smoothAmp * 0.36f else idleScale
    val outerScale = if (speechDetected) 1.20f + smoothAmp * 0.52f else 1.0f
    val weights = floatArrayOf(0.55f, 0.85f, 1.0f, 0.85f, 0.55f)

    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.size(112.dp), contentAlignment = Alignment.Center) {
            if (speechDetected) {
                Box(
                    modifier = Modifier
                        .size(98.dp)
                        .graphicsLayer { scaleX = outerScale; scaleY = outerScale }
                        .background(Sky.copy(alpha = 0.13f), CircleShape)
                )
            }
            Box(
                modifier = Modifier
                    .size(98.dp)
                    .graphicsLayer { scaleX = innerScale; scaleY = innerScale }
                    .background(Sky.copy(alpha = 0.24f), CircleShape)
            )
            StageStatusCircle("🎙️", Color(0xFF52A2FE), Color(0xFF248AFF), circleSize = 92.dp, glyphSize = 40.sp)
        }
        Row(
            modifier = Modifier.height(38.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(5) { idx ->
                val barHeight = (12f + smoothAmp * 26f * weights[idx]).dp
                Box(
                    modifier = Modifier
                        .width(10.dp)
                        .height(barHeight)
                        .background(Sky, RoundedCornerShape(50))
                )
            }
        }
    }
}

@Composable
private fun StageThinkingOrbit() {
    val transition = rememberInfiniteTransition(label = "thinking-orbit")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "orbit-angle"
    )
    Box(modifier = Modifier.size(116.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = Sky.copy(alpha = 0.16f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = stroke
            )
            drawArc(
                color = Sky,
                startAngle = angle,
                sweepAngle = 115f,
                useCenter = false,
                style = stroke
            )
        }
        StageStatusCircle("✨", Color(0xFF52A2FE), Color(0xFF248AFF), circleSize = 92.dp, glyphSize = 38.sp)
    }
}

@Composable
private fun StageBigStarBurst(glyph: String) {
    val burstScale = remember(glyph) { Animatable(0.35f) }
    LaunchedEffect(glyph) {
        burstScale.animateTo(
            1f,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
        )
    }
    Text(
        text = glyph,
        fontSize = 76.sp,
        color = Color(0xFFFFC83D),
        modifier = Modifier.graphicsLayer {
            scaleX = burstScale.value
            scaleY = burstScale.value
        }
    )
}

@Composable
private fun StageStatusCircle(
    glyph: String,
    topColor: Color,
    bottomColor: Color,
    circleSize: androidx.compose.ui.unit.Dp = 58.dp,
    glyphSize: androidx.compose.ui.unit.TextUnit = 25.sp
) {
    Box(
        modifier = Modifier
            .size(circleSize)
            .background(Brush.verticalGradient(listOf(topColor, bottomColor)), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(text = glyph, fontSize = glyphSize)
    }
}

@Composable
private fun StageConfettiOverlay(trigger: Int, modifier: Modifier = Modifier) {
    val progress = remember(trigger) { Animatable(0f) }
    val particles = remember(trigger) {
        val palette = listOf(Color(0xFFFFDA4C), Leaf, Sky, Coral, Color(0xFFFFB347))
        List(22) { i ->
            val angle = (2.0 * Math.PI * i) / 22.0 + ((i % 3) - 1) * 0.12
            val speed = 130f + (i % 5) * 32f
            val radius = 5f + (i % 3) * 2.5f
            ConfettiParticle(angle, speed, radius, palette[i % palette.size])
        }
    }
    LaunchedEffect(trigger) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(950, easing = FastOutSlowInEasing))
    }
    Canvas(modifier = modifier) {
        val t = progress.value
        if (t <= 0f || t >= 1f) return@Canvas
        val cx = size.width / 2f
        val cy = size.height * 0.56f
        val alpha = (1f - t).coerceIn(0f, 1f)
        particles.forEach { p ->
            val dx = (cos(p.angleRad) * p.speed * t).toFloat()
            val dy = (sin(p.angleRad) * p.speed * t + 110f * t * t - 45f * t).toFloat()
            drawCircle(
                color = p.color.copy(alpha = alpha),
                radius = p.radius.dp.toPx() * (0.7f + 0.3f * alpha),
                center = Offset(cx + dx.dp.toPx(), cy + dy.dp.toPx())
            )
        }
    }
}
