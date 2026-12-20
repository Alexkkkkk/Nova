package com.nova.app

import android.content.ActivityNotFoundException
import android.content.pm.PackageInstaller
import android.os.Bundle
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nova.app.ui.NovaApp
import com.nova.app.ui.LocalModelDialog
import com.nova.app.ui.theme.NovaTheme
import com.nova.app.update.AutoUpdater
import com.nova.app.viewmodel.ChatViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "0.0.0"

        setContent {
            val vm: ChatViewModel = viewModel()
            val themeMode by vm.themeMode.collectAsState()
            val scope = rememberCoroutineScope()
            val lifecycleOwner = this@MainActivity

            var updateInfo by remember { mutableStateOf<AutoUpdater.UpdateInfo?>(null) }
            var updateDialogVisible by remember { mutableStateOf(false) }
            var updateCheckMessage by remember { mutableStateOf<String?>(null) }
            var updateError by remember { mutableStateOf<String?>(null) }
            var checkingUpdates by remember { mutableStateOf(false) }
            var downloading by remember { mutableStateOf(false) }
            var installing by remember { mutableStateOf(false) }
            var needsUnknownSourcesPermission by remember { mutableStateOf(false) }
            var permissionSettingsReturned by remember { mutableStateOf(false) }
            var downloadProgress by remember { mutableStateOf<AutoUpdater.DownloadProgress?>(null) }
            var downloadedApkPath by rememberSaveable { mutableStateOf<String?>(null) }
            var downloadedApkVersion by rememberSaveable { mutableStateOf<String?>(null) }
            var pendingUpdateDownload by remember { mutableStateOf<AutoUpdater.UpdateInfo?>(null) }
            var lastHandledInstallSession by rememberSaveable { mutableStateOf(-1) }
            var downloadJob by remember { mutableStateOf<Job?>(null) }
            var downloadControl by remember { mutableStateOf<AutoUpdater.DownloadControl?>(null) }
            var modelCatalogVisible by remember { mutableStateOf(false) }

            val permissionSettingsLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) {
                permissionSettingsReturned = true
            }

            val localModelLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                uri?.let(vm::importLocalModel)
            }

            fun checkForUpdates(showResult: Boolean) {
                if (checkingUpdates) return
                checkingUpdates = true
                updateError = null
                updateCheckMessage = if (showResult) "Проверяем последнюю версию Nova v$currentVersion…" else null
                if (showResult) updateDialogVisible = true

                scope.launch {
                    try {
                        val latest = AutoUpdater.checkUpdate(currentVersion)
                        updateInfo = latest
                        if (latest != null) {
                            updateDialogVisible = true
                            updateCheckMessage = null
                            if (downloadedApkVersion != latest.versionName) {
                                downloadedApkPath = null
                                downloadedApkVersion = null
                            }
                            downloadProgress = null
                        } else if (showResult) {
                            updateCheckMessage = "Установлена последняя версия Nova v$currentVersion."
                        }
                    } catch (error: Exception) {
                        if (showResult) {
                            updateCheckMessage = null
                            updateError = error.message ?: "Не удалось проверить наличие обновлений. Проверьте подключение к интернету."
                        }
                    } finally {
                        checkingUpdates = false
                    }
                }
            }

            fun startDownload(info: AutoUpdater.UpdateInfo) {
                if (downloading) return
                if (!AutoUpdater.canRequestPackageInstalls(applicationContext)) {
                    pendingUpdateDownload = info
                    needsUnknownSourcesPermission = true
                    updateError = null
                    updateDialogVisible = true
                    return
                }
                pendingUpdateDownload = null
                needsUnknownSourcesPermission = false
                updateError = null
                updateCheckMessage = null
                downloadedApkPath = null
                downloadProgress = null
                downloading = true
                val control = AutoUpdater.DownloadControl()
                downloadControl = control
                downloadJob = scope.launch {
                    try {
                        val apk = AutoUpdater.downloadApk(
                            info = info,
                            context = applicationContext,
                            control = control,
                            onProgress = { progress -> downloadProgress = progress }
                        )
                        downloadedApkVersion = info.versionName
                        downloadedApkPath = apk.absolutePath
                    } catch (cancelled: CancellationException) {
                        updateError = "Загрузка отменена. Можно попробовать снова."
                    } catch (error: Exception) {
                        updateError = error.message ?: "Не удалось скачать или проверить APK."
                    } finally {
                        downloading = false
                        downloadJob = null
                        downloadControl = null
                    }
                }
            }

            fun startInstallation() {
                val apkPath = downloadedApkPath ?: return
                val expectedVersion = downloadedApkVersion ?: return
                if (installing) return
                if (!File(apkPath).isFile) {
                    downloadedApkPath = null
                    downloadedApkVersion = null
                    updateError = "Сохранённый APK больше недоступен. Скачайте обновление ещё раз."
                    return
                }
                if (!AutoUpdater.canRequestPackageInstalls(applicationContext)) {
                    needsUnknownSourcesPermission = true
                    updateError = null
                    return
                }

                needsUnknownSourcesPermission = false
                updateError = null
                updateCheckMessage = null
                installing = true
                scope.launch {
                    try {
                        AutoUpdater.installApk(
                            context = applicationContext,
                            apk = File(apkPath),
                            expectedVersionName = expectedVersion
                        )
                    } catch (error: Exception) {
                        installing = false
                        updateError = error.message ?: "Не удалось передать APK системному установщику Android."
                    }
                }
            }

            fun handleInstallResult(result: AutoUpdater.InstallResult) {
                if (result.sessionId == lastHandledInstallSession) return
                lastHandledInstallSession = result.sessionId
                installing = false
                if (result.status == PackageInstaller.STATUS_SUCCESS) {
                    downloadedApkPath = null
                    downloadedApkVersion = null
                    updateInfo = null
                    updateError = null
                    updateCheckMessage = null
                    updateDialogVisible = false
                } else {
                    updateError = AutoUpdater.installFailureMessage(result)
                    updateDialogVisible = true
                    if (updateInfo == null) {
                        scope.launch {
                            runCatching { AutoUpdater.checkUpdate(currentVersion) }
                                .onSuccess { updateInfo = it }
                        }
                    }
                }
            }

            LaunchedEffect(Unit) {
                checkForUpdates(showResult = false)
            }

            LaunchedEffect(Unit) {
                AutoUpdater.installResults.collect {
                    AutoUpdater.consumeInstallResult(applicationContext)?.let { result ->
                        handleInstallResult(result)
                    }
                }
            }

            LaunchedEffect(permissionSettingsReturned) {
                if (permissionSettingsReturned) {
                    permissionSettingsReturned = false
                    needsUnknownSourcesPermission = false
                    if (AutoUpdater.canRequestPackageInstalls(applicationContext)) {
                        val pendingDownload = pendingUpdateDownload
                        pendingUpdateDownload = null
                        if (pendingDownload != null) startDownload(pendingDownload) else startInstallation()
                    } else {
                        pendingUpdateDownload = null
                        updateError = "Разрешение не включено. Без него Android не разрешит передать APK установщику."
                    }
                    updateDialogVisible = true
                }
            }

            DisposableEffect(downloadControl) {
                onDispose { downloadControl?.cancel() }
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        val result = AutoUpdater.consumeInstallResult(applicationContext)
                        if (result != null) handleInstallResult(result)
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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

                NovaApp(
                    vm = vm,
                    onCheckForUpdates = {
                        checkForUpdates(showResult = true)
                    },
                    onPickLocalModel = {
                        localModelLauncher.launch(arrayOf("application/octet-stream", "application/*", "*/*"))
                    },
                    onOpenModelCatalog = { modelCatalogVisible = true },
                    versionName = currentVersion
                )

                if (modelCatalogVisible) {
                    LocalModelDialog(
                        vm = vm,
                        onDismiss = { modelCatalogVisible = false },
                        onImport = {
                            modelCatalogVisible = false
                            localModelLauncher.launch(arrayOf("application/octet-stream", "application/*", "*/*"))
                        }
                    )
                }

                if (updateDialogVisible) {
                    val info = updateInfo
                    // Единая точка форматирования имён: «Nova v0.3.4».
                    // Буква «v» живёт только в строках интерфейса, versionName — без неё.
                    val installedAppName = "Nova v$currentVersion"
                    val availableAppName = info?.let { "Nova v${it.versionName}" }
                    AlertDialog(
                        onDismissRequest = {
                            if (!downloading) {
                                updateDialogVisible = false
                                needsUnknownSourcesPermission = false
                            }
                        },
                        title = {
                            Text(if (availableAppName != null) "Доступно обновление $availableAppName" else "Обновления $installedAppName")
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                when {
                                    checkingUpdates -> Text(updateCheckMessage ?: "Проверяем обновления…")
                                    downloading -> {
                                        Text("Загрузка и проверка ${availableAppName ?: installedAppName}…")
                                        val progress = downloadProgress
                                        val fraction = progress?.fraction
                                        if (fraction == null) {
                                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        } else {
                                            LinearProgressIndicator(
                                                progress = { fraction },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                        progress?.let {
                                            val total = it.totalBytes
                                            val amount = Formatter.formatShortFileSize(this@MainActivity, it.downloadedBytes)
                                            val totalText = total?.let { bytes -> Formatter.formatShortFileSize(this@MainActivity, bytes) }
                                            Text(
                                                if (totalText != null) "$amount из $totalText"
                                                else "Загружено $amount"
                                            )
                                        }
                                    }
                                    installing -> Text(
                                        "APK ${availableAppName ?: installedAppName} передан системному установщику Android. " +
                                            "Если появится запрос, подтвердите установку. Nova не устанавливает обновления без вашего подтверждения."
                                    )
                                    needsUnknownSourcesPermission -> Text(
                                        if (pendingUpdateDownload != null) {
                                            "Перед загрузкой APK разрешите установку приложений из $installedAppName. " +
                                                "Включите разрешение в настройках и вернитесь — скачивание начнётся автоматически."
                                        } else {
                                            "Android требует отдельно разрешить установку приложений из $installedAppName. " +
                                                "Включите разрешение в настройках и вернитесь — установка продолжится."
                                        }
                                    )
                                    info != null && downloadedApkPath != null -> Text(
                                        "APK Nova v${downloadedApkVersion ?: info.versionName} загружен и проверен. Нажмите «Установить», чтобы передать его системному установщику Android."
                                    )
                                    info != null -> {
                                        val size = info.apkSizeBytes?.let {
                                            " Размер файла: ${Formatter.formatShortFileSize(this@MainActivity, it)}."
                                        }.orEmpty()
                                        Text(
                                            "${availableAppName ?: installedAppName} доступна (установлена $installedAppName).$size " +
                                                "APK будет проверен перед установкой; Android попросит подтвердить обновление."
                                        )
                                        info.releaseNotes?.takeIf { it.isNotBlank() }?.let { notes ->
                                            Text(
                                                notes.take(350),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 4
                                            )
                                        }
                                    }
                                    updateCheckMessage != null -> Text(updateCheckMessage!!)
                                    else -> Text("Проверка или установка обновления завершилась ошибкой.")
                                }
                                updateError?.let { error ->
                                    Text(error, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        },
                        confirmButton = {
                            when {
                                checkingUpdates -> Button(onClick = {}, enabled = false) { Text("Проверка…") }
                                downloading -> TextButton(onClick = {
                                    downloadControl?.cancel()
                                    downloadJob?.cancel()
                                }) { Text("Отменить загрузку") }
                                installing -> TextButton(onClick = {
                                    updateDialogVisible = false
                                }) { Text("Свернуть") }
                                needsUnknownSourcesPermission -> Button(onClick = {
                                    try {
                                        permissionSettingsLauncher.launch(
                                            AutoUpdater.createUnknownSourcesSettingsIntent(this@MainActivity)
                                        )
                                    } catch (_: ActivityNotFoundException) {
                                        updateError = "Не удалось открыть системные настройки разрешения на установку приложений."
                                    }
                                }) { Text("Открыть настройки") }
                                info != null && downloadedApkPath != null -> Button(
                                    onClick = { startInstallation() }
                                ) { Text(if (updateError == null) "Установить" else "Повторить установку") }
                                info != null -> Button(
                                    onClick = { startDownload(info) }
                                ) { Text(if (updateError == null) "Скачать APK" else "Повторить загрузку") }
                                else -> Button(onClick = { checkForUpdates(showResult = true) }) {
                                    Text("Повторить проверку")
                                }
                            }
                        },
                        dismissButton = {
                            if (!downloading && !installing) {
                                TextButton(onClick = {
                                    updateDialogVisible = false
                                    needsUnknownSourcesPermission = false
                                }) { Text("Позже") }
                            }
                        }
                    )
                }
            }
        }
    }
}
