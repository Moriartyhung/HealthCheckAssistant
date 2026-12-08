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
import com.healthcheck.staff.integrated.IntegratedDemoEntry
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
                // V2.2：本機整合模式（Debug 版）以一鍵登入的整合流程作為唯一主要流程，啟動後直接進入。
                // Release 版的 IntegratedDemoEntry.AVAILABLE 為 false，仍使用原本的流程。
                val integratedAvailable = IntegratedDemoEntry.AVAILABLE && BuildConfig.DEBUG
                var showIntegrated by rememberSaveable { mutableStateOf(integratedAvailable) }
                if (integratedAvailable && showIntegrated) {
                    IntegratedDemoEntry.Screen(onBack = { showIntegrated = false })
                } else if (demoAvailable && showV2Demo) {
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
                    StaffHomeScreen(
                        vm,
                        // V2.2：不再提供舊版／模擬資料流程的選擇。
                        onOpenV2Demo = null,
                        onOpenIntegrated = if (integratedAvailable) ({ showIntegrated = true }) else null,
                    )
                }
            }
        }
    }
}
