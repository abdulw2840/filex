package com.filex.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.filex.app.ui.browser.BrowserScreen
import com.filex.app.ui.browser.BrowserViewModel
import com.filex.app.ui.permission.PermissionScreen
import com.filex.app.ui.permission.StoragePermission
import com.filex.app.ui.settings.SettingsScreen
import com.filex.app.ui.theme.FilexTheme

class MainActivity : ComponentActivity() {
    private val vm: BrowserViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val settings by vm.settings.collectAsState()
            FilexTheme(settings.themeMode, settings.dynamicColor) {
                var granted by remember { mutableStateOf(StoragePermission.granted(this)) }
                var showSettings by rememberSaveable { mutableStateOf(false) }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    granted = StoragePermission.granted(this@MainActivity)
                    if (granted) vm.start()
                }
                val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                LaunchedEffect(granted) {
                    if (granted && Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                when {
                    !granted -> PermissionScreen { granted = StoragePermission.granted(this); if (granted) vm.start() }
                    showSettings -> SettingsScreen(vm) { showSettings = false }
                    else -> BrowserScreen(vm) { showSettings = true }
                }
            }
        }
    }
}
