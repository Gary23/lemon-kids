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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.ChildLiteracySettings
import com.lemonkids.shared.model.LiteracySettingsRules
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.repository.LiteracySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

data class ParameterSettingsUiState(
    val children: List<ChildUserInfo> = emptyList(),
    val selectedChildId: String? = null,
    val settings: ChildLiteracySettings? = null,
    val inputText: String = "",
    val isLoadingChildren: Boolean = true,
    val isLoadingSettings: Boolean = false,
    val isSaving: Boolean = false,
    val loadError: String? = null,
    val validationError: String? = null,
    val saveError: String? = null,
    val statusMessage: String? = null
) {
    val parsedInput: Int? get() = LiteracySettingsRules.parseGroupSize(inputText)

    val canSave: Boolean
        get() = selectedChildId != null &&
            settings != null &&
            !isLoadingSettings &&
            !isSaving &&
            loadError == null &&
            parsedInput != null
}

@HiltViewModel
class ParameterSettingsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val settingsRepository: LiteracySettingsRepository
) : ViewModel() {
    private val mutableState = MutableStateFlow(ParameterSettingsUiState())
    val state: StateFlow<ParameterSettingsUiState> = mutableState.asStateFlow()

    private var childrenJob: Job? = null
    private var settingsJob: Job? = null

    init { loadChildrenSafely() }

    fun retry() {
        if (mutableState.value.children.isEmpty()) {
            loadChildrenSafely()
            return
        }
        mutableState.value.selectedChildId?.let(::loadSettings)
    }

    fun selectChild(childId: String) {
        val current = mutableState.value
        if (current.isSaving || current.children.none { it.uid == childId }) return
        if (current.selectedChildId == childId && current.settings != null) return
        loadSettings(childId)
    }

    fun onInputChange(raw: String) {
        val current = mutableState.value
        if (current.isSaving) return
        val digits = raw.filter(Char::isDigit)
        mutableState.value = current.copy(
            inputText = digits,
            validationError = when {
                digits.isEmpty() -> "请输入 1～99 之间的整数"
                LiteracySettingsRules.parseGroupSize(digits) == null -> "每组字数需为 1～99 的整数"
                else -> null
            },
            saveError = null,
            statusMessage = null
        )
    }

    fun increment() = adjustInput(1)

    fun decrement() = adjustInput(-1)

    fun save() {
        val current = mutableState.value
        val childId = current.selectedChildId ?: return
        val value = current.parsedInput ?: return
        val settings = current.settings ?: return
        if (current.isSaving || current.loadError != null) return

        val hadPendingChange = settings.pendingGroupSize != null
        mutableState.value = current.copy(isSaving = true, saveError = null, statusMessage = null)
        viewModelScope.launch {
            settingsRepository.setDailyGroupSize(childId, value).fold(
                onSuccess = { saved ->
                    if (mutableState.value.selectedChildId == childId) {
                        mutableState.value = mutableState.value.copy(
                            settings = saved,
                            inputText = (saved.pendingGroupSize ?: saved.effectiveGroupSize).toString(),
                            isSaving = false,
                            saveError = null,
                            validationError = null,
                            statusMessage = saveStatusMessage(saved, hadPendingChange)
                        )
                    }
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    if (mutableState.value.selectedChildId == childId) {
                        mutableState.value = mutableState.value.copy(
                            isSaving = false,
                            saveError = "保存失败，请检查网络或登录状态后重试"
                        )
                    }
                }
            )
        }
    }

    fun clearMessages() {
        mutableState.value = mutableState.value.copy(
            validationError = null,
            saveError = null,
            statusMessage = null
        )
    }

    private fun loadChildrenSafely() {
        childrenJob?.cancel()
        mutableState.value = mutableState.value.copy(
            isLoadingChildren = true,
            isLoadingSettings = false,
            loadError = null
        )
        childrenJob = viewModelScope.launchProfileLoad(onError = {
            mutableState.value = mutableState.value.copy(
                isLoadingChildren = false,
                loadError = "读取孩子列表失败，请检查网络后重试"
            )
        }) { loadChildren() }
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
                children.firstOrNull()?.let { selectChild(it.uid) }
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

    private fun loadSettings(childId: String) {
        settingsJob?.cancel()
        mutableState.value = mutableState.value.copy(
            selectedChildId = childId,
            settings = null,
            inputText = "",
            isLoadingSettings = true,
            loadError = null,
            validationError = null,
            saveError = null,
            statusMessage = null
        )
        settingsJob = viewModelScope.launchProfileLoad(onError = {
            if (mutableState.value.selectedChildId == childId) {
                mutableState.value = mutableState.value.copy(
                    isLoadingSettings = false,
                    loadError = "读取参数设置失败，请检查网络或服务配置后重试"
                )
            }
        }) {
            settingsRepository.getSettings(childId).fold(
                onSuccess = { settings ->
                    if (mutableState.value.selectedChildId != childId) return@fold
                    mutableState.value = mutableState.value.copy(
                        settings = settings,
                        inputText = (settings.pendingGroupSize ?: settings.effectiveGroupSize).toString(),
                        isLoadingSettings = false,
                        loadError = null,
                        validationError = null,
                        saveError = null,
                        statusMessage = null
                    )
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    if (mutableState.value.selectedChildId == childId) {
                        mutableState.value = mutableState.value.copy(
                            isLoadingSettings = false,
                            settings = null,
                            loadError = "读取参数设置失败，请检查网络或服务配置后重试"
                        )
                    }
                }
            )
        }
    }

    private fun adjustInput(delta: Int) {
        val current = mutableState.value
        val settings = current.settings ?: return
        if (current.isSaving) return
        val base = LiteracySettingsRules.parseGroupSize(current.inputText)
            ?: settings.effectiveGroupSize
        val next = (base + delta).coerceIn(
            LiteracySettingsRules.MIN_GROUP_SIZE,
            LiteracySettingsRules.MAX_GROUP_SIZE
        )
        mutableState.value = current.copy(
            inputText = next.toString(),
            validationError = null,
            saveError = null,
            statusMessage = null
        )
    }
}

internal fun saveStatusMessage(
    settings: ChildLiteracySettings,
    hadPendingChange: Boolean
): String {
    val pending = settings.pendingGroupSize
    return when {
        pending != null -> "已保存：今日仍为 ${settings.effectiveGroupSize} 个/组，将于次日（${formatPendingDate(settings.pendingEffectiveDate)}）起生效 $pending 个/组"
        hadPendingChange -> "已保存：已取消次日变更，保持每组 ${settings.effectiveGroupSize} 个/组"
        else -> "已保存：每组 ${settings.effectiveGroupSize} 个/组"
    }
}

internal fun formatPendingDate(raw: String?): String {
    if (raw.isNullOrBlank()) return "次日"
    return runCatching {
        LocalDate.parse(raw).format(DateTimeFormatter.ofPattern("M月d日"))
    }.getOrDefault(raw)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParameterSettingsScreen(
    onBack: () -> Unit,
    viewModel: ParameterSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("参数设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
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
                    ErrorPanel(
                        message = state.loadError ?: "家庭中还没有孩子，请先在家庭管理中添加",
                        canRetry = state.loadError != null,
                        onRetry = viewModel::retry
                    )
                }
                else -> {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
                    ) {
                        if (state.children.size > 1) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                state.children.forEach { child ->
                                    FilterChip(
                                        selected = state.selectedChildId == child.uid,
                                        onClick = { viewModel.selectChild(child.uid) },
                                        enabled = !state.isSaving,
                                        label = { Text(child.name) }
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        when {
                            state.isLoadingSettings -> {
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) { CircularProgressIndicator(Modifier.size(28.dp)) }
                            }
                            state.loadError != null -> {
                                ErrorPanel(
                                    message = state.loadError ?: "读取参数设置失败",
                                    canRetry = true,
                                    onRetry = viewModel::retry
                                )
                            }
                            state.settings != null -> {
                                SettingsCard(state = state, viewModel = viewModel)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorPanel(message: String, canRetry: Boolean, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        Text(message, color = MaterialTheme.colorScheme.error)
        if (canRetry) {
            TextButton(onClick = onRetry) { Text("重试") }
        }
    }
}

@Composable
private fun SettingsCard(
    state: ParameterSettingsUiState,
    viewModel: ParameterSettingsViewModel
) {
    val settings = state.settings ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("柠檬认字 · 每日每组字数", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "设置认字端首页每天 1 组“待认识的字”和 3 组“已认识的字”每组字数上限（默认 6 个，范围 1～99）；已认识的字日期取值逻辑不变。修改后将于次日（北京时间 00:00 后）生效，当天学习字数不受影响。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))
            Surface(
                Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium
            ) {
                Column(Modifier.padding(12.dp)) {
                    if (!settings.hasCustomSetting) {
                        Text(
                            "当前使用系统默认值",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text("今日生效：${settings.effectiveGroupSize} 个/组", fontWeight = FontWeight.Medium)
                    settings.pendingGroupSize?.let { pending ->
                        Text(
                            "明日（${formatPendingDate(settings.pendingEffectiveDate)}）起生效：$pending 个/组",
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = viewModel::decrement,
                    enabled = !state.isSaving
                ) { Text("-") }
                OutlinedTextField(
                    value = state.inputText,
                    onValueChange = viewModel::onInputChange,
                    modifier = Modifier.padding(horizontal = 12.dp).width(96.dp),
                    singleLine = true,
                    enabled = !state.isSaving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = state.validationError != null
                )
                OutlinedButton(
                    onClick = viewModel::increment,
                    enabled = !state.isSaving
                ) { Text("+") }
                Spacer(Modifier.width(8.dp))
                Text("个/组", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            state.validationError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.saveError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.statusMessage?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(16.dp))
            Button(
                onClick = viewModel::save,
                modifier = Modifier.fillMaxWidth(),
                enabled = state.canSave
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(Modifier.size(16.dp))
                } else {
                    Text("保存设置")
                }
            }
        }
    }
}
