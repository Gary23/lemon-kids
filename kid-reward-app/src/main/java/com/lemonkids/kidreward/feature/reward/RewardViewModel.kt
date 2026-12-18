package com.lemonkids.kidreward.feature.reward

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.auth.TaskSessionUnavailableException
import com.lemonkids.shared.model.RewardRedemptionStatus
import com.lemonkids.shared.model.RewardSnapshot
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.RewardRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

enum class RewardAction { REDEEM, USE, CANCEL }

data class RewardConfirmation(val action: RewardAction, val id: String, val title: String, val cost: Int)

internal data class RewardImageEntry(
    val familyId: String,
    val path: String,
    val url: String,
    val signedAtMillis: Long
)

internal data class ImageTarget(
    val key: String,
    val familyId: String,
    val imagePath: String?
)

private const val IMAGE_URL_LIFETIME_MILLIS = 10 * 60 * 1000L
private const val IMAGE_URL_RESIGN_MILLIS = 9 * 60 * 1000L
private val DEFAULT_RESUME_RETRY_DELAYS_MS = listOf(600L, 1200L)

internal fun retainImageEntries(
    family: String,
    targets: List<ImageTarget>,
    entries: Map<String, RewardImageEntry>,
    nowMillis: Long
): Map<String, RewardImageEntry> = targets.mapNotNull { target ->
    val entry = entries[target.key] ?: return@mapNotNull null
    val age = nowMillis - entry.signedAtMillis
    if (target.familyId == family && entry.familyId == family &&
        target.imagePath == entry.path && age in 0 until IMAGE_URL_LIFETIME_MILLIS
    ) target.key to entry else null
}.toMap()

internal fun retainRewardImageEntries(
    family: String,
    snapshot: RewardSnapshot,
    entries: Map<String, RewardImageEntry>,
    nowMillis: Long
): Map<String, RewardImageEntry> = retainImageEntries(
    family = family,
    targets = snapshot.rewards.map { ImageTarget(it.id, it.familyId, it.imagePath) },
    entries = entries,
    nowMillis = nowMillis
)

internal fun redemptionImageTargets(snapshot: RewardSnapshot): List<ImageTarget> {
    val rewardById = snapshot.rewards.associateBy { it.id }
    return snapshot.redemptions.map { redemption ->
        val effectivePath = redemption.imagePath?.takeIf { it.isNotBlank() }
            ?: rewardById[redemption.rewardId]?.imagePath
        ImageTarget(redemption.id, redemption.familyId, effectivePath)
    }
}

internal fun retainRedemptionImageEntries(
    family: String,
    snapshot: RewardSnapshot,
    entries: Map<String, RewardImageEntry>,
    nowMillis: Long
): Map<String, RewardImageEntry> = retainImageEntries(
    family = family,
    targets = redemptionImageTargets(snapshot),
    entries = entries,
    nowMillis = nowMillis
)

data class RewardUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val snapshot: RewardSnapshot? = null,
    val imageUrls: Map<String, String> = emptyMap(),
    val redemptionImageUrls: Map<String, String> = emptyMap(),
    val error: String? = null,
    val feedback: String? = null,
    val confirmation: RewardConfirmation? = null,
    val submitting: Boolean = false,
    /** 网络结果未知时保留请求 ID，同一意图只能以此 ID 重试。 */
    val pendingRequestId: String? = null,
    val pendingRewardId: String? = null
)

