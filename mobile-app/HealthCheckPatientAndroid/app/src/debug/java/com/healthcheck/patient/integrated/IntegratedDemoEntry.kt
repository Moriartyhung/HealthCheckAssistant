package com.healthcheck.patient.integrated

import androidx.compose.runtime.Composable

/** Debug entry to the local 100-visit synthetic demo. Release builds use an empty stub in src/release. */
object IntegratedDemoEntry {
    const val AVAILABLE: Boolean = true

    @Composable
    fun Screen(onBack: () -> Unit) = PatientIntegratedScreen(onBack)
}
