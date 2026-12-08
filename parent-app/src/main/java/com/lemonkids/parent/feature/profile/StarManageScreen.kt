package com.lemonkids.parent.feature.profile

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.ChildPointsSummary
import com.lemonkids.shared.model.PointAdjustmentRules
import com.lemonkids.shared.model.PointRecord
import com.lemonkids.shared.model.PointRecordType
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.repository.RewardRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class StarManageUiState(
    val children: List<ChildUserInfo> = emptyList(),
    val selectedChildId: String? = null,
    val summary: ChildPointsSummary? = null,
    val isAddition: Boolean = true,
    val amountInput: String = "",
    val reasonInput: String = "",
    val isLoadingChildren: Boolean = true,
    val isLoadingSummary: Boolean = false,
    val isSubmitting: Boolean = false,
    val showConfirmDialog: Boolean = false,
    val loadError: String? = null,
    val validationError: String? = null,
    val submitError: String? = null,
    val statusMessage: String? = null
) {
    val selectedChild: ChildUserInfo?
        get() = children.firstOrNull { it.uid == selectedChildId }

    val parsedAmount: Int?
        get() = PointAdjustmentRules.parsePositiveAmount(amountInput)

    val signedAmount: Int?
        get() = parsedAmount?.let { PointAdjustmentRules.signedAmount(it, isAddition) }

    val projectedBalance: Int?
        get() = summary?.let { current ->
            parsedAmount?.let { PointAdjustmentRules.projectedBalance(current.balance, it, isAddition) }
        }

    val isReasonValid: Boolean
        get() = PointAdjustmentRules.isValidReason(reasonInput)

    val canSubmit: Boolean
        get() = selectedChildId != null &&
            summary != null &&
            !isLoadingSummary &&
            !isSubmitting &&
            loadError == null &&
            signedAmount != null &&
            isReasonValid
}

