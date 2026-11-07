package com.healthcheck.patient.v2

import androidx.compose.runtime.Composable
import com.healthcheck.patient.v2.ui.PatientV2DemoScreen

/**
 * Debug 版的 V2 Demo 進入點。Release 版在 src/release 有同名的空實作，
 * 因此 Demo 程式與虛構資料只會編進 Debug APK。
 */
object V2DemoEntry {
    const val AVAILABLE: Boolean = true

    @Composable
    fun Screen(onBack: () -> Unit) = PatientV2DemoScreen(onBack)
}
