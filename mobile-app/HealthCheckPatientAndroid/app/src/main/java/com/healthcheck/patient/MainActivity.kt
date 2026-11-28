package com.healthcheck.patient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.healthcheck.patient.ui.HealthCheckTheme
import com.healthcheck.patient.ui.PatientHomeScreen
import com.healthcheck.patient.ui.PatientIdScreen
import com.healthcheck.patient.ui.PatientViewModel
import com.healthcheck.patient.integrated.IntegratedDemoEntry
import com.healthcheck.patient.v2.V2DemoEntry

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HealthCheckTheme {
                val vm: PatientViewModel = viewModel()
                val patientId by vm.patientId.collectAsStateWithLifecycle()
                // V2 Demo 只在 Debug 版提供（Release 版的 V2DemoEntry.AVAILABLE 為 false）
                val demoAvailable = V2DemoEntry.AVAILABLE && BuildConfig.DEBUG
                var showV2Demo by rememberSaveable { mutableStateOf(false) }
                // 100 人合成排程：Debug 限定，連線本機展示後端（Release 版的 AVAILABLE 為 false）
                val integratedAvailable = IntegratedDemoEntry.AVAILABLE && BuildConfig.DEBUG
                var showIntegrated by rememberSaveable { mutableStateOf(false) }
                if (integratedAvailable && showIntegrated) {
                    IntegratedDemoEntry.Screen(onBack = { showIntegrated = false })
                } else if (demoAvailable && showV2Demo) {
                    V2DemoEntry.Screen(onBack = { showV2Demo = false })
                } else if (patientId == null) {
                    PatientIdScreen(
                        vm,
                        onOpenV2Demo = if (demoAvailable) ({ showV2Demo = true }) else null,
                        onOpenIntegrated = if (integratedAvailable) ({ showIntegrated = true }) else null,
                    )
                } else {
                    BackHandler { vm.backToInput() }
                    PatientHomeScreen(vm)
                }
            }
        }
    }
}
