package com.healthcheck.patient.integrated

import androidx.compose.runtime.Composable

/** Release build: no synthetic demo client, no HTTP demo login and no entry button. */
object IntegratedDemoEntry {
    const val AVAILABLE: Boolean = false

    @Suppress("UNUSED_PARAMETER")
    @Composable
    fun Screen(onBack: () -> Unit) = Unit
}
