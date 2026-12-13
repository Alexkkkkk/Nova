package com.nova.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nova.app.ui.NovaApp
import com.nova.app.ui.theme.NovaTheme
import com.nova.app.update.AutoUpdater
import com.nova.app.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentVersion = packageManager
            .getPackageInfo(packageName, 0).versionName ?: "0.0.0"

        setContent {
            val vm: ChatViewModel = viewModel()
            val themeMode by vm.themeMode.collectAsState()

            var updateInfo by remember { mutableStateOf<AutoUpdater.UpdateInfo?>(null) }
            var downloading by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()

            // Проверка обновлений при запуске
            androidx.compose.runtime.LaunchedEffect(Unit) {
                updateInfo = AutoUpdater.checkUpdate(currentVersion)
            }

            NovaTheme(themeMode) {
                val systemBarColor = MaterialTheme.colorScheme.background
                val useDarkSystemIcons = systemBarColor.luminance() > 0.5f
                SideEffect {
                    window.statusBarColor = systemBarColor.toArgb()
                    window.navigationBarColor = systemBarColor.toArgb()
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = useDarkSystemIcons
                        isAppearanceLightNavigationBars = useDarkSystemIcons
                    }
                }
                NovaApp(vm)

                updateInfo?.let { info ->
                    AlertDialog(
                        onDismissRequest = { updateInfo = null },
                        title = { Text("Доступно обновление") },
                        text = {
                            if (downloading) {
                                Text("Скачивание Nova ${info.versionName}…")
                            } else {
                                Text(
                                    "Nova ${info.versionName} доступна " +
                                        "(сейчас установлена $currentVersion)."
                                )
                            }
                        },
                        confirmButton = {
                            if (downloading) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp)
                                )
                            } else {
                                Button(onClick = {
                                    downloading = true
                                    scope.launch {
                                        runCatching {
                                            val apk = AutoUpdater.downloadApk(
                                                info.apkUrl, applicationContext
                                            )
                                            AutoUpdater.installApk(applicationContext, apk)
                                        }
                                        downloading = false
                                        updateInfo = null
                                    }
                                }) { Text("Обновить") }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { updateInfo = null }) {
                                Text("Позже")
                            }
                        }
                    )
                }
            }
        }
    }
}
