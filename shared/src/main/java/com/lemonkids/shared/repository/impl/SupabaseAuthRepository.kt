package com.lemonkids.shared.repository.impl

import android.util.Log
import com.lemonkids.shared.auth.TaskSessionGuard
import kotlinx.coroutines.CancellationException
import com.lemonkids.shared.model.User
import com.lemonkids.shared.model.UserRole
import com.lemonkids.shared.di.SupabaseEnvironment
import com.lemonkids.shared.repository.AlreadyBoundException
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.BindingCodeInfo
import com.lemonkids.shared.repository.BindingCodeResult
import com.lemonkids.shared.repository.ChildCredentials
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.util.Constants
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.Auth
import io.github.jan.supabase.gotrue.providers.builtin.Email
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.Storage
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.headers
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Singleton
class SupabaseAuthRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val taskSessionGuard: TaskSessionGuard
) : AuthRepository {

    private val auth get() = supabase.pluginManager.getPlugin(Auth)
    private val postgrest get() = supabase.pluginManager.getPlugin(Postgrest)

    private val _currentUser = MutableStateFlow<User?>(null)
    private val avatarCache = ConcurrentHashMap<String, String>()
    private val nameCache = ConcurrentHashMap<String, String>()
    private val restoreMutex = Mutex()

    init {
        CoroutineScope(Dispatchers.IO).launch {
            restoreSession().onFailure {
                // 此前这里静默吞掉异常，Auth SDK 已加载会话但应用用户状态仍为 null
                // 时很难定位，也会导致 Pad 后台任务永久不对账。
                Log.e(TAG, "恢复 Supabase 会话失败", it)
            }
        }
    }

    override val currentUserId: String?
        get() = auth.currentUserOrNull()?.id

    override val isLoggedIn: Boolean
        get() = auth.currentUserOrNull() != null

    override val hasAuthSession: Boolean
        get() = auth.currentSessionOrNull() != null

    override suspend fun restoreSession(): Result<User?> = runCatching {
        restoreMutex.withLock {
            auth.awaitInitialization()
            val session = auth.currentSessionOrNull() ?: run {
                _currentUser.value = null
                return@withLock null
            }

            // 不要在每次进程启动时无条件刷新。一个孩子可能绑定多台 Pad，强制刷新会
            // 轮换 refresh token；而仍有效的 access token 本可立即用于本次后台对账。
            // 仅在 access token 已过期时才刷新。
            if (taskSessionGuard.enabled) {
                taskSessionGuard.ensureReady()
            } else if (session.expiresAt.toEpochMilliseconds() <= System.currentTimeMillis()) {
                Log.i(TAG, "已保存的 access token 过期，开始刷新")
                auth.refreshCurrentSession()
            } else {
                runCatching { auth.startAutoRefreshForCurrentSession() }
                    .onFailure { Log.w(TAG, "启动会话自动刷新失败，将继续使用当前有效会话", it) }
            }

            val uid = auth.currentUserOrNull()?.id
                ?: auth.currentSessionOrNull()?.user?.id
                ?: throw IllegalStateException("已恢复会话但未能获取用户信息")
            taskSessionGuard.execute(uid) { loadCurrentUser(uid) }
        }
    }.onFailure { if (it is CancellationException) throw it }

    private suspend fun loadCurrentUser(uid: String): User {
        val user = postgrest.from("users").select {
            filter { eq("uid", uid) }
        }.decodeSingle<User>()
        if (taskSessionGuard.enabled && auth.currentUserOrNull()?.id != uid) {
            throw CancellationException("登录账号已变化，忽略旧用户资料")
        }
        _currentUser.value = user
        return user
    }

    override suspend fun signUp(email: String, password: String, user: User): Result<User> =
        runCatching {
            auth.signUpWith(Email) {
                this.email = email
                this.password = password
            }
            auth.signInWith(Email) {
                this.email = email
                this.password = password
            }
            val authUser = auth.currentUserOrNull()
                ?: throw Exception("注册后未能获取用户信息")
            val newUser = if (SupabaseEnvironment.isLocal) {
                require(user.role == UserRole.PARENT) { "本地注册仅支持家长账号" }
                postgrest.rpc("create_local_parent_profile", mapOf("p_name" to user.name))
                    .decodeSingle<User>()
            } else {
                user.copy(uid = authUser.id).also { postgrest.from("users").insert(it) }
            }
            _currentUser.value = newUser
            newUser
        }

    override suspend fun signIn(email: String, password: String): Result<User> =
        runCatching {
            auth.signInWith(Email) {
                this.email = email
                this.password = password
            }
            val authUser = auth.currentUserOrNull()
                ?: throw Exception("登录后未能获取用户信息")
            loadCurrentUser(authUser.id)
        }

    override suspend fun signInWithEmailPassword(email: String, password: String): Result<User> =
        signIn(email, password)

    override suspend fun signOut() {
        auth.signOut()
        _currentUser.value = null
    }

    override suspend fun generateBindingCode(
        childUid: String?,
        childName: String?,
        type: String
    ): Result<String> = runCatching {
        val params: Map<String, Any?> = mapOf(
            "p_child_uid" to childUid,
            "p_child_name" to childName,
            "p_type" to type
        )
        val result = rpcPost("generate_binding_code", params, authenticated = true)
        result.trim()
    }

    override suspend fun getChildBindingCodes(familyId: String): Result<List<BindingCodeInfo>> = runCatching {
        @Serializable
        data class Row(
            val code: String,
            @SerialName("child_uid") val childUid: String,
            val type: String,
            val status: String
        )
        val params: Map<String, Any?> = mapOf("p_family_id" to familyId)
        val raw = rpcPost("get_child_binding_codes", params, authenticated = true)
        val list = Json.decodeFromString<List<Row>>(raw)
        list.map { BindingCodeInfo(code = it.code, childUid = it.childUid, type = it.type, status = it.status) }
    }

    override suspend fun exchangeBindingCode(
        code: String,
        deviceId: String,
        type: String,
        forceRebind: Boolean
    ): Result<BindingCodeResult> = runCatching {
        @Serializable
        data class ExchangeResponse(
            val status: String,
            @SerialName("child_uid") val childUid: String? = null,
            @SerialName("family_id") val familyId: String? = null,
            val email: String? = null,
            @SerialName("device_id") val boundDeviceId: String? = null
        )

        val params: Map<String, Any?> = mapOf(
            "p_code" to code,
            "p_device_id" to deviceId,
            "p_type" to type,
            "p_force_rebind" to forceRebind
        )
        val raw = rpcPost("exchange_binding_code", params, authenticated = false)

        val response = Json.decodeFromString<ExchangeResponse>(raw)

        when (response.status) {
            "success" -> {
                val childUid = response.childUid ?: throw Exception("未获取到用户信息")
                val familyId = response.familyId ?: throw Exception("未获取到家庭信息")
                val email = response.email ?: throw Exception("未获取到邮箱")
                BindingCodeResult(childUid = childUid, familyId = familyId, email = email)
            }
            "already_bound" -> throw AlreadyBoundException(
                boundDeviceId = response.boundDeviceId ?: "unknown"
            )
            "expired" -> throw Exception("绑定码无效或已被删除，请重新生成")
            "not_found" -> throw Exception("绑定码无效，请检查后重试")
            else -> throw Exception("未知错误: ${response.status}")
        }
    }

    override fun currentAccessToken(): String? = auth.currentSessionOrNull()?.accessToken

    private suspend fun rpcPost(function: String, params: Map<String, Any?>, authenticated: Boolean): String {
        val url = "${com.lemonkids.shared.di.SupabaseEnvironment.url}/rest/v1/rpc/$function"
        val apiKey = com.lemonkids.shared.di.SupabaseEnvironment.anonKey
        val token = if (authenticated) auth.currentSessionOrNull()?.accessToken else null

        val bodyJson = buildJsonBody(params)

        val client = HttpClient()
        try {
            val response = client.post(url) {
                contentType(ContentType.Application.Json)
                headers {
                    append("apikey", apiKey)
                    if (token != null) {
                        append("Authorization", "Bearer $token")
                    }
                }
                setBody(bodyJson)
            }
            return response.bodyAsText()
        } finally {
            client.close()
        }
    }

    private fun buildJsonBody(params: Map<String, Any?>): String {
        val entries = params.entries.joinToString(",") { (key, value) ->
            val jsonValue = when (value) {
                null -> "null"
                is String -> "\"${value.replace("\"", "\\\"")}\""
                is Boolean -> value.toString()
                is Number -> value.toString()
                else -> "\"$value\""
            }
            "\"$key\":$jsonValue"
        }
        return "{$entries}"
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    override fun childPassword(childUid: String): String =
        "LmK!d_" + md5(childUid + "salt_lemon_2024")

    override fun observeCurrentUser(): Flow<User?> = _currentUser.asStateFlow()

    override suspend fun updateUser(user: User): Result<Unit> = runCatching {
        if (SupabaseEnvironment.isLocal) {
            // 本地 RPC 已绑定家庭；再次提交资料时只更新允许自行修改的字段。
            postgrest.from("users").update(mapOf("name" to user.name, "avatar_url" to user.avatarUrl)) {
                filter { eq("uid", user.uid) }
            }
            _currentUser.value = loadCurrentUser(user.uid)
        } else {
            postgrest.from("users").update(user) { filter { eq("uid", user.uid) } }
            _currentUser.value = user
        }
    }

    override suspend fun createChildAccount(
        childName: String,
        familyId: String,
        inviteCode: String
    ): Result<ChildCredentials> = runCatching {
        if (SupabaseEnvironment.isLocal) {
            // 本地孩子账号由受限家长 RPC 建立；保留家长 Auth 会话。
            val code = generateBindingCode(null, childName, "task").getOrThrow()
            val binding = exchangeBindingCode(code, "parent-onboarding", "task").getOrThrow()
            require(binding.familyId == familyId) { "新建孩子不属于当前家庭" }
            return@runCatching ChildCredentials(
                email = binding.email,
                password = childPassword(binding.childUid),
                childName = childName
            )
        }
        val email = "kid_${inviteCode.lowercase()}@lkids.local"
        val password = "kid${inviteCode.lowercase()}"

        val parentSession = auth.currentSessionOrNull()

        try {
            auth.signUpWith(Email) {
                this.email = email
                this.password = password
            }
        } catch (e: Exception) {
            if ((e.message ?: "").contains("already registered", ignoreCase = true)) {
                // 已注册，直接登录获取 uid
            } else {
                throw e
            }
        }

        auth.signInWith(Email) {
            this.email = email
            this.password = password
        }

        val childId = auth.currentUserOrNull()?.id
            ?: throw Exception("创建孩子账号失败")

        postgrest.from("users").insert(
            mapOf(
                "uid" to childId,
                "name" to childName,
                "role" to "child",
                "family_id" to familyId
            )
        )

        if (parentSession != null) {
            auth.importSession(parentSession)
        }

        ChildCredentials(email = email, password = password, childName = childName)
    }

    override suspend fun deleteChildUser(childUid: String): Result<Unit> = runCatching {
        runCatching { postgrest.from("point_records").delete { filter { eq("child_id", childUid) } } }
        runCatching { postgrest.from("tasks").delete { filter { eq("child_id", childUid) } } }
        runCatching { postgrest.from("app_usage").delete { filter { eq("child_id", childUid) } } }
        runCatching { postgrest.from("app_limits").delete { filter { eq("child_id", childUid) } } }
        postgrest.from("users").delete { filter { eq("uid", childUid) } }
    }

    override suspend fun fetchChildUsers(familyId: String): Result<List<ChildUserInfo>> = runCatching {
        postgrest.from("users").select {
            filter { eq("family_id", familyId); eq("role", "child") }
        }.decodeList<User>().map { user ->
            ChildUserInfo(uid = user.uid, name = user.name, totalPoints = user.totalPoints, avatarUrl = user.avatarUrl)
        }
    }

    override suspend fun fetchParentUser(familyId: String): Result<ChildUserInfo?> = runCatching {
        val parent = postgrest.from("users").select {
            filter { eq("family_id", familyId); eq("role", "parent") }
        }.decodeSingleOrNull<User>()
        parent?.let {
            avatarCache[it.uid] = it.avatarUrl ?: ""
            nameCache[it.uid] = it.name
            ChildUserInfo(uid = it.uid, name = it.name, totalPoints = it.totalPoints, avatarUrl = it.avatarUrl)
        }
    }

    override suspend fun updateAvatar(userId: String, avatarUrl: String): Result<Unit> = runCatching {
        postgrest.from("users").update(mapOf("avatar_url" to avatarUrl)) {
            filter { eq("uid", userId) }
        }
        _currentUser.value = _currentUser.value?.copy(avatarUrl = avatarUrl)
        avatarCache[userId] = avatarUrl
    }

    override suspend fun uploadAndSetAvatar(userId: String, imageBytes: ByteArray, fileName: String): Result<String> =
        runCatching {
            val storage = supabase.pluginManager.getPlugin(Storage)
            storage.from(Constants.STORAGE_AVATARS)
                .upload(path = fileName, data = imageBytes, upsert = true)

            val url = storage.from(Constants.STORAGE_AVATARS).publicUrl(fileName)

            postgrest.from("users").update(mapOf("avatar_url" to url)) {
                filter { eq("uid", userId) }
            }
            _currentUser.value = _currentUser.value?.copy(avatarUrl = url)
            url
        }

    override suspend fun updateName(userId: String, newName: String): Result<Unit> = runCatching {
        postgrest.from("users").update(mapOf("name" to newName)) {
            filter { eq("uid", userId) }
        }
        _currentUser.value = _currentUser.value?.copy(name = newName)
        nameCache[userId] = newName
    }

    override suspend fun refreshUserInfo(userId: String): Result<ChildUserInfo> = runCatching {
        val user = postgrest.from("users").select {
            filter { eq("uid", userId) }
        }.decodeSingle<User>()
        avatarCache[userId] = user.avatarUrl ?: ""
        nameCache[userId] = user.name
        ChildUserInfo(uid = user.uid, name = user.name, totalPoints = user.totalPoints, avatarUrl = user.avatarUrl)
    }

    private companion object {
        const val TAG = "SupabaseAuthRepo"
    }
}
