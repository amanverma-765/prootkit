package com.ark.prootkit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ark.proot.ProotWakeGuard
import com.ark.prootkit.ui.ProotkitDemoScreen
import com.ark.prootkit.ui.theme.ProotkitTheme

class MainActivity : ComponentActivity() {
    private lateinit var controller: ProotDemoController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ProotWakeGuard.requestNotificationPermissionIfNeeded(this)

        controller = ProotDemoController(applicationContext)
        setContent {
            ProotkitTheme {
                ProotkitDemoScreen(controller = controller)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::controller.isInitialized) {
            controller.dispose()
        }
    }
}
