package com.purposegate

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PurposeGateUiState(
    val apps: List<InstalledApp>? = null,
    val appsError: Boolean = false,
    val selected: Set<String> = emptySet(),
    val appUsageHistory: Map<String, AppUsageHistory> = emptyMap(),
    val serviceEnabled: Boolean = false,
    val strictExitEnabled: Boolean = false,
    val strictExitBusy: Boolean = false,
    val rootKeepAliveEnabled: Boolean = false,
    val rootKeepAliveBusy: Boolean = false,
    val usageAccess: Boolean = false,
    val globalRule: AppFocusRule = AppFocusRule(),
    val rules: Map<String, AppFocusRule> = emptyMap(),
    val ownRules: Set<String> = emptySet(),
    val alpha: Float = 1f,
    val scale: Float = 1f,
    val timerPresets: List<Int> = emptyList(),
    val purposePresets: List<String> = emptyList(),
    val bedtimeToday: LocalDate = LocalDate.now(),
    val bedtimePending: Boolean = false,
    val bedtimeDays: List<Int> = emptyList(),
    val bedtimeConfirmations: Set<String> = emptySet(),
    val bedtimeFailures: Set<String> = emptySet()
) {
    fun ruleFor(pkg: String) = rules[pkg] ?: globalRule
}

/** Activity-scoped state survives configuration changes and reads shared preferences on resume. */
internal class PurposeGateViewModel(
    application: Application
) : AndroidViewModel(application) {
    private val repository = PurposeGateRepository(application)
    private val mutableUiState = MutableStateFlow(repository.snapshot(PurposeGateUiState()))
    val uiState = mutableUiState.asStateFlow()
    private var loadJob: Job? = null
    private val usageReload = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    init {
        viewModelScope.launch {
            mutableUiState.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { visible ->
                if (visible) repository.changes.collect { refresh() }
            }
        }
        viewModelScope.launch {
            mutableUiState.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { visible ->
                if (visible) merge(repository.usageChanges, usageReload).collectLatest {
                    val selection = repository.selectedPackages()
                    val day = LocalDate.now()
                    val history = withContext(Dispatchers.IO) { repository.loadHistories(selection, day) }
                    if (LocalDate.now() == day) {
                        mutableUiState.update { state ->
                            if (state.selected == selection) state.copy(appUsageHistory = history) else state
                        }
                    }
                }
            }
        }
    }

    suspend fun loadDashboardUsage() = withContext(Dispatchers.IO) { repository.loadDashboardUsage() }

    fun refresh() {
        val previousDay = mutableUiState.value.bedtimeToday
        mutableUiState.update(repository::snapshot)
        if (mutableUiState.value.bedtimeToday != previousDay) usageReload.tryEmit(Unit)
    }

    fun setStrictExit(enabled: Boolean, onResult: (Boolean) -> Unit) {
        if (mutableUiState.value.strictExitBusy) return
        mutableUiState.update { it.copy(strictExitBusy = true) }
        viewModelScope.launch {
            val success = !enabled || withContext(Dispatchers.IO) { StrictTaskExit.isSupported() }
            if (success) repository.saveStrictExit(enabled)
            mutableUiState.update { repository.snapshot(it).copy(strictExitBusy = false) }
            onResult(success)
        }
    }

    fun setRootKeepAlive(enabled: Boolean, onResult: (Boolean) -> Unit) {
        if (mutableUiState.value.rootKeepAliveBusy) return
        mutableUiState.update { it.copy(rootKeepAliveBusy = true) }
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) { RootKeepAlive.configure(enabled) }
            if (success) repository.saveRootKeepAlive(enabled)
            mutableUiState.update { repository.snapshot(it).copy(rootKeepAliveBusy = false) }
            onResult(success)
        }
    }

    fun onResume() {
        refresh()
        viewModelScope.launch(Dispatchers.IO) { repository.refreshBedtime() }
        if (repository.rootKeepAliveNeedsUpdate()) setRootKeepAlive(true) { }
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repository.loadApps() } }
            mutableUiState.update { state ->
                state.copy(apps = result.getOrElse { state.apps.orEmpty() }, appsError = result.isFailure)
            }
        }
    }

    private inline fun change(action: () -> Unit) { action(); refresh() }
    fun selectApp(pkg: String, selected: Boolean) = change { repository.selectApp(pkg, selected) }
    fun saveRule(pkg: String?, rule: AppFocusRule?) = change { repository.saveRule(pkg, rule) }
    fun saveAlpha(value: Float) = change { repository.saveAlpha(value) }
    fun saveScale(value: Float) = change { repository.saveScale(value) }
    fun saveTimers(values: List<Int>) = change { repository.saveTimers(values) }
    fun savePurposes(values: List<String>) = change { repository.savePurposes(values) }
}
