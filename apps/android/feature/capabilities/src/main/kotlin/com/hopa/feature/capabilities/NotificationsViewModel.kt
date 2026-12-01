package com.hopa.feature.capabilities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Today's digest and the per-app opt-in list. Nothing here reads a body. */
@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val deps: CapabilitiesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(NotificationsUiState())
    val state: StateFlow<NotificationsUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) {
                runCatching { deps.packages.installed() }.getOrDefault(emptyList())
            }
            val allowed = runCatching { deps.settings.settings.first().notificationApps }
                .getOrDefault(emptySet())
            val entries = withContext(Dispatchers.IO) {
                runCatching { deps.notifications.today() }.getOrDefault(emptyList())
            }
            val apps = installed
                .filter {
                    it.packageName != deps.context.packageName &&
                        it.label.isNotBlank() &&
                        it.packageName.isNotBlank()
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
                .map { AllowedApp(it.packageName, it.label, it.packageName in allowed) }
            _state.value = NotificationsUiState(entries = entries, apps = apps, loading = false)
        }
    }

    fun toggle(packageName: String, allowed: Boolean) {
        viewModelScope.launch {
            deps.settings.update { current ->
                current.copy(
                    notificationApps = if (allowed) {
                        current.notificationApps + packageName
                    } else {
                        current.notificationApps - packageName
                    },
                )
            }
            refresh()
        }
    }

    fun clearOne(postedAt: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.notifications.clearOne(postedAt) }
            }
            refresh()
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { deps.notifications.clear() }
            }
            refresh()
        }
    }
}
