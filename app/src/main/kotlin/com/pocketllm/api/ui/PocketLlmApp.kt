package com.pocketllm.api.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pocketllm.api.R
import com.pocketllm.api.data.UiStyle
import com.pocketllm.api.system.AppLocaleManager
import com.pocketllm.api.system.NetworkAddressResolver
import com.pocketllm.api.ui.screens.DashboardScreen
import com.pocketllm.api.ui.screens.LandscapeDashboardModeScreen
import com.pocketllm.api.ui.screens.LogsScreen
import com.pocketllm.api.ui.screens.ModelsScreen
import com.pocketllm.api.ui.screens.PlaygroundScreen
import com.pocketllm.api.ui.screens.SettingsScreen
import com.pocketllm.api.ui.theme.LocalUiStyle
import com.pocketllm.api.ui.theme.PocketLlmTheme
import com.pocketllm.api.ui.theme.PocketScreenStyle
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.NavigationBar as MiuixNavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults as MiuixNavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationRail as MiuixNavigationRail
import top.yukonga.miuix.kmp.basic.NavigationRailItem as MiuixNavigationRailItem

/**
 * The five top-level destinations of PocketLLM.
 *
 * @property labelRes localized navigation item label.
 * @property icon Material icon rendered for the destination.
 */
private enum class PocketTab(@StringRes val labelRes: Int, val icon: ImageVector) {
    DASHBOARD(R.string.tab_dashboard, Icons.Rounded.Bolt),
    MODELS(R.string.tab_models, Icons.Rounded.Memory),
    PLAYGROUND(R.string.tab_playground, Icons.Rounded.Forum),
    LOGS(R.string.tab_logs, Icons.Rounded.Terminal),
    SETTINGS(R.string.tab_settings, Icons.Rounded.Tune),
}

