package com.lemonkids.shared.repository.impl

import com.lemonkids.shared.auth.TaskSessionGuard
import com.lemonkids.shared.model.ChildPomodoroSettings
import com.lemonkids.shared.model.ChildPomodoroSettingsRow
import com.lemonkids.shared.repository.PomodoroSettingsRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

class PomodoroSettingsReadFailed : Exception("读取番茄钟提醒音乐设置失败，请检查网络或服务配置后重试")
class PomodoroSettingsSaveFailed : Exception("保存番茄钟提醒音乐设置失败，请检查网络或登录状态后重试")
class PomodoroSettingsUnavailable : Exception("服务端未返回番茄钟提醒音乐设置")

@Singleton
class SupabasePomodoroSettingsRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val sessionGuard: TaskSessionGuard
) : PomodoroSettingsRepository {
    private val postgrest get() = supabase.pluginManager.getPlugin(Postgrest)

    override suspend fun getSettings(childId: String): Result<ChildPomodoroSettings> = try {
        require(childId.isNotBlank()) { "孩子 ID 不能为空" }
        val params = buildJsonObject {
            put("p_child_id", childId)
        }
        val row = sessionGuard.execute(childId) {
            postgrest.rpc("get_child_pomodoro_settings", params)
                .decodeList<ChildPomodoroSettingsRow>()
                .firstOrNull()
                ?: throw PomodoroSettingsUnavailable()
        }
        Result.success(row.toDomain())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(if (error is PomodoroSettingsUnavailable) error else PomodoroSettingsReadFailed())
    }

    override suspend fun setAlertMusic(
        childId: String,
        musicId: String?
    ): Result<ChildPomodoroSettings> {
        if (childId.isBlank()) {
            return Result.failure(IllegalArgumentException("孩子 ID 不能为空"))
        }
        return try {
            val cleanMusicId = musicId?.trim()?.takeIf { it.isNotEmpty() }
            val params = buildJsonObject {
                put("p_child_id", childId)
                put("p_music_id", cleanMusicId?.let(::JsonPrimitive) ?: JsonNull)
            }
            val row = postgrest.rpc("set_child_pomodoro_alert_music", params)
                .decodeList<ChildPomodoroSettingsRow>()
                .firstOrNull()
                ?: throw PomodoroSettingsUnavailable()
            Result.success(row.toDomain())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(if (error is PomodoroSettingsUnavailable) error else PomodoroSettingsSaveFailed())
        }
    }
}
