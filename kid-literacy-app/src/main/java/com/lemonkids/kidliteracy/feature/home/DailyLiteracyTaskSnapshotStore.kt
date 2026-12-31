package com.lemonkids.kidliteracy.feature.home

import android.content.Context
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.LiteracySettingsRules
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import com.lemonkids.kidliteracy.feature.recognized.chinaTodayDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 首页当天的识字任务。
 *
 * 任务在当天第一次取得候选字时落盘，之后即使服务端的 learned_at 变化，也继续
 * 使用这一份字、词、句和顺序。逐次朗读次数仍由 LiteracyPracticeProgressStore 管理；
 * 这里仅保留任务本身及已成功转入字库的标记，以便回到首页或重启应用后仍能展示原任务。
 */
@Singleton
class DailyLiteracyTaskSnapshotStore internal constructor(context: Context, private val todayProvider: () -> LocalDate) {
    @Inject constructor(@ApplicationContext context: Context) : this(context, ::chinaTodayDate)

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 返回本机已有的当天快照，供首次升级时迁入服务端或网络失败时离线回退。
     *
     * 上限按家长端设置的当日生效字数（1～99，默认 6）动态裁剪；严格次日生效
     * 保证同一天内该值不变，因此本机快照不会在当天被二次改字数。
     */
    fun getToday(childId: String, maxCharacters: Int? = null): DailyLiteracyTaskSnapshot? {
        if (childId.isBlank()) return null
        val snapshot = read(childId)?.takeIf { it.date == today() } ?: return null
        return if (maxCharacters == null) snapshot else snapshot.limitCharacters(maxCharacters)
    }

    /**
     * 将服务端当天快照写入本机缓存。教学内容和顺序由服务端固定，完成标记仍保留，
     * 以免完成接口已成功、首页刷新前出现闪回。
     *
     * 服务端 RPC 已按当日生效字数选字，这里不再按旧常量 6 硬截断，
     * 仅以 [LiteracySettingsRules.MAX_GROUP_SIZE]（99）作安全边界防御。
     */
    fun replaceToday(
        childId: String,
        characters: List<ChildLiteracyCharacter>
    ): DailyLiteracyTaskSnapshot? {
        if (childId.isBlank()) return null
        if (characters.isEmpty()) {
            preferences.edit().remove(key(childId)).apply()
            return null
        }
        val displayedCharacters = characters.take(LiteracySettingsRules.MAX_GROUP_SIZE)
        val displayedIds = displayedCharacters.map { it.id }.toSet()
        // 本机完成标记只能覆盖当前 Pad；另一台 Pad 完成后，服务端返回的 learned_at
        // 才是跨设备的完成事实。两者合并后，B Pad 不会把同一批已完成字恢复成未完成。
        val completedIds = (
            getToday(childId)?.completedCharacterIds.orEmpty() +
                displayedCharacters.filter { it.learnedAt != null }.map { it.id }
            ).intersect(displayedIds)
        return DailyLiteracyTaskSnapshot(
            date = today(),
            characters = displayedCharacters,
            completedCharacterIds = completedIds
        ).also { write(childId, it) }
    }

    /** 网络不可用时的本地回退；正常路径应由服务端快照决定当天选字。 */
    fun getOrCreate(
        childId: String,
        candidates: List<ChildLiteracyCharacter>,
        maxCharacters: Int? = null
    ): DailyLiteracyTaskSnapshot? {
        if (childId.isBlank()) return null
        val today = today()
        getToday(childId)?.let { snapshot ->
            return snapshot.limitCharacters(maxCharacters)
        }
        if (candidates.isEmpty()) return null

        return DailyLiteracyTaskSnapshot(
            date = today,
            characters = candidates.take(LiteracySettingsRules.sanitizeGroupSize(maxCharacters))
        ).also { write(childId, it) }
    }

    /** 标记只作用于今天已冻结的任务，避免异步完成结果污染次日任务。 */
    fun markCompleted(childId: String, literacyCharacterId: String): DailyLiteracyTaskSnapshot? {
        val snapshot = read(childId)?.takeIf { it.date == today() } ?: return null
        if (literacyCharacterId !in snapshot.characters.map { it.id }) return snapshot
        if (literacyCharacterId in snapshot.completedCharacterIds) return snapshot

        return snapshot.copy(
            completedCharacterIds = snapshot.completedCharacterIds + literacyCharacterId
        ).also { write(childId, it) }
    }

    private fun read(childId: String): DailyLiteracyTaskSnapshot? = runCatching {
        preferences.getString(key(childId), null)?.let { raw ->
            json.decodeFromString<DailyLiteracyTaskSnapshot>(raw)
        }
    }.getOrNull()

    private fun write(childId: String, snapshot: DailyLiteracyTaskSnapshot) {
        preferences.edit().putString(key(childId), json.encodeToString(snapshot)).apply()
    }

    private fun key(childId: String) = "v1:$childId"

    internal fun today(): String = todayProvider().toString()

    private companion object {
        const val PREFERENCES_NAME = "lemonkids_daily_literacy_task_snapshot"
    }
}

@Serializable
data class DailyLiteracyTaskSnapshot(
    val date: String,
    val characters: List<ChildLiteracyCharacter>,
    val completedCharacterIds: Set<String> = emptySet()
)

/**
 * 按当日生效字数裁剪本机快照；已完成的字始终保留，避免离线回退时
 * 把当天已收录的字从学习纸上抹掉（完成数可能大于当前上限）。
 */
private fun DailyLiteracyTaskSnapshot.limitCharacters(maxCharacters: Int?): DailyLiteracyTaskSnapshot {
    val limit = LiteracySettingsRules.sanitizeGroupSize(maxCharacters)
    val effectiveLimit = maxOf(limit, completedCharacterIds.size)
    val displayedCharacters = characters.take(effectiveLimit)
    return copy(
        characters = displayedCharacters,
        completedCharacterIds = completedCharacterIds.intersect(displayedCharacters.map { it.id }.toSet())
    )
}
