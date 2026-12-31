package com.lemonkids.kidliteracy.feature.reading

import android.content.Context
import com.lemonkids.shared.auth.SessionRecoveryCoordinator
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.Auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** 认字当天朗读进度远端同步接口，供首页与评测共用并支持单元测试替换。 */
interface LiteracyPracticeProgressRemoteDataSource {
    suspend fun loadPracticeProgress(): Result<PracticeProgressSyncResult>

    suspend fun syncPracticeProgress(target: ReadingTarget, correctReadings: Int): Result<Int>
}

@Singleton
class LiteracyPracticeProgressStoreFactory @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun forChild(childId: String): LiteracyPracticeProgressStore = LiteracyPracticeProgressStore(context, childId)
}

@Singleton
class CloudLiteracyPracticeProgressRemoteDataSource @Inject constructor(
    private val supabase: SupabaseClient,
    private val sessionRecoveryCoordinator: SessionRecoveryCoordinator
) : LiteracyPracticeProgressRemoteDataSource {
    private val auth get() = supabase.pluginManager.getPlugin(Auth)
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun loadPracticeProgress(): Result<PracticeProgressSyncResult> = runCatching {
        val response = request("""{"action":"get_literacy_practice_progress"}""")
        fun parseProgress(name: String): List<SyncedPracticeProgress> = (response[name]?.jsonArray ?: emptyList())
            .map { item ->
                val value = item.jsonObject
                SyncedPracticeProgress(
                    contentSource = ReadingContentSource.entries.firstOrNull {
                        it.wireValue == value.requiredString("contentSource")
                    } ?: error("云端返回了未知内容来源"),
                    literacyCharacterId = value.requiredString("literacyCharacterId"),
                    targetType = value.requiredString("targetType"),
                    itemOrder = value.requiredString("itemOrder").toInt(),
                    correctReadings = value.requiredString("correctReadings").toInt(),
                    resetAtMillis = value["undoneAt"]?.jsonPrimitive?.content?.let {
                        java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli()
                    }
                )
            }
        PracticeProgressSyncResult(
            progress = parseProgress("progress"),
            resets = parseProgress("resets")
        )
    }

    override suspend fun syncPracticeProgress(target: ReadingTarget, correctReadings: Int): Result<Int> = runCatching {
        val response = request(
            """{"action":"record_literacy_practice_progress","progressDate":"${com.lemonkids.kidliteracy.feature.recognized.chinaTodayDate()}","literacyCharacterId":"${target.literacyCharacterId.escapeJson()}","targetType":"${target.targetType.escapeJson()}","contentSource":"${target.contentSource.wireValue}","itemOrder":${target.itemOrder},"correctReadings":$correctReadings${target.sentenceText?.let { ",\"sentenceText\":\"${it.escapeJson()}\"" }.orEmpty()}${target.wordText?.let { ",\"wordText\":\"${it.escapeJson()}\"" }.orEmpty()}}"""
        )
        response.requiredString("correctReadings").toInt()
    }

    private suspend fun request(body: String): JsonObject = withContext(Dispatchers.IO) {
        val accessToken = auth.currentSessionOrNull()?.accessToken
            ?: run {
                sessionRecoveryCoordinator.requireRecovery()
                error("登录凭证需要恢复")
            }
        val connection = (URL(FUNCTION_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = DEFAULT_READ_TIMEOUT_MILLIS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        val result = json.parseToJsonElement(responseText).jsonObject
        if (status !in 200..299) error(result["error"]?.jsonPrimitive?.content ?: "云函数请求失败（$status）")
        result
    }

    private fun JsonObject.requiredString(name: String) = this[name]?.jsonPrimitive?.content ?: error("云函数缺少 $name")

    private companion object {
        const val FUNCTION_URL = "https://1255826305-i7udpf1i9o.ap-beijing.tencentscf.com"
        const val DEFAULT_READ_TIMEOUT_MILLIS = 15_000
    }
}

private fun String.escapeJson(): String = buildString {
    this@escapeJson.forEach { character ->
        when (character) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(character)
        }
    }
}
