package com.healthcheck.patient.integrated

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PatientIntegratedState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val patientIds: List<String> = emptyList(),
    val patientId: String? = null,
    val view: MobilePatient? = null,
    val error: String? = null,
)

/**
 * Polls only the selected synthetic visit's read model. Credentials stay in this ViewModel's memory and are
 * dropped on disconnect; switching visits clears the previous visit's data before the next response arrives.
 */
class PatientIntegratedViewModel(
    private val clientFactory: (baseUrl: String, account: String, password: String) -> IntegratedDemoClient =
        { url, account, password -> IntegratedDemoClient(url, account, password) },
    private val intervalMs: Long = 2_000,
) : ViewModel() {
    private val _state = MutableStateFlow(PatientIntegratedState())
    val state: StateFlow<PatientIntegratedState> = _state.asStateFlow()
    private var client: IntegratedDemoClient? = null
    private var polling: Job? = null

    fun connect(baseUrl: String, account: String, password: String) {
        if (account.isBlank() || password.isEmpty()) {
            _state.update { it.copy(error = "請輸入本機展示帳號與密碼") }
            return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val candidate = clientFactory(baseUrl, account.trim(), password)
                val directory = candidate.directory()
                client = candidate
                _state.update { PatientIntegratedState(connected = true, patientIds = directory.patientIds.orEmpty()) }
            } catch (e: IntegratedDemoException) {
                _state.update { it.copy(busy = false, error = e.text) }
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(busy = false, error = "伺服器位址格式不正確") }
            }
        }
    }

    fun select(raw: String) {
        val id = raw.trim().uppercase()
        if (!IntegratedDemoClient.validId(id)) {
            _state.update { it.copy(error = "請輸入合成受檢者代碼，例如 P001") }
            return
        }
        polling?.cancel()
        _state.update { it.copy(patientId = id, view = null, error = null) }
        polling = viewModelScope.launch {
            while (isActive) {
                refresh(id)
                delay(intervalMs)
            }
        }
    }

    suspend fun refresh(id: String) {
        val current = client ?: return
        try {
            val view = current.patient(id)
            _state.update { if (it.patientId == id) it.copy(view = view, error = null) else it }
        } catch (e: IntegratedDemoException) {
            // A failed refresh never leaves an outdated next station on screen.
            _state.update { if (it.patientId == id) it.copy(view = null, error = e.text) else it }
        }
    }

    fun disconnect() {
        polling?.cancel()
        client = null
        _state.value = PatientIntegratedState()
    }

    override fun onCleared() {
        client = null
    }
}
