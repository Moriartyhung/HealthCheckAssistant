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
    val patientId: String? = null,
    val view: MobilePatient? = null,
    val error: String? = null,
)

/**
 * V2.1 U1: the patient logs in with its own synthetic account and the shared demo password, the same identity as on
 * the Web. Only that visit's read model is polled; there is no roster to choose from. Credentials stay in this
 * ViewModel's memory and are dropped on logout.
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

    fun connect(baseUrl: String, rawAccount: String, password: String) {
        val account = rawAccount.trim().uppercase()
        if (!IntegratedDemoClient.patientAccount(account) || password.isEmpty()) {
            _state.update { it.copy(error = "請輸入受檢者代碼（例如 P001）與展示密碼") }
            return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val candidate = clientFactory(baseUrl, account, password)
                val view = candidate.me()
                client = candidate
                _state.value = PatientIntegratedState(connected = true, patientId = account, view = view)
                polling?.cancel()
                polling = viewModelScope.launch {
                    while (isActive) {
                        delay(intervalMs)
                        refresh()
                    }
                }
            } catch (e: IntegratedDemoException) {
                _state.update { it.copy(busy = false, error = e.text) }
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(busy = false, error = "伺服器位址格式不正確") }
            }
        }
    }

    suspend fun refresh() {
        val current = client ?: return
        try {
            val view = current.me()
            _state.update { if (it.connected) it.copy(view = view, error = null) else it }
        } catch (e: IntegratedDemoException) {
            // A failed refresh never leaves an outdated next station on screen.
            _state.update { if (it.connected) it.copy(view = null, error = e.text) else it }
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
