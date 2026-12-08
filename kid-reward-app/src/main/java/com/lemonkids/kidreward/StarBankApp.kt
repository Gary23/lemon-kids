package com.lemonkids.kidreward

import android.app.Application
import com.lemonkids.shared.di.SupabaseEnvironment
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class StarBankApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SupabaseEnvironment.initialize(this)
    }
}
