package com.lemonkids.shared.repository.impl

import com.lemonkids.shared.model.ChildLiteracySettings
import com.lemonkids.shared.model.LiteracySettingsRules
import com.lemonkids.shared.repository.LiteracySettingsRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

class LiteracySettingsReadFailed : Exception("读取认字参数设置失败，请检查网络或服务配置后重试")
class LiteracySettingsSaveFailed : Exception("保存认字参数设置失败，请检查网络或登录状态后重试")
class LiteracySettingsInvalidValue : IllegalArgumentException("每组字数需为 1～99 的整数")
class LiteracySettingsUnavailable : Exception("服务端未返回认字参数设置")

@Serializable
private data class GetChildLiteracySettingsParams(
    @SerialName("p_child_id") val childId: String
)

@Serializable
private data class SetChildLiteracyGroupSizeParams(
    @SerialName("p_child_id") val childId: String,
    @SerialName("p_daily_group_size") val dailyGroupSize: Int
)

@Singleton
class SupabaseLiteracySettingsRepository @Inject constructor(
    private val supabase: SupabaseClient
) : LiteracySettingsRepository {
    private val postgrest get() = supabase.pluginManager.getPlugin(Postgrest)

    override suspend fun getSettings(childId: String): Result<ChildLiteracySettings> = try {
        require(childId.isNotBlank()) { "孩子 ID 不能为空" }
        Result.success(
            postgrest.rpc("get_child_literacy_settings", GetChildLiteracySettingsParams(childId))
                .decodeList<ChildLiteracySettings>()
                .firstOrNull()
                ?: throw LiteracySettingsUnavailable()
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(if (error is LiteracySettingsUnavailable) error else LiteracySettingsReadFailed())
    }

    override suspend fun setDailyGroupSize(
        childId: String,
        dailyGroupSize: Int
    ): Result<ChildLiteracySettings> {
        if (childId.isBlank() || !LiteracySettingsRules.isValidGroupSize(dailyGroupSize)) {
            return Result.failure(LiteracySettingsInvalidValue())
        }
        return try {
            Result.success(
                postgrest.rpc(
                    "set_child_literacy_group_size",
                    SetChildLiteracyGroupSizeParams(childId, dailyGroupSize)
                )
                    .decodeList<ChildLiteracySettings>()
                    .firstOrNull()
                    ?: throw LiteracySettingsUnavailable()
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(LiteracySettingsSaveFailed())
        }
    }
}
