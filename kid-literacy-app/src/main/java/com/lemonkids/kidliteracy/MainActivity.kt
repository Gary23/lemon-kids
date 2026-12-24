package com.lemonkids.kidliteracy

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.lemonkids.kidliteracy.feature.reading.ScfKeepAliveController
import com.lemonkids.kidliteracy.ui.theme.LemonLiteracyTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var previewVictoryRequestNonce by mutableIntStateOf(0)

    private val isDebuggableBuild: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isDebuggableBuild && intent?.getBooleanExtra(EXTRA_PREVIEW_ZOOTOPIA_VICTORY, false) == true) {
            previewVictoryRequestNonce = 1
        }
        setContent {
            LemonLiteracyTheme {
                LemonLiteracyApp(previewVictoryRequestNonce = previewVictoryRequestNonce)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isDebuggableBuild && intent.getBooleanExtra(EXTRA_PREVIEW_ZOOTOPIA_VICTORY, false)) {
            previewVictoryRequestNonce++
        }
    }

    override fun onStart() {
        super.onStart()
        ScfKeepAliveController.shared.onAppForeground()
    }

    override fun onStop() {
        super.onStop()
        ScfKeepAliveController.shared.onAppBackground()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN) {
            ScfKeepAliveController.shared.onUserTouch()
        }
        return super.dispatchTouchEvent(ev)
    }

    companion object {
        const val EXTRA_PREVIEW_ZOOTOPIA_VICTORY = "preview_zootopia_victory"
    }
}
