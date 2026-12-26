package uk.usyless.usystop.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.usyless.usystop.data.SelectedAppsStore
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

    private val _uiState = MutableStateFlow(
        UsyStopUiState(
            setupStatus = SetupChecker.check(application),
        ),
    )
    val uiState: StateFlow<UsyStopUiState> = _uiState.asStateFlow()

    init {
        loadAppsAndSelection()
    }

    fun refreshStatus() {
        val status = SetupChecker.check(getApplication())
        _uiState.update { it.copy(setupStatus = status) }
    }

    fun reloadApps() {
        loadAppsAndSelection()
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
        val updated = LinkedHashSet(_uiState.value.selectedPackages)
        if (!updated.add(packageName)) {
            updated.remove(packageName)
        }
        _uiState.update { it.copy(selectedPackages = updated) }
        persistSelection(updated)
    }

    fun clearSelection() {
        val empty = emptySet<String>()
        _uiState.update { it.copy(selectedPackages = empty) }
        persistSelection(empty)
    }

    private fun loadAppsAndSelection() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val app = getApplication<Application>()
            val installed = InstalledAppsRepository.loadLaunchableApps(app)
            val installedSet = installed.mapTo(HashSet(installed.size)) { it.packageName }
            val saved = SelectedAppsStore.load(app)
            // Keep only still-installed packages so uninstalled apps never linger in the batch.
            val pruned = saved.filterTo(LinkedHashSet()) { it in installedSet }
            if (pruned.size != saved.size) {
                persistSelection(pruned)
            }
            _uiState.update {
                it.copy(
                    setupStatus = SetupChecker.check(app),
                    apps = installed,
                    selectedPackages = pruned,
                    isLoadingApps = false,
                )
            }
        }
    }

    private fun persistSelection(packages: Set<String>) {
        val snapshot = packages.toList()
        viewModelScope.launch(Dispatchers.IO) {
            SelectedAppsStore.save(getApplication(), snapshot)
        }
    }

    override fun onCleared() {
        iconLoader.clear()
        super.onCleared()
    }
}
