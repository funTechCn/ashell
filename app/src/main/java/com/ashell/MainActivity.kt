package com.ashell

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ashell.ui.AshellApp
import com.ashell.ui.AshellTheme
import com.ashell.ui.OrientationSetting
import com.ashell.shortcut.ShortcutPublisher

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationSetting.apply(this)
        ShortcutPublisher.publish(applicationContext)
        enableEdgeToEdge()
        setContent {
            AshellTheme {
                AshellApp()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        OrientationSetting.apply(this)
    }
}
