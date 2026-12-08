package com.lemonkids.kidreward

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lemonkids.kidreward.feature.local.LocalServerScreen
import com.lemonkids.kidreward.navigation.StarBankNavGraph
import com.lemonkids.kidreward.ui.theme.StarBankTheme
import com.lemonkids.shared.di.SupabaseEnvironment
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var showLocalServerSettings by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            StarBankTheme {
                if (SupabaseEnvironment.isLocal && showLocalServerSettings) {
                    LocalServerScreen(onContinue = { showLocalServerSettings = false })
                } else {
                    StarBankNavGraph(
                        onLocalServerSettingsClick = { showLocalServerSettings = true }
                    )
                }
            }
        }
    }
}
