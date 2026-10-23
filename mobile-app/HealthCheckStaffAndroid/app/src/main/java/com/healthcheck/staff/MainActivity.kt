package com.healthcheck.staff

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.healthcheck.staff.ui.HealthCheckTheme
import com.healthcheck.staff.ui.ScannerScreen
import com.healthcheck.staff.ui.StaffHomeScreen
import com.healthcheck.staff.ui.StaffViewModel
import com.healthcheck.staff.v2.V2DemoEntry

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HealthCheckTheme {
                val vm: StaffViewModel = viewModel()
                val state by vm.state.collectAsStateWithLifecycle()
                val target = state.scanTarget
                // V2 Demo 只在 Debug 版提供（Release 版的 V2DemoEntry.AVAILABLE 為 false）
                val demoAvailable = V2DemoEntry.AVAILABLE && BuildConfig.DEBUG
                var showV2Demo by rememberSaveable { mutableStateOf(false) }
                if (demoAvailable && showV2Demo) {
                    V2DemoEntry.Screen(onBack = { showV2Demo = false })
                } else if (target != null) {
                    ScannerScreen(
                        target = target,
                        message = state.scanMessage,
                        onScanned = vm::onQrScanned,
                        onError = vm::onScanMessage,
                        onCancel = vm::cancelScan,
                    )
                } else {
                    StaffHomeScreen(vm, onOpenV2Demo = if (demoAvailable) ({ showV2Demo = true }) else null)
                }
            }
        }
    }
}
