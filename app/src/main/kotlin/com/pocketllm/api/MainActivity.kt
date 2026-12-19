package com.pocketllm.api

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketllm.api.system.AppLocaleManager
import com.pocketllm.api.ui.AppViewModel
import com.pocketllm.api.ui.PocketLlmApp
import com.pocketllm.api.ui.theme.PocketLlmTheme

/**
 * Single activity entry point. Hosts the Compose UI, applies edge-to-edge drawing, honors the
 * persisted per-app locale on Android 8–12 (Android 13+ uses platform LocaleManager), and owns
 * the activity-scoped [AppViewModel].
 */
class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            PocketLlmTheme(dynamicColor = state.settings.useDynamicColor) {
                PocketLlmApp(viewModel = viewModel)
            }
        }
    }
}
