package com.nova.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nova.app.ui.NovaApp
import com.nova.app.ui.theme.NovaTheme
import com.nova.app.viewmodel.ChatViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NovaTheme {
                val vm: ChatViewModel = viewModel()
                NovaApp(vm)
            }
        }
    }
}