@Composable
fun PocketLlmApp(viewModel: AppViewModel) {
    val ui = viewModel.uiState.collectAsStateWithLifecycle()
    val dynamicColor by remember(ui) { derivedStateOf { ui.value.settings.useDynamicColor } }
    val appStyle by remember(ui) { derivedStateOf { ui.value.settings.appStyle } }
    PocketLlmTheme(dynamicColor = dynamicColor, style = appStyle) {
        PocketShell(viewModel, ui)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PocketShell(viewModel: AppViewModel, ui: State<PocketLlmUiState>) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val savedScreens = rememberSaveableStateHolder()
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.pollSystemStatus()
        }
    }

    // Save the tab as its name so the enum stays stable across process death and app upgrades.
    var selectedTabName by rememberSaveable { mutableStateOf(PocketTab.DASHBOARD.name) }
    val selectedTab = remember(selectedTabName) {
        PocketTab.entries.firstOrNull { it.name == selectedTabName } ?: PocketTab.DASHBOARD
    }

    val snackbarHostState = remember { SnackbarHostState() }
    // SAF picker for importing a local .gguf file. The display name is used as the suggested
    // model name; the repository sanitizes it and validates the GGUF magic header itself.
    val ggufPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importLocalGguf(uri)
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
    val isDashboardMode by remember(ui) { derivedStateOf { ui.value.isDashboardMode } }
    val keepScreenOn by remember(ui) {
        derivedStateOf { ui.value.settings.keepScreenAwakeInApp || ui.value.isDashboardMode }
    }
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
    val banner by remember(ui) { derivedStateOf { ui.value.statusBannerMessage } }
    LaunchedEffect(banner) {
        val message = banner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        viewModel.dismissBanner()
    }

    if (isDashboardMode) {
        val dashboard by remember(ui) { derivedStateOf { ui.value.dashboard() } }
        val logs by remember(ui) { derivedStateOf { ui.value.logs() } }
        LandscapeDashboardModeScreen(
            state = dashboard,
            logs = logs,
            baseUrl = dashboard.baseUrl(),
            onExitDashboardMode = { viewModel.setDashboardMode(false) },
        )
        return
    }

    val useRail = LocalConfiguration.current.screenWidthDp >= 700
    val selectTab: (PocketTab) -> Unit = { selectedTabName = it.name }
    val motion = MaterialTheme.motionScheme
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (!useRail && !WindowInsets.isImeVisible) {
                BottomNavigation(selectedTab, selectTab)
            }
        },
    ) { innerPadding ->
        Row(
            modifier = Modifier.fillMaxSize().padding(innerPadding)
                .consumeWindowInsets(innerPadding).imePadding(),
        ) {
            if (useRail) SideNavigation(selectedTab, selectTab)
            AnimatedContent(
                targetState = selectedTab,
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.TopCenter,
                transitionSpec = {
                    (fadeIn(motion.defaultEffectsSpec()) +
                        slideInVertically(motion.fastSpatialSpec()) { it / 24 }) togetherWith
                        fadeOut(motion.fastEffectsSpec())
                },
                label = "destination",
            ) { tab ->
                savedScreens.SaveableStateProvider(tab.name) {
                    val maxWidth = if (tab == PocketTab.MODELS) 1100.dp else 760.dp
                    val page: @Composable () -> Unit = {
                        Box(Modifier.fillMaxSize().wrapContentWidth().widthIn(max = maxWidth).fillMaxSize()) {
                            Destination(
                                tab = tab,
                                viewModel = viewModel,
                                ui = ui,
                                openModels = { selectTab(PocketTab.MODELS) },
                                importModel = { ggufPicker.launch(arrayOf("*/*")) },
                            )
                        }
                    }
                    if (tab == PocketTab.SETTINGS) {
                        val style by remember(ui) { derivedStateOf { ui.value.settings.effectiveSettingsStyle } }
                        PocketScreenStyle(style) {
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)) {
                                page()
                            }
                        }
                    } else {
                        page()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BottomNavigation(selectedTab: PocketTab, selectTab: (PocketTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (LocalUiStyle.current == UiStyle.MIUIX) {
        MiuixNavigationBar(color = colors.surfaceContainerLowest) {
            // Keep inactive text legible and let rows grow with the system font size.
            PocketTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val tint = if (selected) colors.primary else colors.onSurfaceVariant
                Column(
                    modifier = Modifier.weight(1f)
                        .selectable(selected, role = Role.Tab, onClick = { selectTab(tab) })
                        .heightIn(min = MiuixNavigationBarDefaults.ItemHeight)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Icon(tab.icon, null, Modifier.size(MiuixNavigationBarDefaults.IconSize), tint = tint)
                    Text(
                        text = stringResource(tab.labelRes),
                        color = tint,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        fontSize = MiuixNavigationBarDefaults.LabelFontSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    } else {
        ShortNavigationBar(containerColor = colors.surfaceContainerLowest) {
            PocketTab.entries.forEach { tab ->
                ShortNavigationBarItem(
                    selected = tab == selectedTab,
                    onClick = { selectTab(tab) },
                    icon = { Icon(tab.icon, contentDescription = null) },
                    label = { TabLabel(tab) },
                )
            }
        }
    }
}

@Composable
private fun SideNavigation(selectedTab: PocketTab, selectTab: (PocketTab) -> Unit) {
    if (LocalUiStyle.current == UiStyle.MIUIX) {
        MiuixNavigationRail(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            defaultWindowInsetsPadding = false,
        ) {
            PocketTab.entries.forEach { tab ->
                MiuixNavigationRailItem(
                    selected = tab == selectedTab,
                    onClick = { selectTab(tab) },
                    icon = tab.icon,
                    label = stringResource(tab.labelRes),
                )
            }
        }
    } else {
        NavigationRail(
            modifier = Modifier.fillMaxHeight()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            windowInsets = WindowInsets(0),
        ) {
            PocketTab.entries.forEach { tab ->
                NavigationRailItem(
                    selected = tab == selectedTab,
                    onClick = { selectTab(tab) },
                    icon = { Icon(tab.icon, contentDescription = null) },
                    label = { TabLabel(tab) },
                )
            }
        }
    }
}

@Composable
private fun Destination(
    tab: PocketTab,
    viewModel: AppViewModel,
    ui: State<PocketLlmUiState>,
    openModels: () -> Unit,
    importModel: () -> Unit,
) {
    val context = LocalContext.current
    val copyText: (String) -> Unit = { text -> context.copyToClipboard(text) }
    when (tab) {
        PocketTab.DASHBOARD -> {
            val state by remember(ui) { derivedStateOf { ui.value.dashboard() } }
            val overlays = remember(state.settings.port, state.networkInfo) {
                NetworkAddressResolver.resolveOverlayUrls(state.settings.port, state.networkInfo)
            }
            DashboardScreen(
                state = state,
                baseUrl = state.baseUrl(),
                overlayEndpoints = overlays,
                onToggleServer = viewModel::toggleServer,
                onCopyText = copyText,
                onSelectModel = viewModel::selectAndLoadModel,
                onOpenModelsTab = openModels,
                onRequestBatteryExempt = { viewModel.requestBatteryOptimizationExemption() },
                onReclaimRam = viewModel::triggerShizukuRamReclaim,
                onClearKv = viewModel::clearKvCache,
                onEnterDashboardMode = { viewModel.setDashboardMode(true) },
            )
        }

        PocketTab.MODELS -> ModelsScreen(
            state = remember(ui) { derivedStateOf { ui.value.models() } }.value,
            onLoadModel = viewModel::selectAndLoadModel,
            onUnloadModel = viewModel::unloadActiveModel,
            onDownloadCatalog = viewModel::downloadCatalogModel,
            onPauseDownload = viewModel::pauseDownload,
            onCancelDownload = viewModel::cancelDownload,
            onImportGguf = importModel,
            onDeleteModel = viewModel::deleteLocalModel,
        )

        PocketTab.PLAYGROUND -> PlaygroundScreen(
            state = remember(ui) { derivedStateOf { ui.value.playground() } }.value,
            onSend = viewModel::sendPlaygroundMessage,
            onStop = viewModel::stopPlaygroundGeneration,
            onClear = viewModel::clearPlayground,
            onUpdateOptions = viewModel::updatePlaygroundOptions,
        )

        PocketTab.LOGS -> LogsScreen(
            state = remember(ui) { derivedStateOf { ui.value.logs() } }.value,
            onClearLogs = viewModel::clearLogs,
        )

        PocketTab.SETTINGS -> SettingsScreen(
            state = remember(ui) { derivedStateOf { ui.value.preferences() } }.value,
            selectedLanguageTag = remember(context) { AppLocaleManager.getSavedLanguageTag(context) },
            onSelectLanguage = { tag ->
                AppLocaleManager.applyLanguage(context, tag)
                viewModel.setAppLanguage(tag)
            },
            onUpdateSettings = viewModel::updateSettings,
            onUpdateAppearance = viewModel::updateAppearance,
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

@Composable
private fun DashboardUiState.baseUrl() = remember(settings.host, settings.port, networkInfo) {
    NetworkAddressResolver.resolveBaseUrl(settings.host, settings.port, networkInfo)
}

@Composable
private fun TabLabel(tab: PocketTab) {
    Text(
        text = stringResource(tab.labelRes),
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Walks the context wrapper chain to reach the hosting [Activity], if any. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Copies plain text to the clipboard, showing a confirmation on Android 12 and older. */
private fun Context.copyToClipboard(text: String) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(this, getString(R.string.toast_copied_clipboard), Toast.LENGTH_SHORT).show()
    }
}
