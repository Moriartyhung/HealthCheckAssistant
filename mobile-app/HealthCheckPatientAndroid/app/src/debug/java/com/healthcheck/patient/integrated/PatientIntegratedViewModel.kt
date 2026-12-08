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

/** LIVE: reads succeed; RETRYING: automatic retries with back-off; STOPPED: no more automatic reads until retryNow(). */
enum class Link { LIVE, RETRYING, STOPPED }

data class PatientIntegratedState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val patientId: String? = null,
    val view: MobilePatient? = null,
    val error: String? = null,
    val link: Link = Link.LIVE,
    /** Consecutive failed reads since the last successful one. */
    val failures: Int = 0,
    /** Technical description of the last failure, for the diagnostics section only. */
    val failure: String? = null,
    /** The server answered 409 PLAN_NOT_ACTIVE: there is no applied plan right now. Not counted as a failure. */
    val planNotActive: Boolean = false,
    /** Set when the applied plan version changed while logged in; cleared by dismissNotice(). */
    val versionNotice: String? = null,
    val lastVersion: String? = null,
    /** Device time of the last successful read (only used to say how fresh the screen is). */
    val updatedAt: Long? = null,
)

/**
 * V2.1 U1: the patient logs in with its own synthetic account and the shared demo password, the same identity as on
 * the Web. Only that visit's read model (`integrated/mobile/me`) is polled; there is no roster to choose from.
 * Credentials stay in this ViewModel's memory and are dropped on logout.
 *
 * V2.1 M2: every login gets a new session number and only replies of the current session reach the state, so a
 * reply for a previous login can never show another patient's data. Failed reads are retried a limited number of
 * times with back-off ([retryDelaysMs]); then automatic reads stop until [retryNow]. A rejected login (401/403)
 * logs the patient out. A changed plan version raises [PatientIntegratedState.versionNotice].
 */
class PatientIntegratedViewModel(
    private val clientFactory: (baseUrl: String, account: String, password: String) -> IntegratedDemoClient =
        { url, account, password -> IntegratedDemoClient(url, account, password) },
    private val intervalMs: Long = 2_000,
    private val retryDelaysMs: List<Long> = listOf(2_000, 4_000, 8_000, 15_000, 30_000),
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _state = MutableStateFlow(PatientIntegratedState())
    val state: StateFlow<PatientIntegratedState> = _state.asStateFlow()
    private var client: IntegratedDemoClient? = null
    private var polling: Job? = null
    private var session = 0L

    /** Automatic retries after the first failed read, before reads stop. */
    val maxRetries: Int get() = retryDelaysMs.size

    fun connect(baseUrl: String, rawAccount: String, password: String) {
        val account = rawAccount.trim().uppercase()
        if (!IntegratedDemoClient.patientAccount(account) || password.isEmpty()) {
            _state.update { it.copy(error = "請輸入受檢者代碼（例如 P001）與展示密碼") }
            return
        }
        val id = ++session
        polling?.cancel()
        client = null
        // Nothing of a previous login stays on screen while the new one is checked.
        _state.value = PatientIntegratedState(busy = true)
        viewModelScope.launch {
            try {
                val candidate = clientFactory(baseUrl, account, password)
                val view = candidate.me()
                if (id != session) return@launch
                client = candidate
                _state.value = PatientIntegratedState(
                    connected = true, patientId = account, view = view, lastVersion = view.planVersion, updatedAt = now())
                startPolling(id, candidate)
            } catch (e: IntegratedDemoException) {
                if (id == session) _state.update { it.copy(busy = false, error = e.text) }
            } catch (e: IllegalArgumentException) {
                if (id == session) _state.update { it.copy(busy = false, error = "伺服器位址格式不正確") }
            }
        }
    }

    /** One immediate read for the current login. */
    suspend fun refresh() {
        val current = client ?: return
        poll(session, current)
    }

    /** Manual retry after automatic reads stopped (or to skip the back-off). */
    fun retryNow() {
        val current = client ?: return
        val id = session
        polling?.cancel()
        _state.update { it.copy(busy = true, failures = 0) }
        viewModelScope.launch {
            val keepGoing = poll(id, current)
            if (id != session) return@launch
            _state.update { it.copy(busy = false) }
            if (keepGoing) startPolling(id, current)
        }
    }

    fun dismissNotice() = _state.update { it.copy(versionNotice = null) }

    fun disconnect() {
        session++
        polling?.cancel()
        client = null
        _state.value = PatientIntegratedState()
    }

    override fun onCleared() {
        session++
        client = null
    }

    private fun startPolling(id: Long, current: IntegratedDemoClient) {
        polling?.cancel()
        polling = viewModelScope.launch {
            while (isActive && id == session) {
                val s = _state.value
                val wait = if (s.failures == 0) intervalMs else retryDelaysMs[(s.failures - 1).coerceIn(0, retryDelaysMs.lastIndex)]
                delay(wait)
                if (!poll(id, current)) break
            }
        }
    }

    /** Reads the patient's own visit once; returns false when automatic reads must stop. */
    private suspend fun poll(id: Long, current: IntegratedDemoClient): Boolean {
        val view = try {
            current.me()
        } catch (e: IntegratedDemoException) {
            return if (id == session) fail(id, e) else false
        }
        if (id != session) return false
        _state.update { s ->
            val before = s.lastVersion
            val changed = before != null && view.planVersion != null && view.planVersion != before
            s.copy(
                view = view, error = null, link = Link.LIVE, failures = 0, failure = null, planNotActive = false,
                versionNotice = if (changed) "檢查順序已更新，下一站已依新的安排顯示" else s.versionNotice,
                lastVersion = view.planVersion ?: before, updatedAt = now(),
            )
        }
        return true
    }

    private fun fail(id: Long, e: IntegratedDemoException): Boolean {
        val failure = "HTTP ${e.status} ${e.code ?: "—"}"
        when {
            e.status == 401 || e.status == 403 -> {
                // The account was rejected: log out instead of retrying with it.
                session++
                polling?.cancel()
                client = null
                _state.value = PatientIntegratedState(error = "登入已失效，請重新登入")
                return false
            }
            e.code == "PLAN_NOT_ACTIVE" -> {
                // No applied plan right now: an expected state, polled at the normal pace.
                _state.update {
                    it.copy(view = null, error = null, link = Link.LIVE, failures = 0, failure = failure, planNotActive = true)
                }
                return true
            }
            e.code == "INVALID_RESPONSE" -> {
                // Data that is not this patient's own synthetic visit is never retried automatically.
                _state.update {
                    it.copy(view = null, error = e.text, link = Link.STOPPED, failures = it.failures + 1, failure = failure,
                        planNotActive = false)
                }
                return false
            }
        }
        var stop = false
        _state.update {
            val failures = it.failures + 1
            stop = failures > maxRetries
            // A failed read never leaves an outdated next station on screen.
            it.copy(view = null, error = e.text, link = if (stop) Link.STOPPED else Link.RETRYING, failures = failures,
                failure = failure, planNotActive = false)
        }
        return !stop && id == session
    }
}
