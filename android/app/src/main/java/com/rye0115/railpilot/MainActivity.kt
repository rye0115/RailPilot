package com.rye0115.railpilot

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.rye0115.railpilot.ui.AppRoot
import com.rye0115.railpilot.ui.AppScope

class MainActivity : ComponentActivity() {

    private lateinit var appScope: AppScope

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appScope = AppScope(this)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
            ) {
                AppRoot(appScope, keepScreenOn = ::keepScreenOn)
            }
        }
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onDestroy() {
        // Real exit (not a config change): wipe login state so no plaintext
        // cookies survive on disk. Mirrors the desktop "login stays in memory" rule.
        if (isFinishing) {
            appScope.shutdown()
        }
        super.onDestroy()
    }
}
