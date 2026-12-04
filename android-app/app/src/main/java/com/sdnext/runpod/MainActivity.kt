package com.sdnext.runpod

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sdnext.runpod.data.MainTab
import com.sdnext.runpod.ui.GalleryScreen
import com.sdnext.runpod.ui.MainUiState
import com.sdnext.runpod.ui.MainViewModel
import com.sdnext.runpod.ui.PodLogDialog
import com.sdnext.runpod.ui.PodsScreen
import com.sdnext.runpod.ui.SDNextRunPodTheme
import com.sdnext.runpod.ui.SettingsScreen
import com.sdnext.runpod.ui.WebUiScreen

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(state.selectedTab, state.isWebUiFullscreen, state.config.keepScreenOn) {
                val keepOn = state.selectedTab == MainTab.WEBUI && state.config.keepScreenOn
                if (keepOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (state.selectedTab == MainTab.WEBUI && state.isWebUiFullscreen) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }

            LaunchedEffect(Unit) {
                viewModel.toastEvents.collect { msg ->
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }

            SDNextRunPodTheme {
                AdaptiveAppShell(state = state, viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun AdaptiveAppShell(
    state: MainUiState,
    viewModel: MainViewModel
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val snackbarHostState = remember { SnackbarHostState() }
    var keepWebViewAlive by remember { mutableStateOf(false) }

    LaunchedEffect(state.selectedTab, state.resolvedWebUiUrl) {
        if (state.selectedTab == MainTab.WEBUI && state.resolvedWebUiUrl.isNotBlank()) {
            keepWebViewAlive = true
        } else if (state.resolvedWebUiUrl.isBlank()) {
            keepWebViewAlive = false
        }
    }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearError()
        }
    }

    val hideChrome = state.selectedTab == MainTab.WEBUI && state.isWebUiFullscreen

    Scaffold(
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        bottomBar = {
            if (!isLandscape && !hideChrome) {
                NavigationBar {
                    MainTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = state.selectedTab == tab,
                            onClick = { viewModel.selectTab(tab) },
                            icon = { TabIcon(tab) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isLandscape && !hideChrome) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    MainTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = state.selectedTab == tab,
                            onClick = { viewModel.selectTab(tab) },
                            icon = { TabIcon(tab) },
                            label = { Text(tab.label) },
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                // Keep embedded SD.Next WebView mounted across tab switches once activated
                if (keepWebViewAlive || state.selectedTab == MainTab.WEBUI) {
                    WebUiScreen(state = state, viewModel = viewModel)
                }

                if (state.selectedTab != MainTab.WEBUI) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        when (state.selectedTab) {
                            MainTab.PODS -> PodsScreen(state = state, viewModel = viewModel)
                            MainTab.GALLERY -> GalleryScreen(state = state, viewModel = viewModel)
                            MainTab.SETTINGS -> SettingsScreen(state = state, viewModel = viewModel)
                            MainTab.WEBUI -> Unit
                        }
                    }
                }
            }
        }
    }

    if (state.showLogsModal) {
        PodLogDialog(state = state, viewModel = viewModel)
    }
}

@Composable
private fun TabIcon(tab: MainTab) {
    when (tab) {
        MainTab.PODS -> Icon(Icons.Default.Cloud, contentDescription = tab.label)
        MainTab.WEBUI -> Icon(Icons.Default.Web, contentDescription = tab.label)
        MainTab.GALLERY -> Icon(Icons.Default.PhotoLibrary, contentDescription = tab.label)
        MainTab.SETTINGS -> Icon(Icons.Default.Settings, contentDescription = tab.label)
    }
}
