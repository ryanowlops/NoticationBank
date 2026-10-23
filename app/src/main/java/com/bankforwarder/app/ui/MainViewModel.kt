package com.bankforwarder.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bankforwarder.app.AppGraph
import com.bankforwarder.app.core.BankApps
import com.bankforwarder.app.data.LogEntry
import com.bankforwarder.app.data.SettingsSnapshot
import com.bankforwarder.app.net.WebhookPayload
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val settings: SettingsSnapshot = SettingsSnapshot(),
    val log: List<LogEntry> = emptyList(),
    val testInFlight: Boolean = false,
    val message: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val store = AppGraph.settingsStore

    private data class Transient(val testInFlight: Boolean = false, val message: String? = null)

    private val transient = MutableStateFlow(Transient())

    val uiState: StateFlow<MainUiState> =
        combine(store.settings, store.logEntries, transient) { settings, log, t ->
            MainUiState(
                settings = settings,
                log = log,
                testInFlight = t.testInFlight,
                message = t.message,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MainUiState())

    fun saveWebhookUrl(url: String) {
        viewModelScope.launch {
            store.setWebhookUrl(url)
            showMessage("Webhook URL saved")
        }
    }

    fun setListenToAllApps(enabled: Boolean) {
        viewModelScope.launch { store.setListenToAllApps(enabled) }
    }

    fun setBankSelected(packageName: String, selected: Boolean) {
        viewModelScope.launch { store.setBankSelected(packageName, selected) }
    }

    fun addCustomPackage(packageName: String) {
        viewModelScope.launch {
            store.addCustomPackage(packageName)
            showMessage("Added $packageName")
        }
    }

    fun removeCustomPackage(packageName: String) {
        viewModelScope.launch { store.removeCustomPackage(packageName) }
    }

    fun clearLog() {
        viewModelScope.launch { store.clearLog() }
    }

    /** Sends a mock MBBank deposit notification through the real webhook path. */
    fun sendTestWebhook() {
        if (transient.value.testInFlight) return
        viewModelScope.launch {
            transient.value = Transient(testInFlight = true)
            val settings = store.current()
            val url = settings.webhookUrl
            if (url.isBlank()) {
                transient.value = Transient()
                showMessage("Save a webhook URL first")
                return@launch
            }
            val now = System.currentTimeMillis()
            val payload = WebhookPayload(
                packageName = BankApps.KNOWN.first().packageName,
                title = "MBBank",
                text = "NAP 500000 VND vao tai khoan ***1234. So du: 1.500.000 VND",
                timestamp = now,
            )
            val result = AppGraph.webhookClient.postWithRetry(url, payload)
            store.appendLog(
                LogEntry(
                    packageName = payload.packageName,
                    title = payload.title,
                    text = payload.text,
                    timestamp = now,
                    httpStatus = result.httpStatus,
                    attempts = result.attempts,
                    success = result.success,
                    isTest = true,
                )
            )
            transient.value = Transient()
            showMessage(
                if (result.success) {
                    "Test sent — HTTP ${result.httpStatus} (attempt ${result.attempts})"
                } else {
                    "Test failed — ${result.error ?: "no response"} after ${result.attempts} attempt(s)"
                }
            )
        }
    }

    private fun showMessage(text: String) {
        transient.value = transient.value.copy(message = text)
        viewModelScope.launch {
            delay(4_000)
            if (transient.value.message == text) {
                transient.value = transient.value.copy(message = null)
            }
        }
    }
}