@HiltViewModel
class RewardViewModel internal constructor(
    private val authRepository: AuthRepository,
    private val rewardRepository: RewardRepository,
    private val clockMillis: () -> Long,
    private val resumeRetryDelaysMillis: List<Long>,
    private val logError: (String, Throwable) -> Unit
) : ViewModel() {

    @Inject
    constructor(
        authRepository: AuthRepository,
        rewardRepository: RewardRepository
    ) : this(
        authRepository = authRepository,
        rewardRepository = rewardRepository,
        clockMillis = { SystemClock.elapsedRealtime() },
        resumeRetryDelaysMillis = DEFAULT_RESUME_RETRY_DELAYS_MS,
        logError = { message, error -> Log.e("RewardViewModel", message, error) }
    )

    private val _uiState = MutableStateFlow(RewardUiState())
    val uiState = _uiState.asStateFlow()
    private var childId: String? = null
    private var familyId: String? = null
    private var imageEntries: Map<String, RewardImageEntry> = emptyMap()
    private var redemptionImageEntries: Map<String, RewardImageEntry> = emptyMap()

    private fun resetImageEntries() {
        imageEntries = emptyMap()
        redemptionImageEntries = emptyMap()
    }

    private fun retainAllImageEntries(family: String, snapshot: RewardSnapshot, nowMillis: Long) {
        imageEntries = retainRewardImageEntries(family, snapshot, imageEntries, nowMillis)
        redemptionImageEntries = retainRedemptionImageEntries(family, snapshot, redemptionImageEntries, nowMillis)
    }

    init { refresh() }

    fun refresh() = performRefresh(retryDelaysMillis = emptyList())

    /** 锁屏解锁或切回前台时调用，对唤醒瞬间的短暂网络/SDK 竞态做有限退避重试。 */
    fun refreshOnResume() = performRefresh(retryDelaysMillis = resumeRetryDelaysMillis)

    private fun performRefresh(retryDelaysMillis: List<Long>) {
        if (_uiState.value.refreshing || _uiState.value.submitting) return
        _uiState.value = _uiState.value.copy(refreshing = true, error = null)
        viewModelScope.launch {
            val user = authRepository.observeCurrentUser().first()
            val child = user?.uid ?: authRepository.currentUserId
            val family = user?.familyId
            if (child.isNullOrBlank() || family.isNullOrBlank()) {
                childId = null
                familyId = null
                resetImageEntries()
                _uiState.value = _uiState.value.copy(
                    loading = false, refreshing = false,
                    snapshot = null, imageUrls = emptyMap(), redemptionImageUrls = emptyMap(), confirmation = null,
                    pendingRequestId = null, pendingRewardId = null,
                    error = "孩子或家庭信息暂不可用，请重新登录后重试"
                )
                return@launch
            }
            if (childId != null && (childId != child || familyId != family)) {
                resetImageEntries()
                _uiState.value = _uiState.value.copy(
                    snapshot = null, imageUrls = emptyMap(), redemptionImageUrls = emptyMap(), confirmation = null,
                    pendingRequestId = null, pendingRewardId = null
                )
            }
            childId = child
            familyId = family

            var attempt = 0
            while (true) {
                val result = rewardRepository.getRewardSnapshot(family, child)
                val snapshot = result.getOrNull()
                if (snapshot != null) {
                    retainAllImageEntries(family, snapshot, clockMillis())
                    val pendingConfirmed = _uiState.value.pendingRequestId?.let { id ->
                        snapshot.redemptions.any { it.id == id }
                    } == true
                    _uiState.value = _uiState.value.copy(
                        loading = false,
                        snapshot = snapshot,
                        imageUrls = imageEntries.mapValues { it.value.url },
                        redemptionImageUrls = redemptionImageEntries.mapValues { it.value.url },
                        error = null,
                        pendingRequestId = if (pendingConfirmed) null else _uiState.value.pendingRequestId,
                        pendingRewardId = if (pendingConfirmed) null else _uiState.value.pendingRewardId,
                        confirmation = if (pendingConfirmed) null else _uiState.value.confirmation,
                        feedback = if (pendingConfirmed) "兑换成功，星星已扣除" else _uiState.value.feedback
                    )
                    rewardRepository.requestPointsRefresh()
                    updateRewardImageUrls(family, snapshot)
                    _uiState.value = _uiState.value.copy(refreshing = false)
                    return@launch
                }

                val error = result.exceptionOrNull()
                if (error is CancellationException) throw error
                if (error is TaskSessionUnavailableException) {
                    // 根层 SessionRecoveryDialog 已接管恢复，避免叠加误导性错误提示。
                    _uiState.value = _uiState.value.copy(loading = false, refreshing = false, error = null)
                    return@launch
                }
                if (attempt < retryDelaysMillis.size) {
                    delay(retryDelaysMillis[attempt])
                    attempt++
                    continue
                }
                if (error != null) logError("星星银行读取奖励快照失败", error)
                _uiState.value = _uiState.value.copy(
                    loading = false, refreshing = false,
                    error = "奖励读取失败，请稍后重试；若持续失败，请反馈日志"
                )
                return@launch
            }
        }
    }

    fun clearForAccountSwitch() {
        childId = null
        familyId = null
        resetImageEntries()
        _uiState.value = RewardUiState()
    }

    fun confirmRedeem(rewardId: String) {
        val state = _uiState.value
        val snapshot = state.snapshot ?: return
        val reward = snapshot.rewards.firstOrNull { it.id == rewardId } ?: return
        if (!snapshot.isVisibleForRedemption(reward)) return
        if (state.submitting || state.error != null || (state.pendingRequestId != null && state.pendingRewardId != rewardId)) return
        if (reward.redemptionBlockReason(snapshot.balance, snapshot.unavailableOneTimeIds) != null) return
        _uiState.value = state.copy(confirmation = RewardConfirmation(RewardAction.REDEEM, rewardId, reward.title, reward.cost))
    }

    fun confirmUse(redemptionId: String) = confirmHeldAction(redemptionId, RewardAction.USE)
    fun confirmCancel(redemptionId: String) = confirmHeldAction(redemptionId, RewardAction.CANCEL)

    private fun confirmHeldAction(redemptionId: String, action: RewardAction) {
        val state = _uiState.value
        if (state.submitting || state.error != null || state.pendingRequestId != null) return
        val item = state.snapshot?.redemptions?.firstOrNull {
            it.id == redemptionId && it.status == RewardRedemptionStatus.HELD
        } ?: return
        _uiState.value = state.copy(confirmation = RewardConfirmation(action, item.id, item.title, item.cost))
    }

    fun dismissConfirmation() {
        if (!_uiState.value.submitting) _uiState.value = _uiState.value.copy(confirmation = null)
    }

    fun clearFeedback() { _uiState.value = _uiState.value.copy(feedback = null) }

    fun submit() {
        val state = _uiState.value
        val action = state.confirmation ?: return
        val child = childId ?: return
        val family = familyId ?: return
        if (state.submitting) return
        viewModelScope.launch {
            val requestId = if (action.action == RewardAction.REDEEM) {
                state.pendingRequestId ?: UUID.randomUUID().toString()
            } else null
            _uiState.value = _uiState.value.copy(
                submitting = true, error = null, feedback = null,
                pendingRequestId = requestId, pendingRewardId = if (requestId != null) action.id else null
            )
            val result = when (action.action) {
                RewardAction.REDEEM -> rewardRepository.redeemReward(action.id, child, requestId!!)
                RewardAction.CANCEL -> rewardRepository.cancelRewardRedemption(action.id, child)
                RewardAction.USE -> rewardRepository.useRewardRedemption(action.id, child)
            }
            if (result.exceptionOrNull() is TaskSessionUnavailableException) {
                _uiState.value = _uiState.value.copy(submitting = false)
                return@launch
            }
            // 成功和超时都重新读取服务端事实；网络结果不明时保留同一个兑换请求 ID。
            val snapshotResult = rewardRepository.getRewardSnapshot(family, child)
            if (snapshotResult.exceptionOrNull() is TaskSessionUnavailableException) {
                _uiState.value = _uiState.value.copy(submitting = false)
                return@launch
            }
            val snapshot = snapshotResult.getOrNull()
            val redeemed = requestId != null && snapshot?.redemptions?.any { it.id == requestId } == true
            val actionApplied = when (action.action) {
                RewardAction.REDEEM -> redeemed
                RewardAction.CANCEL -> snapshot?.redemptions?.firstOrNull { it.id == action.id }?.status == RewardRedemptionStatus.CANCELLED
                RewardAction.USE -> snapshot?.redemptions?.firstOrNull { it.id == action.id }?.status == RewardRedemptionStatus.USED
            }
            if (snapshot != null) rewardRepository.requestPointsRefresh()
            if (snapshot != null) {
                retainAllImageEntries(family, snapshot, clockMillis())
            }
            _uiState.value = _uiState.value.copy(
                submitting = false,
                snapshot = snapshot ?: _uiState.value.snapshot,
                imageUrls = if (snapshot != null) imageEntries.mapValues { it.value.url } else _uiState.value.imageUrls,
                redemptionImageUrls = if (snapshot != null) {
                    redemptionImageEntries.mapValues { it.value.url }
                } else {
                    _uiState.value.redemptionImageUrls
                },
                confirmation = if (snapshot != null && actionApplied) null else action,
                pendingRequestId = if (action.action == RewardAction.REDEEM && !redeemed) requestId else null,
                pendingRewardId = if (action.action == RewardAction.REDEEM && !redeemed) action.id else null,
                feedback = if (snapshot != null && actionApplied) when (action.action) {
                    RewardAction.REDEEM -> "兑换成功，星星已扣除"
                    RewardAction.CANCEL -> "兑换已取消，${action.cost} 颗星星已退回"
                    RewardAction.USE -> "已标记为使用，记录已更新"
                } else null,
                error = if (snapshot == null) "操作结果暂无法确认，请刷新或使用同一请求重试" else if (!actionApplied) {
                    rewardFailureMessage(result.exceptionOrNull()?.message)
                } else null
            )
            if (snapshot != null) {
                updateRewardImageUrls(family, snapshot)
            }
        }
    }

    private fun needsSigning(
        target: ImageTarget,
        family: String,
        entries: Map<String, RewardImageEntry>,
        nowMillis: Long
    ): Boolean = !target.imagePath.isNullOrBlank() &&
        target.familyId == family &&
        (entries[target.key]?.let { it.path == target.imagePath && nowMillis - it.signedAtMillis < IMAGE_URL_RESIGN_MILLIS } != true)

    private fun mergeSignedEntries(
        retained: Map<String, RewardImageEntry>,
        targets: List<ImageTarget>,
        family: String,
        signedByPath: Map<String, String>,
        signedAtMillis: Long
    ): Map<String, RewardImageEntry> = retained + targets.mapNotNull { target ->
        val path = target.imagePath ?: return@mapNotNull null
        val url = signedByPath[path] ?: return@mapNotNull null
        target.key to RewardImageEntry(family, path, url, signedAtMillis)
    }.toMap()

    private suspend fun updateRewardImageUrls(family: String, snapshot: RewardSnapshot) {
        val now = clockMillis()
        val rewardTargetsNeedingSign = snapshot.rewards
            .map { ImageTarget(it.id, it.familyId, it.imagePath) }
            .filter { needsSigning(it, family, imageEntries, now) }
        val redemptionTargetsNeedingSign = redemptionImageTargets(snapshot)
            .filter { needsSigning(it, family, redemptionImageEntries, now) }
        val allNeedingSign = rewardTargetsNeedingSign + redemptionTargetsNeedingSign
        if (allNeedingSign.isEmpty()) return

        val distinctPaths = allNeedingSign.mapNotNull { it.imagePath?.takeIf(String::isNotBlank) }.distinct()
        val signedByPath = resolveSignedUrlsByPath(family, distinctPaths, rewardRepository::createRewardImageUrl)
        if (_uiState.value.snapshot !== snapshot || familyId != family) return
        val signedAt = clockMillis()
        imageEntries = mergeSignedEntries(
            retained = retainRewardImageEntries(family, snapshot, imageEntries, signedAt),
            targets = rewardTargetsNeedingSign,
            family = family,
            signedByPath = signedByPath,
            signedAtMillis = signedAt
        )
        redemptionImageEntries = mergeSignedEntries(
            retained = retainRedemptionImageEntries(family, snapshot, redemptionImageEntries, signedAt),
            targets = redemptionTargetsNeedingSign,
            family = family,
            signedByPath = signedByPath,
            signedAtMillis = signedAt
        )
        _uiState.value = _uiState.value.copy(
            imageUrls = imageEntries.mapValues { it.value.url },
            redemptionImageUrls = redemptionImageEntries.mapValues { it.value.url }
        )
    }
}

