package com.lemonkids.kidliteracy.feature.home

import android.content.Context
import com.lemonkids.kidliteracy.feature.recognized.LITERACY_CHINA_ZONE
import com.lemonkids.shared.model.RecognizedCharacter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 首页当天已认识 3 组快照。
 *
 * 按“孩子 + 北京时间日期”保存当天已确定的已认识分组结构。
 * 当天任一分组已有读完字时锁定沿用此快照；3 组都无读完字或跨北京零点后才重新按日期分组。
 */
@Singleton
class DailyRecognizedGroupSnapshotStore internal constructor(
    context: Context,
    private val todayProvider: () -> LocalDate
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context = context,
        todayProvider = { LocalDate.now(LITERACY_CHINA_ZONE) }
    )

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )
    private val json = Json { ignoreUnknownKeys = true }

    fun getToday(childId: String): List<LiteracyCharacterGroup>? =
        readTodaySnapshot(childId)?.toGroups()

    private fun readTodaySnapshot(childId: String): DailyRecognizedGroupSnapshot? {
        if (childId.isBlank()) return null
        val snapshot = read(childId) ?: return null
        val today = todayProvider().toString()
        if (snapshot.date != today) {
            // 跨北京零点后自动失效，避免复用昨天的已认识分组锁定状态。
            clearToday(childId)
            return null
        }
        return snapshot
    }

    private fun DailyRecognizedGroupSnapshot.toGroups(): List<LiteracyCharacterGroup>? =
        groups
            .sortedBy { it.groupNumber }
            .mapNotNull { entry ->
                if (entry.characters.isEmpty()) return@mapNotNull null
                LiteracyCharacterGroup(
                    type = LiteracyGroupType.KNOWN,
                    groupNumber = entry.groupNumber,
                    recognizedDates = entry.recognizedDates.mapNotNull { raw ->
                        runCatching { LocalDate.parse(raw) }.getOrNull()
                    },
                    characters = entry.characters.map { it.character },
                    recognizedCharacters = entry.characters,
                    // 已认识主字统一为 1 遍，读取当天升级前的旧快照（原存 2）时一并归一化。
                    recognizedCharacterRequiredReadings = 1
                )
            }
            .takeIf { it.isNotEmpty() }

    internal fun preservesOrder(childId: String) = read(childId)?.let {
        it.date == todayProvider().toString() && it.preserveOrder
    } == true

    fun replaceToday(childId: String, groups: List<LiteracyCharacterGroup>, preserveOrder: Boolean = false) =
        replaceForDate(childId, todayProvider().toString(), groups, preserveOrder)

    internal fun replaceForDate(
        childId: String,
        date: String,
        groups: List<LiteracyCharacterGroup>,
        preserveOrder: Boolean = false
    ) {
        if (childId.isBlank()) return
        val knownGroups = groups.filter { it.isKnown && it.recognizedCharacters.isNotEmpty() }
        if (knownGroups.isEmpty()) {
            clearToday(childId)
            return
        }
        val snapshot = DailyRecognizedGroupSnapshot(
            date = date,
            preserveOrder = preserveOrder,
            groups = knownGroups.map { group ->
                DailyRecognizedGroupEntry(
                    groupNumber = group.groupNumber,
                    recognizedDates = group.recognizedDates.map(LocalDate::toString),
                    requiredReadings = group.recognizedCharacterRequiredReadings,
                    characters = group.recognizedCharacters
                )
            }
        )
        write(childId, snapshot)
    }

    fun clearToday(childId: String) {
        if (childId.isBlank()) return
        preferences.edit().remove(key(childId)).apply()
    }

    /** 命中当日快照时，按裁剪前的分组判定完成态，并保留已锁定的分组顺序。 */
    fun removeCharacter(
        childId: String,
        recognizedCharacterId: String,
        hasCompletedBeforeRemoval: (List<LiteracyCharacterGroup>) -> Boolean = { false }
    ) {
        if (recognizedCharacterId.isBlank()) return
        val snapshot = readTodaySnapshot(childId) ?: return
        val existing = snapshot.toGroups() ?: return
        if (existing.none { group -> group.recognizedCharacters.any { it.id == recognizedCharacterId } }) return
        val updated = existing.mapNotNull { group ->
            val remaining = group.recognizedCharacters.filterNot { it.id == recognizedCharacterId }
            remaining.takeIf { it.isNotEmpty() }?.let {
                group.copy(
                    characters = it.map(RecognizedCharacter::character),
                    recognizedCharacters = it
                )
            }
        }
        if (updated.isEmpty()) {
            clearToday(childId)
        } else {
            val hasCompleted = hasCompletedBeforeRemoval(existing)
            replaceForDate(childId, snapshot.date, updated, snapshot.preserveOrder || hasCompleted)
        }
    }

    private fun read(childId: String): DailyRecognizedGroupSnapshot? = runCatching {
        preferences.getString(key(childId), null)?.let { raw ->
            json.decodeFromString<DailyRecognizedGroupSnapshot>(raw)
        }
    }.getOrNull()

    private fun write(childId: String, snapshot: DailyRecognizedGroupSnapshot) {
        preferences.edit().putString(key(childId), json.encodeToString(snapshot)).apply()
    }

    private fun key(childId: String) = "v1:$childId"

    private companion object {
        const val PREFERENCES_NAME = "lemonkids_daily_recognized_group_snapshot"
    }
}

@Serializable
data class DailyRecognizedGroupSnapshot(
    val date: String,
    val preserveOrder: Boolean = false,
    val groups: List<DailyRecognizedGroupEntry>
)

@Serializable
data class DailyRecognizedGroupEntry(
    val groupNumber: Int,
    val recognizedDates: List<String>,
    val requiredReadings: Int,
    val characters: List<RecognizedCharacter>
)
