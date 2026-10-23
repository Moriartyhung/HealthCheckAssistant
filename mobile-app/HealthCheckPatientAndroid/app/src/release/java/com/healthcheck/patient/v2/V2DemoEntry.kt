package com.healthcheck.patient.v2

import androidx.compose.runtime.Composable

/** Release 版：沒有 V2 Demo。入口按鈕不顯示，也不包含任何 Demo 程式或虛構資料。 */
object V2DemoEntry {
    const val AVAILABLE: Boolean = false

    @Suppress("UNUSED_PARAMETER")
    @Composable
    fun Screen(onBack: () -> Unit) = Unit
}