internal suspend fun resolveSignedUrlsByPath(
    family: String,
    paths: List<String>,
    sign: suspend (String, String) -> Result<String>
): Map<String, String> = coroutineScope {
    paths.distinct().map { path ->
        async {
            val url = try {
                sign(family, path).getOrNull()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            url?.let { path to it }
        }
    }.awaitAll().filterNotNull().toMap()
}

internal suspend fun resolveImageUrlsByTarget(
    family: String,
    targets: List<ImageTarget>,
    sign: suspend (String, String) -> Result<String>
): Map<String, String> {
    val validTargets = targets.mapNotNull { target ->
        val path = target.imagePath?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        if (target.familyId != family) return@mapNotNull null
        target.key to path
    }
    if (validTargets.isEmpty()) return emptyMap()
    val signedByPath = resolveSignedUrlsByPath(family, validTargets.map { it.second }, sign)
    return validTargets.mapNotNull { (key, path) ->
        signedByPath[path]?.let { key to it }
    }.toMap()
}

internal suspend fun resolveRewardImageUrls(
    family: String,
    snapshot: RewardSnapshot,
    sign: suspend (String, String) -> Result<String>
): Map<String, String> = resolveImageUrlsByTarget(
    family = family,
    targets = snapshot.rewards.map { ImageTarget(it.id, it.familyId, it.imagePath) },
    sign = sign
)

internal suspend fun resolveRedemptionImageUrls(
    family: String,
    snapshot: RewardSnapshot,
    sign: suspend (String, String) -> Result<String>
): Map<String, String> = resolveImageUrlsByTarget(
    family = family,
    targets = redemptionImageTargets(snapshot),
    sign = sign
)
