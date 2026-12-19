package com.pocketllm.api

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketllm.api.ui.AppViewModel
import com.pocketllm.api.ui.PocketLlmApp
import com.pocketllm.api.ui.theme.PocketLlmTheme

/**
 * Single activity entry point. Hosts the Compose UI, applies edge-to-edge drawing and owns the
 * activity-scoped [AppViewModel] (which survives configuration changes).
 *
 * Dynamic color is driven by the persisted user setting, so changing it in the settings tab
 * re-themes the whole app immediately.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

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
