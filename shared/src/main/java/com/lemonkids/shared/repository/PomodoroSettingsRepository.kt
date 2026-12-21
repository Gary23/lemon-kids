package com.lemonkids.shared.repository

import com.lemonkids.shared.model.ChildPomodoroSettings

interface PomodoroSettingsRepository {
    suspend fun getSettings(childId: String): Result<ChildPomodoroSettings>
    suspend fun setAlertMusic(childId: String, musicId: String?): Result<ChildPomodoroSettings>
}
