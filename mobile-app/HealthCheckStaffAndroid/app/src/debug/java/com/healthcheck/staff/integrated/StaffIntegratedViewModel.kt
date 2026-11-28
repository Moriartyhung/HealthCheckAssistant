package com.healthcheck.staff.integrated

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.healthcheck.staff.scanner.QRScanner
import com.healthcheck.staff.ui.PATIENT_ID_MAX
import com.healthcheck.staff.ui.STATION_ID_MAX
import com.healthcheck.staff.ui.ScanTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A WS1 answer bound to the visit, station and plan version it was issued for. */
data class Confirmation(val reply: CheckReply, val patientId: String, val stationId: String, val planVersion: String)

data class StaffIntegratedState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val stations: List<MobileStationRef> = emptyList(),
    val patientCount: Int = 0,
    val stationId: String? = null,
    val station: MobileStation? = null,
    val patientId: String = "",
    val confirmation: Confirmation? = null,
    val success: String? = null,
    val error: String? = null,
    val scanTarget: ScanTarget? = null,
    val scanMessage: String? = null,
) {
    /** A confirmation is only usable while the station still shows the same active plan version. */
    val usableConfirmation: Confirmation?
        get() {
            val current = station ?: return null
            return confirmation?.takeIf {
                current.status == "ACTIVE" && current.guidanceAvailable && current.planVersion == it.planVersion
                    && current.station?.id == it.stationId
            }
        }
}

class StaffIntegratedViewModel(
    private val clientFactory: (baseUrl: String, account: String, password: String) -> IntegratedDemoClient =
        { url, account, password -> IntegratedDemoClient(url, account, password) },
    private val intervalMs: Long = 2_000,
) : ViewModel() {
    private val _state = MutableStateFlow(StaffIntegratedState())
    val state: StateFlow<StaffIntegratedState> = _state.asStateFlow()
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
                _state.update {
                    StaffIntegratedState(connected = true, stations = directory.stations.orEmpty(),
                        patientCount = directory.patientIds.orEmpty().size)
                }
            } catch (e: IntegratedDemoException) {
                _state.update { it.copy(busy = false, error = e.text) }
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(busy = false, error = "伺服器位址格式不正確") }
            }
        }
    }

    fun selectStation(raw: String) {
        val id = raw.trim().uppercase()
        if (!IntegratedDemoClient.validId(id)) {
            _state.update { it.copy(error = "請輸入站點代碼，例如 S001") }
            return
        }
        polling?.cancel()
        _state.update { it.copy(stationId = id, station = null, confirmation = null, success = null, error = null) }
        polling = viewModelScope.launch {
            while (isActive) {
                refresh(id)
                delay(intervalMs)
            }
        }
    }

    fun setPatient(raw: String) = _state.update {
        it.copy(patientId = raw.trim().uppercase(), confirmation = null, success = null, error = null)
    }

    suspend fun refresh(id: String) {
        val current = client ?: return
        try {
            val view = current.station(id)
            _state.update { if (it.stationId == id) it.copy(station = view) else it }
        } catch (e: IntegratedDemoException) {
            _state.update { if (it.stationId == id) it.copy(station = null, error = e.text) else it }
        }
    }

    /** WS1: qualification for the selected visit at the selected station on the currently applied plan. */
    fun check() {
        val s = _state.value
        val current = client ?: return
        val station = s.station
        val version = station?.planVersion
        if (s.busy || s.stationId == null) return
        if (!IntegratedDemoClient.validId(s.patientId)) {
            _state.update { it.copy(error = "請輸入或掃描受檢者代碼，例如 P001") }
            return
        }
        if (station == null || station.status != "ACTIVE" || !station.guidanceAvailable || version == null) {
            _state.update { it.copy(error = guidance(station?.status, false, station?.errorCode).message) }
            return
        }
        val patient = s.patientId
        val stationId = s.stationId
        _state.update { it.copy(busy = true, confirmation = null, success = null, error = null) }
        viewModelScope.launch {
            try {
                val reply = current.check(patient, stationId, version)
                _state.update { it.copy(busy = false, confirmation = Confirmation(reply, patient, stationId, version)) }
            } catch (e: IntegratedDemoException) {
                _state.update { it.copy(busy = false, error = e.text) }
                refresh(stationId)
            }
        }
    }

    /** WS2: completes exactly the occurrence the confirmation was issued for; the backend then replans. */
    fun complete() {
        val current = client ?: return
        val confirmation = _state.value.usableConfirmation ?: run {
            _state.update { it.copy(confirmation = null, error = "排程版本已更新，請重新判斷資格") }
            return
        }
        val code = confirmation.reply.code1 ?: return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val reply = current.complete(code, confirmation.patientId, confirmation.stationId,
                    confirmation.planVersion)
                _state.update {
                    it.copy(busy = false, confirmation = null,
                        success = (reply.message ?: "已完成") + "，系統正在重新排程")
                }
            } catch (e: IntegratedDemoException) {
                _state.update { it.copy(busy = false, confirmation = null, error = e.text) }
            }
            refresh(confirmation.stationId)
        }
    }

    fun startScan(target: ScanTarget) = _state.update { if (it.busy) it else it.copy(scanTarget = target, scanMessage = null) }
    fun cancelScan() = _state.update { it.copy(scanTarget = null, scanMessage = null) }
    fun onScanMessage(message: String) = _state.update { it.copy(scanMessage = message) }

    fun onQrScanned(raw: String): Boolean {
        val target = _state.value.scanTarget ?: return false
        val patient = target == ScanTarget.PATIENT
        val error = QRScanner.validate(raw, if (patient) PATIENT_ID_MAX else STATION_ID_MAX, if (patient) 'P' else 'S')
        if (error != null) {
            _state.update { it.copy(scanMessage = error) }
            return false
        }
        _state.update { it.copy(scanTarget = null, scanMessage = null) }
        if (patient) setPatient(raw) else selectStation(raw)
        return true
    }

    fun disconnect() {
        polling?.cancel()
        client = null
        _state.value = StaffIntegratedState()
    }

    override fun onCleared() {
        client = null
    }
}
