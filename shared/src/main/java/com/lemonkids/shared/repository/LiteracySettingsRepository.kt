package com.lemonkids.shared.repository

import com.lemonkids.shared.model.ChildLiteracySettings

interface LiteracySettingsRepository {
    suspend fun getSettings(childId: String): Result<ChildLiteracySettings>
    suspend fun setDailyGroupSize(childId: String, dailyGroupSize: Int): Result<ChildLiteracySettings>
}
