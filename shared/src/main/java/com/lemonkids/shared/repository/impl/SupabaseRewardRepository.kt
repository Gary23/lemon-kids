package com.lemonkids.shared.repository.impl

import android.util.Log
import com.lemonkids.shared.auth.RewardSessionGuard
import com.lemonkids.shared.model.ChildPointsSummary
import com.lemonkids.shared.model.PointAdjustmentResult
import com.lemonkids.shared.model.PointAdjustmentRules
import com.lemonkids.shared.model.PointRecord
import com.lemonkids.shared.model.Reward
import com.lemonkids.shared.model.RewardRedemption
import com.lemonkids.shared.model.RewardSnapshot
import com.lemonkids.shared.model.RewardSourcePlatforms
import com.lemonkids.shared.model.User
import com.lemonkids.shared.model.UserRole
import com.lemonkids.shared.repository.RewardRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.Storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

@Serializable
private data class RewardCreate(
    @SerialName("family_id") val familyId: String,
    val title: String,
    val cost: Int,
    val repeatable: Boolean,
    @SerialName("is_active") val isActive: Boolean,
    val description: String?,
    @SerialName("cover_key") val coverKey: String,
    @SerialName("image_path") val imagePath: String?,
    @SerialName("is_featured") val isFeatured: Boolean,
    @SerialName("product_url") val productUrl: String?,
    @SerialName("source_platform") val sourcePlatform: String?
)

@Serializable
private data class RewardUpdate(
    val title: String,
    val cost: Int,
    val repeatable: Boolean,
    val description: String?,
    @SerialName("cover_key") val coverKey: String,
    @SerialName("image_path") val imagePath: String?,
    @SerialName("is_featured") val isFeatured: Boolean,
    @SerialName("product_url") val productUrl: String?,
    @SerialName("source_platform") val sourcePlatform: String?
)

@Serializable
private data class UnavailableRewardId(@SerialName("reward_id") val rewardId: String)

@Serializable
private data class DeleteRewardResult(
    @SerialName("deleted_image_path") val deletedImagePath: String? = null
)