@HiltViewModel
class StarManageViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val rewardRepository: RewardRepository
) : ViewModel() {
    private val mutableState = MutableStateFlow(StarManageUiState())
    val state: StateFlow<StarManageUiState> = mutableState.asStateFlow()

    private var childrenJob: Job? = null
    private var summaryJob: Job? = null

    init {
        loadChildrenSafely()
    }

    fun retry() {
        val current = mutableState.value
        if (current.isSubmitting) return
        if (current.children.isEmpty()) {
            loadChildrenSafely()
            return
        }
        current.selectedChildId?.let(::loadSummary)
    }

    fun refresh() {
        val current = mutableState.value
        if (current.isLoadingChildren || current.isLoadingSummary || current.isSubmitting) return
        val childId = current.selectedChildId
        if (childId == null) {
            loadChildrenSafely()
        } else {
            loadSummary(childId)
        }
    }

    fun selectChild(childId: String) {
        val current = mutableState.value
        if (current.isSubmitting || current.children.none { it.uid == childId }) return
        if (current.selectedChildId == childId && current.summary != null && current.loadError == null) return
        loadSummary(childId, resetForm = current.selectedChildId != childId)
    }

    fun selectDirection(isAddition: Boolean) {
        val current = mutableState.value
        if (current.isSubmitting || current.isAddition == isAddition) return
        mutableState.value = current.copy(
            isAddition = isAddition,
            showConfirmDialog = false,
            submitError = null,
            statusMessage = null
        )
    }

    fun selectQuickAmount(amount: Int) {
        val current = mutableState.value
        if (current.isSubmitting) return
        if (amount !in PointAdjustmentRules.MIN_AMOUNT..PointAdjustmentRules.MAX_AMOUNT) return
        mutableState.value = current.copy(
            amountInput = amount.toString(),
            validationError = validateInputs(amount.toString(), current.reasonInput),
            submitError = null,
            statusMessage = null
        )
    }

    fun onAmountChange(raw: String) {
        val current = mutableState.value
        if (current.isSubmitting) return
        val digits = raw.filter(Char::isDigit)
        mutableState.value = current.copy(
            amountInput = digits,
            validationError = validateInputs(digits, current.reasonInput),
            submitError = null,
            statusMessage = null
        )
    }

    fun onReasonChange(raw: String) {
        val current = mutableState.value
        if (current.isSubmitting) return
        mutableState.value = current.copy(
            reasonInput = raw,
            validationError = validateInputs(current.amountInput, raw),
            submitError = null,
            statusMessage = null
        )
    }

    fun requestSubmit() {
        val current = mutableState.value
        if (!current.canSubmit) {
            val amount = current.amountInput
            val error = validateInputs(amount, current.reasonInput)
                ?: if (amount.isBlank()) "请输入 1～99 之间的整数" else null
            if (error != null) {
                mutableState.value = current.copy(validationError = error)
            }
            return
        }
        mutableState.value = current.copy(
            showConfirmDialog = true,
            submitError = null,
            statusMessage = null
        )
    }

    fun dismissConfirmDialog() {
        val current = mutableState.value
        if (current.isSubmitting) return
        mutableState.value = current.copy(showConfirmDialog = false)
    }

    fun confirmSubmit() {
        val current = mutableState.value
        val childId = current.selectedChildId ?: return
        val signedAmount = current.signedAmount ?: return
        if (!current.canSubmit) return

        val reasonToSubmit = PointAdjustmentRules.normalizeReason(current.reasonInput)
        val amountLabel = if (signedAmount > 0) "+$signedAmount" else "$signedAmount"
        val actionLabel = if (signedAmount > 0) "加星" else "扣星"

        mutableState.value = current.copy(
            showConfirmDialog = false,
            isSubmitting = true,
            submitError = null,
            statusMessage = null
        )

        viewModelScope.launch {
            rewardRepository.adjustChildPoints(childId, signedAmount, reasonToSubmit).fold(
                onSuccess = { result ->
                    if (mutableState.value.selectedChildId != childId) return@fold
                    val updatedSummary = mutableState.value.summary?.copy(
                        balance = result.balance,
                        monthlyPoints = result.monthlyPoints
                    )
                    mutableState.value = mutableState.value.copy(
                        summary = updatedSummary,
                        amountInput = "",
                        reasonInput = "",
                        isSubmitting = false,
                        validationError = null,
                        submitError = null,
                        statusMessage = "已${actionLabel} ${amountLabel} 颗，当前可用 ${result.balance} 颗"
                    )
                    rewardRepository.getChildPointsSummary(childId).onSuccess { refreshed ->
                        if (mutableState.value.selectedChildId == childId) {
                            mutableState.value = mutableState.value.copy(summary = refreshed)
                        }
                    }
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    if (mutableState.value.selectedChildId == childId) {
                        mutableState.value = mutableState.value.copy(
                            isSubmitting = false,
                            submitError = "提交失败，请检查网络或登录状态后重试"
                        )
                    }
                }
            )
        }
    }

    private fun validateInputs(amountInput: String, reasonInput: String): String? {
        if (amountInput.isNotEmpty() && PointAdjustmentRules.parsePositiveAmount(amountInput) == null) {
            return "请输入 1～99 之间的整数"
        }
        if (!PointAdjustmentRules.isValidReason(reasonInput)) {
            return "调整原因最多 ${PointAdjustmentRules.MAX_REASON_LENGTH} 字"
        }
        return null
    }

    private fun loadChildrenSafely() {
        childrenJob?.cancel()
        mutableState.value = mutableState.value.copy(
            isLoadingChildren = true,
            isLoadingSummary = false,
            loadError = null
        )
        childrenJob = viewModelScope.launch {
            try {
                loadChildren()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.value = mutableState.value.copy(
                    isLoadingChildren = false,
                    loadError = "读取孩子列表失败，请检查网络后重试"
                )
            }
        }
    }

    private suspend fun loadChildren() {
        val familyId = authRepository.observeCurrentUser().first()?.familyId
        if (familyId == null) {
            mutableState.value = mutableState.value.copy(
                isLoadingChildren = false,
                loadError = "未找到家庭，请重新登录"
            )
            return
        }
        authRepository.fetchChildUsers(familyId).fold(
            onSuccess = { children ->
                mutableState.value = mutableState.value.copy(
                    children = children,
                    isLoadingChildren = false,
                    loadError = if (children.isEmpty()) "家庭中还没有孩子，请先在家庭管理中添加" else null
                )
                children.firstOrNull()?.let { loadSummary(it.uid, resetForm = true) }
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                mutableState.value = mutableState.value.copy(
                    isLoadingChildren = false,
                    loadError = "读取孩子列表失败，请检查网络后重试"
                )
            }
        )
    }

    private fun loadSummary(childId: String, resetForm: Boolean = false) {
        summaryJob?.cancel()
        val current = mutableState.value
        mutableState.value = current.copy(
            selectedChildId = childId,
            summary = if (current.selectedChildId == childId) current.summary else null,
            amountInput = if (resetForm) "" else current.amountInput,
            reasonInput = if (resetForm) "" else current.reasonInput,
            validationError = if (resetForm) null else current.validationError,
            isLoadingSummary = true,
            showConfirmDialog = false,
            loadError = null,
            submitError = null,
            statusMessage = null
        )
        summaryJob = viewModelScope.launch {
            try {
                rewardRepository.getChildPointsSummary(childId).fold(
                    onSuccess = { summary ->
                        if (mutableState.value.selectedChildId != childId) return@fold
                        mutableState.value = mutableState.value.copy(
                            summary = summary,
                            isLoadingSummary = false,
                            loadError = null
                        )
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        if (mutableState.value.selectedChildId == childId) {
                            mutableState.value = mutableState.value.copy(
                                summary = null,
                                isLoadingSummary = false,
                                loadError = "读取星星数据失败，请检查网络或服务配置后重试"
                            )
                        }
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (mutableState.value.selectedChildId == childId) {
                    mutableState.value = mutableState.value.copy(
                        summary = null,
                        isLoadingSummary = false,
                        loadError = "读取星星数据失败，请检查网络或服务配置后重试"
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarManageScreen(
    onBack: () -> Unit,
    viewModel: StarManageViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()

    if (state.showConfirmDialog) {
        val currentSummary = state.summary
        val signedAmount = state.signedAmount
        val projected = state.projectedBalance
        if (currentSummary != null && signedAmount != null && projected != null) {
            StarAdjustmentConfirmDialog(
                childName = state.selectedChild?.name.orEmpty(),
                currentBalance = currentSummary.balance,
                signedAmount = signedAmount,
                projectedBalance = projected,
                reason = PointAdjustmentRules.normalizeReason(state.reasonInput)
                    ?: PointAdjustmentRules.defaultReason(state.isAddition),
                onDismiss = viewModel::dismissConfirmDialog,
                onConfirm = viewModel::confirmSubmit
            )
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("星星管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::refresh,
                        enabled = !state.isLoadingChildren && !state.isLoadingSummary && !state.isSubmitting
                    ) {
                        Icon(Icons.Filled.Refresh, "刷新")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                windowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp)
            )

            when {
                state.isLoadingChildren -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(32.dp))
                    }
                }
                state.children.isEmpty() -> {
                    StarErrorPanel(
                        message = state.loadError ?: "家庭中还没有孩子，请先在家庭管理中添加",
                        canRetry = state.loadError != null,
                        onRetry = viewModel::retry
                    )
                }
                else -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        ChildSelectorRow(state = state, onSelectChild = viewModel::selectChild)
                        Spacer(Modifier.height(12.dp))

                        when {
                            state.isLoadingSummary && state.summary == null -> {
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(Modifier.size(28.dp))
                                }
                            }
                            state.loadError != null -> {
                                StarErrorPanel(
                                    message = state.loadError ?: "读取星星数据失败",
                                    canRetry = true,
                                    onRetry = viewModel::retry
                                )
                            }
                            state.summary != null -> {
                                val summary = state.summary!!
                                StarOverviewCard(summary = summary)
                                Spacer(Modifier.height(12.dp))
                                StarAdjustmentCard(state = state, viewModel = viewModel)
                                Spacer(Modifier.height(12.dp))
                                StarRecordsCard(records = summary.records)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChildSelectorRow(
    state: StarManageUiState,
    onSelectChild: (String) -> Unit
) {
    if (state.children.size == 1) {
        Text(
            text = "当前孩子：${state.children.first().name}",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        state.children.forEach { child ->
            FilterChip(
                selected = state.selectedChildId == child.uid,
                onClick = { onSelectChild(child.uid) },
                enabled = !state.isSubmitting,
                label = { Text(child.name) }
            )
        }
    }
}

@Composable
private fun StarErrorPanel(message: String, canRetry: Boolean, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        Text(message, color = MaterialTheme.colorScheme.error)
        if (canRetry) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRetry) { Text("重试") }
        }
    }
}

@Composable
private fun StarOverviewCard(summary: ChildPointsSummary) {
    val isNegative = summary.balance < 0
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier.weight(1f),
                    color = if (isNegative) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = MaterialTheme.shapes.medium
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "当前可用星星",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isNegative) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "⭐ ${summary.balance} 颗",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isNegative) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        if (isNegative) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "当前为负余额，不可兑换奖励",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                Surface(
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "本月累计星星",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "⭐ ${summary.monthlyPoints} 颗",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "任务与家长调整净累计",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StarAdjustmentCard(
    state: StarManageUiState,
    viewModel: StarManageViewModel
) {
    val summary = state.summary ?: return
    val quickAmounts = listOf(1, 2, 5, 10)
    val defaultReason = PointAdjustmentRules.defaultReason(state.isAddition)
    val trimmedLength = state.reasonInput.trim().length

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("手动加星 / 扣星", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "仅调整可用星星与本月累计，不计入任务端「我的成长」经验值 EXP。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.isAddition,
                    onClick = { viewModel.selectDirection(true) },
                    enabled = !state.isSubmitting,
                    label = { Text("加星星 (+)") }
                )
                FilterChip(
                    selected = !state.isAddition,
                    onClick = { viewModel.selectDirection(false) },
                    enabled = !state.isSubmitting,
                    label = { Text("扣星星 (-)") }
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickAmounts.forEach { preset ->
                    FilterChip(
                        selected = state.parsedAmount == preset,
                        onClick = { viewModel.selectQuickAmount(preset) },
                        enabled = !state.isSubmitting,
                        label = { Text("${if (state.isAddition) "+" else "-"}$preset") }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = state.amountInput,
                onValueChange = viewModel::onAmountChange,
                label = { Text("调整数量（1～99）") },
                placeholder = { Text("输入两位正整数") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !state.isSubmitting,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = state.amountInput.isNotEmpty() && state.parsedAmount == null
            )

            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = state.reasonInput,
                onValueChange = viewModel::onReasonChange,
                label = { Text("调整原因（选填，最多 100 字）") },
                placeholder = { Text("留空将记录为：$defaultReason") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 1,
                maxLines = 3,
                enabled = !state.isSubmitting,
                supportingText = { Text("$trimmedLength/${PointAdjustmentRules.MAX_REASON_LENGTH}") },
                isError = !state.isReasonValid
            )

            state.projectedBalance?.let { projected ->
                val willBeNegative = projected < 0
                Spacer(Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = if (willBeNegative) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = if (willBeNegative) {
                            "预计余额：${summary.balance} 颗 → $projected 颗（将变为负余额）"
                        } else {
                            "预计余额：${summary.balance} 颗 → $projected 颗"
                        },
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (willBeNegative) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            state.validationError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.submitError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.statusMessage?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = viewModel::requestSubmit,
                modifier = Modifier.fillMaxWidth(),
                enabled = state.canSubmit,
                colors = if (!state.isAddition) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                if (state.isSubmitting) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Text(if (state.isAddition) "确认加星" else "确认扣星")
                }
            }
        }
    }
}

@Composable
private fun StarAdjustmentConfirmDialog(
    childName: String,
    currentBalance: Int,
    signedAmount: Int,
    projectedBalance: Int,
    reason: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val isAddition = signedAmount > 0
    val amountText = if (isAddition) "+$signedAmount 颗" else "$signedAmount 颗"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isAddition) "确认加星" else "确认扣星") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (childName.isNotBlank()) {
                    Text("孩子：$childName")
                }
                Text("变动：$amountText")
                Text("原因：$reason")
                Text("余额变化：$currentBalance 颗 → $projectedBalance 颗")
                if (projectedBalance < 0) {
                    Text(
                        "注意：调整后余额为负数，孩子在补足前将无法兑换奖励。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("确认提交")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun StarRecordsCard(records: List<PointRecord>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("最近星星流水（最多 50 条）", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "流水仅支持查看，若误操作可通过反向加/扣星修正。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            if (records.isEmpty()) {
                Text(
                    "暂无星星变动记录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                records.forEachIndexed { index, record ->
                    if (index > 0) {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                    StarRecordRow(record = record)
                }
            }
        }
    }
}

@Composable
private fun StarRecordRow(record: PointRecord) {
    val isPositive = record.amount >= 0
    val amountText = if (isPositive) "+${record.amount} ⭐" else "${record.amount} ⭐"
    val amountColor = if (isPositive) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.extraSmall
                ) {
                    Text(
                        text = pointRecordTypeLabel(record.type),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Text(
                    text = formatBeijingTimestamp(record.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = record.reason.ifBlank { pointRecordTypeLabel(record.type) },
                style = MaterialTheme.typography.bodyMedium
            )
        }

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = amountText,
                fontWeight = FontWeight.Bold,
                color = amountColor
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "余额 ${record.balance}",
                style = MaterialTheme.typography.labelSmall,
                color = if (record.balance < 0) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

internal fun pointRecordTypeLabel(type: PointRecordType): String = when (type) {
    PointRecordType.TASK_COMPLETE -> "任务完成"
    PointRecordType.TASK_EXPIRED -> "任务过期"
    PointRecordType.TASK_REJECTED -> "任务驳回"
    PointRecordType.REWARD_REDEEM -> "奖励兑换"
    PointRecordType.REWARD_REFUND -> "兑换退星"
    PointRecordType.MANUAL -> "家长调整"
}

private val BEIJING_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
private val RECORD_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal fun formatBeijingTimestamp(raw: String): String {
    if (raw.isBlank()) return ""
    val instant = runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()
        ?: runCatching { Instant.parse(raw) }.getOrNull()
        ?: return raw
    return instant.atZone(BEIJING_ZONE).format(RECORD_TIME_FORMATTER)
}
