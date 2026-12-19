package com.lemonkids.kidtask.util

import android.util.Base64
import com.lemonkids.shared.repository.AuthRepository
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class SynthesizedTaskAudio(
    val cacheKey: String,
    val mp3Bytes: ByteArray
)

interface TaskTtsGateway {
    suspend fun synthesizeTaskAudio(taskId: String, dedupKey: String): Result<SynthesizedTaskAudio>
}

/**
 * 调用 `evaluate-reading` 云函数 `synthesize_task_audio` 合成任务语音 MP3，
 * 并按内容缓存键合并在途并发请求，避免预取与点击重复扣费。
 */
@Singleton
class TaskTtsRemoteDataSource @Inject constructor(
    private val authRepository: AuthRepository
) : TaskTtsGateway {
    private val json = Json { ignoreUnknownKeys = true }
    private val inFlightMutex = Mutex()
    private val pendingRequests = mutableMapOf<String, CompletableDeferred<Result<SynthesizedTaskAudio>>>()

    override suspend fun synthesizeTaskAudio(
        taskId: String,
        dedupKey: String
    ): Result<SynthesizedTaskAudio> {
        var isOwner = false
        val deferred = inFlightMutex.withLock {
            pendingRequests[dedupKey]?.let { return@withLock it }
            CompletableDeferred<Result<SynthesizedTaskAudio>>().also {
                pendingRequests[dedupKey] = it
                isOwner = true
            }
        }
        if (!isOwner) return deferred.await()

        val result = runCatching { requestSynthesis(taskId) }
        inFlightMutex.withLock {
            pendingRequests.remove(dedupKey)
        }
        deferred.complete(result)
        return result
    }

    private suspend fun requestSynthesis(taskId: String): SynthesizedTaskAudio = withContext(Dispatchers.IO) {
        val accessToken = authRepository.currentAccessToken()
            ?: error("登录凭证不可用")
        val body = buildJsonObject {
            put("action", "synthesize_task_audio")
            put("taskId", taskId)
        }.toString()

        val connection = (URL(FUNCTION_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            readTimeout = READ_TIMEOUT_MILLIS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            val payload: JsonObject = json.parseToJsonElement(responseText).jsonObject
            if (status !in 200..299) {
                val message = payload["error"]?.jsonPrimitive?.content ?: "云函数请求失败（$status）"
                error(message)
            }
            val cacheKey = payload["cacheKey"]?.jsonPrimitive?.content
                ?: error("云函数缺少 cacheKey")
            val audioBase64 = payload["audioBase64"]?.jsonPrimitive?.content
                ?: error("云函数缺少 audioBase64")
            val mp3Bytes = Base64.decode(audioBase64, Base64.DEFAULT)
            check(TaskTtsAudioCache.isValidMp3(mp3Bytes)) { "服务端返回无效的 MP3 数据" }
            SynthesizedTaskAudio(cacheKey = cacheKey, mp3Bytes = mp3Bytes)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val FUNCTION_URL = "https://1255826305-i7udpf1i9o.ap-beijing.tencentscf.com"
        const val CONNECT_TIMEOUT_MILLIS = 5_000
        const val READ_TIMEOUT_MILLIS = 8_000
    }
}
