package com.healthcheck.staff.integrated

import androidx.compose.runtime.Composable

/** Debug entry to the local 100-visit synthetic demo. Release builds use an empty stub in src/release. */
object IntegratedDemoEntry {
    const val AVAILABLE: Boolean = true

    @Composable
    fun Screen(onBack: () -> Unit) = StaffIntegratedScreen(onBack)
}
