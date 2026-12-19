package com.pocketllm.api.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketllm.api.R
import com.pocketllm.api.system.AppLocaleManager
import com.pocketllm.api.ui.screens.DashboardScreen
import com.pocketllm.api.ui.screens.LandscapeDashboardModeScreen
import com.pocketllm.api.ui.screens.LogsScreen
import com.pocketllm.api.ui.screens.ModelsScreen
import com.pocketllm.api.ui.screens.PlaygroundScreen
import com.pocketllm.api.ui.screens.SettingsScreen

/**
 * The five top-level destinations of PocketLLM.
 *
 * @property labelRes string resource shown in the [ShortNavigationBar] and used as the icon's
 *   content description.
 * @property icon Material icon rendered for the destination.
 */
private enum class PocketTab(@StringRes val labelRes: Int, val icon: ImageVector) {
    DASHBOARD(R.string.tab_dashboard, Icons.Rounded.Bolt),
    MODELS(R.string.tab_models, Icons.Rounded.Memory),
    PLAYGROUND(R.string.tab_playground, Icons.Rounded.Forum),
    LOGS(R.string.tab_logs, Icons.Rounded.Terminal),
    SETTINGS(R.string.tab_settings, Icons.Rounded.Tune),
}

/**
 * Root composable of the app: an M3 Expressive [ShortNavigationBar] shell around the five
 * screens, plus the cross-cutting Android integration (notification permission, SAF `.gguf`
 * picker, keep-screen-on flag and the status snackbar).
 *
 * The theme is applied by the caller (see `MainActivity`), so this composable only consumes the
 * current [androidx.compose.material3.MaterialTheme] colors.
 *
 * @param viewModel single activity-scoped [AppViewModel] owning all app state.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PocketLlmApp(viewModel: AppViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Refresh battery exemption, network IP, Shizuku and native status whenever returning to the app
    // (for example right after granting Doze battery exemption in Android Settings).
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Save the tab as its name so the enum stays stable across process death and app upgrades.
    var selectedTabName by rememberSaveable { mutableStateOf(PocketTab.DASHBOARD.name) }
    val selectedTab = remember(selectedTabName) {
        PocketTab.entries.firstOrNull { it.name == selectedTabName } ?: PocketTab.DASHBOARD
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val selectedLanguageTag = remember(state.settings.appLanguageTag) {
        AppLocaleManager.getSavedLanguageTag(context)
    }

    // SAF picker for importing a local .gguf file. The display name is used as the suggested
    // model name; the repository sanitizes it and validates the GGUF magic header itself.
    val ggufPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.importLocalGguf(uri, context.displayNameFor(uri))
        }
    }

    // Android 13+ requires a runtime permission for the foreground-service notification.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> /* Denial is fine: the service still runs, the notification is just hidden. */ }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Keep the display awake while the in-app dashboard is open, controlled by a persisted
    // setting. Using the window flag keeps the behavior consistent with the rest of the app.
    val activity = remember(context) { context.findActivity() }
    val isDashboardMode = state.isDashboardMode
    val keepScreenOn = state.settings.keepScreenAwakeInApp || isDashboardMode
    DisposableEffect(activity, keepScreenOn, isDashboardMode) {
        val window = activity?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (activity != null) {
            activity.requestedOrientation = if (isDashboardMode) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                if (isDashboardMode) {
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (activity != null && isDashboardMode) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                window?.let {
                    WindowCompat.getInsetsController(it, it.decorView)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    BackHandler(enabled = isDashboardMode) {
        viewModel.setDashboardMode(false)
    }

    // Status banners raised by the ViewModel (load result, download errors, ...) are shown as
    // snackbars and acknowledged after the snackbar has been dismissed or timed out.
    LaunchedEffect(state.statusBannerMessage) {
        val message = state.statusBannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        viewModel.dismissBanner()
    }

    val copyText: (String) -> Unit = { text -> context.copyToClipboard(text) }

    if (isDashboardMode) {
        LandscapeDashboardModeScreen(
            state = state,
            baseUrl = viewModel.activeBaseUrl(),
            onExitDashboardMode = { viewModel.setDashboardMode(false) },
        )
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            ShortNavigationBar {
                PocketTab.entries.forEach { tab ->
                    ShortNavigationBarItem(
                        selected = tab == selectedTab,
                        onClick = { selectedTabName = tab.name },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = stringResource(tab.labelRes),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(tab.labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (selectedTab) {
                PocketTab.DASHBOARD -> DashboardScreen(
                    state = state,
                    baseUrl = viewModel.activeBaseUrl(),
                    overlayEndpoints = viewModel.overlayEndpoints(),
                    onToggleServer = viewModel::toggleServer,
                    onCopyText = copyText,
                    onSelectModel = viewModel::selectAndLoadModel,
                    onOpenModelsTab = { selectedTabName = PocketTab.MODELS.name },
                    onRequestBatteryExempt = { viewModel.requestBatteryOptimizationExemption() },
                    onReclaimRam = viewModel::triggerShizukuRamReclaim,
                    onClearKv = viewModel::clearKvCache,
                    onEnterDashboardMode = { viewModel.setDashboardMode(true) },
                )

                PocketTab.MODELS -> ModelsScreen(
                    state = state,
                    onLoadModel = viewModel::selectAndLoadModel,
                    onUnloadModel = viewModel::unloadActiveModel,
                    onDownloadCatalog = viewModel::downloadCatalogModel,
                    onPauseDownload = viewModel::pauseDownload,
                    onCancelDownload = viewModel::cancelDownload,
                    // GGUF files are often served as application/octet-stream, and several file
                    // providers report them as generic binary data, so accept any document and
                    // let the repository validate the GGUF header.
                    onImportGguf = { ggufPicker.launch(arrayOf("*/*")) },
                    onDeleteModel = viewModel::deleteLocalModel,
                )

                PocketTab.PLAYGROUND -> PlaygroundScreen(
                    state = state,
                    onSend = viewModel::sendPlaygroundMessage,
                    onStop = viewModel::stopPlaygroundGeneration,
                    onClear = viewModel::clearPlayground,
                    onUpdateOptions = { systemPrompt, thinkEnabled, jsonMode, thinkingBudget ->
                        viewModel.updatePlaygroundOptions(systemPrompt, thinkEnabled, jsonMode, thinkingBudget)
                    },
                )

                PocketTab.LOGS -> LogsScreen(
                    state = state,
                    onClearLogs = viewModel::clearLogs,
                )

                PocketTab.SETTINGS -> SettingsScreen(
                    state = state,
                    selectedLanguageTag = selectedLanguageTag,
                    onSelectLanguage = { tag ->
                        AppLocaleManager.applyLanguage(context, tag)
                        viewModel.setAppLanguage(tag)
                    },
                    onUpdateSettings = viewModel::updateSettings,
                    onApplyPreset = viewModel::applyOptimizationPreset,
                    onRegenerateKey = viewModel::regenerateApiKey,
                    onRequestBatteryExempt = { viewModel.requestBatteryOptimizationExemption() },
                    onRequestShizukuPerm = viewModel::requestShizukuPermission,
                    onToggleShizukuBoost = viewModel::toggleShizukuBoost,
                    onReclaimRam = viewModel::triggerShizukuRamReclaim,
                    onCopyText = copyText,
                )
            }
        }
    }
}

/** Walks the context wrapper chain to reach the hosting [Activity], if any. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Resolves the user-visible display name of a SAF document, or `null` when unavailable. */
private fun Context.displayNameFor(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index < 0) null else cursor.getString(index)
    }
}.getOrNull()

/** Copies plain text to the clipboard, showing a confirmation on Android 12 and older. */
private fun Context.copyToClipboard(text: String) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(this, getString(R.string.toast_copied_clipboard), Toast.LENGTH_SHORT).show()
    }
}
