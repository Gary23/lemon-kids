package com.lemonkids.kidliteracy.feature.recognized

import com.lemonkids.kidliteracy.feature.reading.ScfKeepAliveController
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.Auth
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject

internal const val NETWORK_ERROR = "请求未成功返回，请刷新或重试"

class RecognizedRequestError(val status: Int, val code: String?, message: String) : IOException(message)

fun interface RecognizedCharactersRemoteDataSource {
    suspend fun request(body: JsonObject): JsonObject
}

class ScfRecognizedCharactersRemoteDataSource @Inject constructor(
    private val supabase: SupabaseClient
) : RecognizedCharactersRemoteDataSource {
    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false)
        .followRedirects(false).connectTimeout(10, TimeUnit.SECONDS).build()

    override suspend fun request(body: JsonObject): JsonObject {
        val token = supabase.pluginManager.getPlugin(Auth).currentSessionOrNull()?.accessToken
        if (token.isNullOrBlank()) throw RecognizedRequestError(401, null, "登录凭证需要恢复")
        val action = body.getValue("action").jsonPrimitive.content
        val seconds = when (action) {
            "preview_recognized_to_pending" -> 100L
            "move_recognized_to_pending" -> 30L
            else -> 15L
        }
        val request = Request.Builder().url("https://1255826305-i7udpf1i9o.ap-beijing.tencentscf.com")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val call = client.newBuilder().readTimeout(seconds, TimeUnit.SECONDS)
            .callTimeout(seconds + 10, TimeUnit.SECONDS).build().newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            ScfKeepAliveController.shared.onRealServerRequest()
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use { parseRecognizedResponse(action, it.code) { it.body?.string().orEmpty() } }
                    })
                }
            })
        }
    }
}

internal fun parseRecognizedResponse(action: String, status: Int, read: () -> String): JsonObject {
    if (status == 401) throw RecognizedRequestError(401, null, "登录凭证需要恢复")
    val result = Json.parseToJsonElement(read()).jsonObject
    if (status !in 200..299) throw RecognizedRequestError(
        status, result["code"]?.jsonPrimitive?.contentOrNull,
        result["error"]?.jsonPrimitive?.contentOrNull ?: "云函数请求失败（$status）"
    )
    when (action) {
        "preview_recognized_to_pending" -> check(status == 200)
        "move_recognized_to_pending" -> check(status == 201)
    }
    return result
}