@Singleton
class SupabaseRewardRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val rewardSessionGuard: RewardSessionGuard
) : RewardRepository {

    private val postgrest get() = supabase.pluginManager.getPlugin(Postgrest)
    private val storage get() = supabase.pluginManager.getPlugin(Storage)
    private val pointsRefreshEvents = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)

    override fun observeRewards(familyId: String): Flow<List<Reward>> = callbackFlow {
        suspend fun fetch() {
            try {
                val rewards = postgrest.from("rewards").select {
                    filter {
                        eq("family_id", familyId)
                        eq("is_active", true)
                        filter("deleted_at", FilterOperator.IS, "null")
                    }
                }.decodeList<Reward>()
                trySend(rewards)
            } catch (_: Exception) {}
        }
        fetch()
        while (true) { delay(300_000); fetch() }
    }

    override suspend fun getAllRewards(familyId: String): Result<List<Reward>> = runCatching {
        require(familyId.isNotBlank()) { "家庭信息不能为空" }
        postgrest.from("rewards").select {
            filter {
                eq("family_id", familyId)
                filter("deleted_at", FilterOperator.IS, "null")
            }
            order("created_at", Order.DESCENDING)
        }.decodeList<Reward>()
    }

    override suspend fun createReward(reward: Reward): Result<String> = runCatching {
        require(reward.familyId.isNotBlank()) { "家庭信息不能为空" }
        val normalizedUrl = RewardSourcePlatforms.normalizeUrl(reward.productUrl)
        val normalizedPlatform = RewardSourcePlatforms.normalizePlatform(normalizedUrl, reward.sourcePlatform)
        postgrest.from("rewards").insert(
            RewardCreate(
                familyId = reward.familyId,
                title = reward.title.trim(),
                cost = reward.cost,
                repeatable = reward.repeatable,
                isActive = reward.isActive,
                description = reward.description?.trim()?.takeIf { it.isNotEmpty() },
                coverKey = reward.coverKey,
                imagePath = reward.imagePath?.also { validateImagePath(reward.familyId, it) },
                isFeatured = reward.isFeatured,
                productUrl = normalizedUrl,
                sourcePlatform = normalizedPlatform
            )
        ) { select() }.decodeSingle<Reward>().id
    }

    override suspend fun updateReward(reward: Reward): Result<Unit> = runCatching {
        require(reward.id.isNotBlank() && reward.familyId.isNotBlank()) { "奖励或家庭信息不能为空" }
        val normalizedUrl = RewardSourcePlatforms.normalizeUrl(reward.productUrl)
        val normalizedPlatform = RewardSourcePlatforms.normalizePlatform(normalizedUrl, reward.sourcePlatform)
        postgrest.from("rewards").update(
            RewardUpdate(
                title = reward.title.trim(),
                cost = reward.cost,
                repeatable = reward.repeatable,
                description = reward.description?.trim()?.takeIf { it.isNotEmpty() },
                coverKey = reward.coverKey,
                imagePath = reward.imagePath?.also { validateImagePath(reward.familyId, it) },
                isFeatured = reward.isFeatured,
                productUrl = normalizedUrl,
                sourcePlatform = normalizedPlatform
            )
        ) {
            filter {
                eq("id", reward.id)
                eq("family_id", reward.familyId)
                filter("deleted_at", FilterOperator.IS, "null")
            }
            select()
        }.decodeSingle<Reward>()
        Unit
    }

    override suspend fun uploadRewardImage(familyId: String, jpegBytes: ByteArray): Result<String> = runCatching {
        require(runCatching { UUID.fromString(familyId) }.isSuccess) { "家庭信息无效" }
        require(jpegBytes.size in 1..MAX_IMAGE_BYTES) { "图片不能超过 5 MB" }
        require(jpegBytes.size >= 3 && jpegBytes[0] == 0xff.toByte() && jpegBytes[1] == 0xd8.toByte()) {
            "仅支持 JPEG 图片"
        }
        val path = "$familyId/${UUID.randomUUID()}.jpg"
        storage.from(IMAGE_BUCKET).upload(path = path, data = jpegBytes)
        path
    }

    private suspend fun canDeleteRewardImage(imagePath: String): Boolean =
        postgrest.rpc(
            function = "can_delete_reward_image",
            parameters = buildJsonObject { put("p_path", imagePath) }
        ).decodeAs()

    override suspend fun deleteRewardImage(familyId: String, imagePath: String): Result<Unit> {
        return try {
            validateImagePath(familyId, imagePath)
            if (!canDeleteRewardImage(imagePath)) {
                return Result.success(Unit)
            }
            storage.from(IMAGE_BUCKET).delete(listOf(imagePath))
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override suspend fun createRewardImageUrl(familyId: String, imagePath: String): Result<String> = runCatching {
        validateImagePath(familyId, imagePath)
        storage.from(IMAGE_BUCKET).createSignedUrl(imagePath, 10.minutes)
    }

    private fun validateImagePath(familyId: String, imagePath: String) {
        require(runCatching { UUID.fromString(familyId) }.isSuccess &&
            imagePath.matches(Regex("^${Regex.escape(familyId)}/[0-9a-fA-F-]{36}\\.jpg$")) &&
            runCatching { UUID.fromString(imagePath.substringAfter('/').removeSuffix(".jpg")) }.isSuccess
        ) { "奖励图片路径与家庭不匹配" }
    }

    override suspend fun setRewardActive(rewardId: String, familyId: String, active: Boolean): Result<Unit> = runCatching {
        require(rewardId.isNotBlank() && familyId.isNotBlank()) { "奖励或家庭信息不能为空" }
        postgrest.from("rewards").update(mapOf("is_active" to active)) {
            filter {
                eq("id", rewardId)
                eq("family_id", familyId)
                filter("deleted_at", FilterOperator.IS, "null")
            }
            select()
        }.decodeSingle<Reward>()
        Unit
    }

    override suspend fun deleteReward(rewardId: String, familyId: String): Result<String?> {
        if (rewardId.isBlank() || familyId.isBlank()) {
            return Result.failure(IllegalArgumentException("奖励或家庭信息不能为空"))
        }
        return try {
            val params = buildJsonObject {
                put("p_reward_id", rewardId)
            }
            val result = postgrest.rpc("delete_reward", params)
                .decodeList<DeleteRewardResult>()
                .firstOrNull()
            Result.success(result?.deletedImagePath?.takeIf { it.isNotBlank() })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("RewardRepository", "删除奖励失败", error)
            Result.failure(error)
        }
    }

    override suspend fun getRewardSnapshot(familyId: String, childId: String): Result<RewardSnapshot> {
        var stage = "校验家庭与孩子"
        return try {
            require(familyId.isNotBlank() && childId.isNotBlank()) { "家庭或孩子信息不能为空" }
            val snapshot = rewardSessionGuard.execute(childId) {
                stage = "读取孩子信息"
                val user = postgrest.from("users").select {
                    filter { eq("uid", childId) }
                }.decodeSingle<User>()
                require(user.uid == childId && user.familyId == familyId) { "当前孩子不属于该家庭" }
                stage = "读取家庭奖励"
                val rewards = postgrest.from("rewards").select {
                    filter {
                        eq("family_id", familyId)
                        eq("is_active", true)
                        filter("deleted_at", FilterOperator.IS, "null")
                    }
                    order("created_at", Order.DESCENDING)
                }.decodeList<Reward>()
                val redemptions = mutableListOf<RewardRedemption>()
                var offset = 0L
                stage = "读取兑换记录"
                do {
                    val page = postgrest.from("reward_redemptions").select {
                        filter { eq("child_id", childId) }
                        order("redeemed_at", Order.DESCENDING)
                        order("id", Order.DESCENDING)
                        range(offset, offset + 999)
                    }.decodeList<RewardRedemption>()
                    redemptions += page
                    offset += page.size
                } while (page.size == 1000)
                stage = "读取一次性奖励名额"
                val unavailable = postgrest.rpc(
                    "get_unavailable_one_time_rewards", mapOf("p_family_id" to familyId)
                ).decodeList<UnavailableRewardId>().map { it.rewardId }.toSet()
                stage = "读取本月任务收益"
                val monthlyEarned: Int = postgrest.rpc(
                    "get_monthly_task_points", mapOf("p_child_id" to childId)
                ).decodeAs()
                val legacy = mutableListOf<PointRecord>()
                offset = 0L
                stage = "读取旧版兑换流水"
                do {
                    val page = postgrest.from("point_records").select {
                        filter { eq("child_id", childId); eq("type", "reward_redeem"); filter("related_redemption_id", FilterOperator.IS, "null") }
                        order("timestamp", Order.DESCENDING)
                        order("id", Order.DESCENDING)
                        range(offset, offset + 999)
                    }.decodeList<PointRecord>()
                    legacy += page
                    offset += page.size
                } while (page.size == 1000)
                RewardSnapshot(rewards, redemptions, unavailable, legacy, user.totalPoints, monthlyEarned)
            }
            Result.success(snapshot)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("RewardRepository", "读取奖励快照失败，阶段：$stage", error)
            Result.failure(error)
        }
    }

    override suspend fun getChildPointsSummary(childId: String): Result<ChildPointsSummary> {
        if (childId.isBlank()) return Result.failure(IllegalArgumentException("孩子信息不能为空"))
        var stage = "读取孩子余额"
        return try {
            val user = postgrest.from("users").select {
                filter { eq("uid", childId) }
            }.decodeSingle<User>()
            require(user.uid == childId && user.role == UserRole.CHILD) { "未找到对应的孩子账号" }

            stage = "读取本月累计星星"
            val monthlyPoints: Int = postgrest.rpc(
                function = "get_monthly_task_points",
                parameters = buildJsonObject { put("p_child_id", childId) }
            ).decodeAs()

            stage = "读取最近星星流水"
            val records = postgrest.from("point_records").select {
                filter { eq("child_id", childId) }
                order("timestamp", Order.DESCENDING)
                order("id", Order.DESCENDING)
                limit(POINT_RECORD_LIMIT)
            }.decodeList<PointRecord>()

            Result.success(
                ChildPointsSummary(
                    childId = childId,
                    balance = user.totalPoints,
                    monthlyPoints = monthlyPoints,
                    records = records
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("RewardRepository", "读取星星汇总失败，阶段：$stage", error)
            Result.failure(error)
        }
    }

    override suspend fun adjustChildPoints(
        childId: String,
        amount: Int,
        reason: String?
    ): Result<PointAdjustmentResult> {
        if (childId.isBlank()) {
            return Result.failure(IllegalArgumentException("孩子信息不能为空"))
        }
        if (!PointAdjustmentRules.isValidSignedAmount(amount)) {
            return Result.failure(IllegalArgumentException("单次调整星星数量须在 1～99 之间"))
        }
        if (!PointAdjustmentRules.isValidReason(reason)) {
            return Result.failure(IllegalArgumentException("调整原因不能超过 100 字"))
        }
        val normalizedReason = PointAdjustmentRules.normalizeReason(reason)
        val params = buildJsonObject {
            put("p_child_id", childId)
            put("p_amount", amount)
            put("p_reason", normalizedReason?.let(::JsonPrimitive) ?: JsonNull)
        }
        return try {
            val result = postgrest.rpc("adjust_child_points", params)
                .decodeList<PointAdjustmentResult>()
                .firstOrNull()
                ?: throw IllegalStateException("服务端未返回星星调整结果")
            requestPointsRefresh()
            Result.success(result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("RewardRepository", "调整孩子星星失败", error)
            Result.failure(error)
        }
    }

    override suspend fun redeemReward(rewardId: String, childId: String, requestId: String): Result<Unit> =
        guardChildAction(childId) {
            postgrest.rpc(
                function = "redeem_reward",
                parameters = mapOf(
                    "p_reward_id" to rewardId,
                    "p_child_id" to childId,
                    "p_request_id" to requestId
                )
            )
            requestPointsRefresh()
        }

    override suspend fun cancelRewardRedemption(redemptionId: String, childId: String): Result<Unit> =
        guardChildAction(childId) {
            postgrest.rpc("cancel_reward_redemption", mapOf("p_redemption_id" to redemptionId, "p_child_id" to childId))
            requestPointsRefresh()
        }

    override suspend fun useRewardRedemption(redemptionId: String, childId: String): Result<Unit> =
        guardChildAction(childId) {
            postgrest.rpc("use_reward_redemption", mapOf("p_redemption_id" to redemptionId, "p_child_id" to childId))
            requestPointsRefresh()
        }

    private suspend inline fun guardChildAction(childId: String, crossinline block: suspend () -> Unit): Result<Unit> =
        try {
            rewardSessionGuard.execute(childId) { block() }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }

    override fun requestPointsRefresh() { pointsRefreshEvents.tryEmit(Unit) }

    override fun observePointRecords(childId: String): Flow<List<PointRecord>> = callbackFlow {
        suspend fun fetch() {
            try {
                val records = postgrest.from("point_records").select {
                    filter { eq("child_id", childId) }
                    order("timestamp", Order.DESCENDING)
                    limit(50)
                }.decodeList<PointRecord>()
                trySend(records)
            } catch (_: Exception) {}
        }
        fetch()
        while (true) { delay(300_000); fetch() }
    }

    override fun getCurrentPoints(childId: String): Flow<Int> = callbackFlow {
        suspend fun fetch() {
            try {
                val user = postgrest.from("users").select {
                    filter { eq("uid", childId) }
                }.decodeSingle<User>()
                trySend(user.totalPoints)
            } catch (_: Exception) {}
        }
        fetch()
        launch { pointsRefreshEvents.collect { fetch() } }
        launch { while (true) { delay(300_000); fetch() } }
        awaitClose { }
    }

    companion object {
        private const val IMAGE_BUCKET = "reward-images"
        private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
        private const val POINT_RECORD_LIMIT = 50L
    }
}
