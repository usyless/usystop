package uk.usyless.usystop.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uk.usyless.usystop.data.SelectedAppsStore
import uk.usyless.usystop.service.ForceStopNodeMatcher
import uk.usyless.usystop.system.InstalledAppsRepository
import uk.usyless.usystop.system.LaunchableApp
import uk.usyless.usystop.system.SetupChecker
import uk.usyless.usystop.system.SetupStatus

enum class AppListFilter {
    ALL,
    SELECTED,
}

data class UsyStopUiState(
    val setupStatus: SetupStatus,
    val apps: List<LaunchableApp> = emptyList(),
    val selectedPackages: Set<String> = emptySet(),
    val searchQuery: String = "",
    val filter: AppListFilter = AppListFilter.ALL,
    val showSystemApps: Boolean = false,
    val isLoadingApps: Boolean = true,
) {
    val visibleApps: List<LaunchableApp>
        get() {
            val query = searchQuery.trim()
            return apps.filter { app ->
                val passesSystem = showSystemApps || !app.isSystemApp || app.packageName in selectedPackages
                val passesFilter = when (filter) {
                    AppListFilter.ALL -> true
                    AppListFilter.SELECTED -> app.packageName in selectedPackages
                }
                val passesQuery = query.isEmpty() ||
                    app.label.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true)
                passesSystem && passesFilter && passesQuery
            }
        }

    val selectedCount: Int
        get() = selectedPackages.size
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val iconLoader = AppIconLoader(application)

    private val persistMutex = Mutex()
    private var pendingPersistJob: Job? = null
    private var loadAppsJob: Job? = null
    private var hasCompletedInitialLoad = false

    private val _uiState = MutableStateFlow(
        UsyStopUiState(
            setupStatus = SetupChecker.checkFast(application),
        ),
    )
    val uiState: StateFlow<UsyStopUiState> = _uiState.asStateFlow()

    init {
        loadDeviceSummaryAsync()
        loadAppsAndSelection(showSpinner = true)
    }

    fun onResume() {
        val status = SetupChecker.checkFast(getApplication())
        _uiState.update { it.copy(setupStatus = status) }
        if (hasCompletedInitialLoad) {
            loadAppsAndSelection(showSpinner = false)
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectFilter(filter: AppListFilter) {
        _uiState.update { it.copy(filter = filter) }
    }

    fun toggleShowSystemApps() {
        _uiState.update { it.copy(showSystemApps = !it.showSystemApps) }
    }

    fun togglePackage(packageName: String) {
        var snapshot: Set<String> = emptySet()
        _uiState.update { current ->
            val updated = LinkedHashSet(current.selectedPackages)
            if (!updated.add(packageName)) {
                updated.remove(packageName)
            }
            snapshot = updated
            current.copy(selectedPackages = updated)
        }
        persistSelection(snapshot)
    }

    fun clearSelection() {
        val empty = emptySet<String>()
        _uiState.update { it.copy(selectedPackages = empty) }
        persistSelection(empty)
    }

    fun restoreSelection(packages: Set<String>) {
        val restored = LinkedHashSet(packages)
        _uiState.update { it.copy(selectedPackages = restored) }
        persistSelection(restored)
    }

    fun flushSelectionBeforeForceStop(onReady: () -> Unit) {
        val job = pendingPersistJob
        if (job == null || job.isCompleted) {
            onReady()
            return
        }
        viewModelScope.launch {
            job.join()
            onReady()
        }
    }

    private fun loadDeviceSummaryAsync() {
        viewModelScope.launch {
            val summary = SetupChecker.loadDeviceSummary()
            _uiState.update {
                it.copy(setupStatus = it.setupStatus.copy(deviceSummary = summary))
            }
        }
    }

    private fun loadAppsAndSelection(showSpinner: Boolean) {
        loadAppsJob?.cancel()
        loadAppsJob = viewModelScope.launch {
            if (showSpinner) {
                _uiState.update { it.copy(isLoadingApps = true) }
            }
            val app = getApplication<Application>()
            pendingPersistJob?.join()
            val installed = InstalledAppsRepository.loadLaunchableApps(app)
            val saved = withContext(Dispatchers.IO) { SelectedAppsStore.load(app) }
            val selfPackage = app.packageName

            // Prune only genuinely uninstalled apps (or self/Settings), never temporarily
            // disabled/archived apps or when a transient query returns empty.
            val pruned = if (installed.isEmpty()) {
                saved
            } else {
                val launchableSet = installed.mapTo(HashSet(installed.size)) { it.packageName }
                withContext(Dispatchers.IO) {
                    saved.filterTo(LinkedHashSet()) { pkg ->
                        pkg != selfPackage &&
                            pkg != ForceStopNodeMatcher.SETTINGS_PACKAGE &&
                            (pkg in launchableSet || InstalledAppsRepository.isPackageInstalled(app, pkg))
                    }
                }
            }
            if (pruned.size != saved.size) {
                persistSelection(pruned)
            }
            hasCompletedInitialLoad = true
            _uiState.update {
                it.copy(
                    setupStatus = SetupChecker.checkFast(app),
                    apps = installed,
                    selectedPackages = pruned,
                    isLoadingApps = false,
                )
            }
        }
    }

    private fun persistSelection(packages: Set<String>) {
        val snapshot = packages.toList()
        val previousJob = pendingPersistJob
        pendingPersistJob = viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            previousJob?.join()
            persistMutex.withLock {
                SelectedAppsStore.save(getApplication(), snapshot)
            }
        }
    }

    override fun onCleared() {
        iconLoader.clear()
    }
}
