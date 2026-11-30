package com.hopa.feature.capabilities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hopa.capabilities.apps.AppIntentCatalog
import com.hopa.catalog.routing.AppLinks
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reads every installed app, the typed actions it declares, and its known links. */
@HiltViewModel
class AppCapabilitiesViewModel @Inject constructor(
    private val deps: CapabilitiesDependencies,
) : ViewModel() {
    private val _state = MutableStateFlow(AppCapabilitiesUiState())
    val state: StateFlow<AppCapabilitiesUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) {
                runCatching { deps.packages.installed() }.getOrDefault(emptyList())
            }
            val functions = runCatching { deps.appFunctions.snapshot() }.getOrNull()
            val packages = installed.map { it.packageName }.toSet()
            val handoffs = withContext(Dispatchers.IO) {
                runCatching { AppIntentCatalog.supported(deps.context, packages) }
                    .getOrDefault(emptyMap())
            }
            val apps = installed.map { app ->
                AppCapability(
                    packageName = app.packageName,
                    label = app.label,
                    version = app.version,
                    system = app.system,
                    functions = functions?.functions?.get(app.packageName).orEmpty(),
                    handoffs = handoffs[app.packageName].orEmpty(),
                    links = AppLinks.linksFor(app.packageName),
                )
            }
            _state.update {
                it.copy(
                    apps = apps,
                    loading = false,
                    functionsSource = functions?.source
                        ?: com.hopa.capabilities.apps.AppFunctionSource.NONE,
                    functionsReason = functions?.reason.orEmpty(),
                )
            }
        }
    }
}
