package com.lemonkids.shared.auth

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import javax.inject.Inject
import javax.inject.Singleton

/** Only standalone star-bank reward applications opt into this policy; other apps keep their own guards. */
@Singleton
class RewardSessionGuard @Inject constructor(
    supabase: SupabaseClient,
    @ApplicationContext context: Context,
    coordinator: SessionRecoveryCoordinator
) {
    val enabled = isRewardSessionGuardEnabled(context.packageName)
    private val requests = createSessionRequests(supabase, coordinator)

    suspend fun ensureReady() {
        if (enabled) requests.ensureReady()
    }

    suspend fun <T> execute(expectedChildId: String? = null, block: suspend () -> T): T =
        if (enabled) requests.execute(expectedChildId, block) else block()

    companion object {
        internal fun isRewardSessionGuardEnabled(packageName: String): Boolean =
            ChildBindingStore.isRewardApplication(packageName)
    }
}
