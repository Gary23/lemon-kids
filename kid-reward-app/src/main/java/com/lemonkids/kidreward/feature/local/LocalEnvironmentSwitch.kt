package com.lemonkids.kidreward.feature.local

/** Run after the old process has exited, so it cannot restore credentials or stale bindings. */
internal suspend fun switchLocalEnvironment(
    clearSession: suspend () -> Unit,
    clearBinding: () -> Boolean,
    saveAddress: () -> Boolean
) {
    clearSession()
    check(clearBinding()) { "无法清除旧绑定信息" }
    check(saveAddress()) { "无法保存本地服务地址" }
}
