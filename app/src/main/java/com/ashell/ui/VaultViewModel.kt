package com.ashell.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ashell.data.ImportResult
import com.ashell.data.HostSection
import com.ashell.data.MobaSyncConfig
import com.ashell.data.MobaImporter
import com.ashell.data.PortForward
import com.ashell.data.PortForwardStore
import com.ashell.data.SshSession
import com.ashell.data.Vault
import com.ashell.data.VaultStore
import com.ashell.ssh.KnownHostsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class HomeState(
    val loading: Boolean = true,
    val vault: Vault? = null,
    val importing: Boolean = false
)

class VaultViewModel(application: Application) : AndroidViewModel(application) {
    private val store = VaultStore(application)
    private val knownHosts = KnownHostsStore(application)
    private val forwardStore = PortForwardStore(application)
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val vault = withContext(Dispatchers.IO) { store.load() }
            _state.update { it.copy(loading = false, vault = vault) }
        }
    }

    fun importConfig(
        bytes: ByteArray,
        sourceName: String,
        masterPassword: String,
        onDone: (Result<ImportResult>) -> Unit
    ) {
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val imported = MobaImporter.import(
                        bytes = bytes,
                        masterPassword = masterPassword,
                        sourceName = sourceName
                    )
                    val merged = imported.vault.copy(
                        localSessions = _state.value.vault?.localSessions.orEmpty(),
                        syncConfig = _state.value.vault?.syncConfig
                    )
                    store.save(merged)
                    forwardStore.mergeImported(imported.portForwards)
                    imported.copy(vault = merged)
                }
            }
            _state.update {
                it.copy(
                    importing = false,
                    vault = result.getOrNull()?.vault ?: it.vault
                )
            }
            onDone(result)
        }
    }

    fun saveSession(
        session: SshSession,
        section: HostSection,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val current = _state.value.vault ?: Vault()
            val locals = current.localSessions.toMutableList()
            val mobas = current.mobaSessions.toMutableList()
            val target = when (section) {
                HostSection.Local -> locals
                HostSection.Moba -> mobas
            }
            val other = when (section) {
                HostSection.Local -> mobas
                HostSection.Moba -> locals
            }
            // Move the session if it previously lived in the other section.
            other.removeAll { it.id == session.id }
            val index = target.indexOfFirst { it.id == session.id }
            if (index >= 0) target[index] = session else target.add(session)
            val updated = current.copy(
                localSessions = locals,
                mobaSessions = mobas,
                importedSshCount = mobas.size,
                importedWithPasswordCount = mobas.count { it.hasPassword }
            )
            withContext(Dispatchers.IO) { store.save(updated) }
            _state.update { it.copy(vault = updated) }
            onDone()
        }
    }

    fun deleteSession(sessionId: String, section: HostSection? = null) {
        viewModelScope.launch {
            val current = _state.value.vault ?: return@launch
            val locals = if (section == null || section == HostSection.Local) {
                current.localSessions.filterNot { it.id == sessionId }
            } else {
                current.localSessions
            }
            val mobas = if (section == null || section == HostSection.Moba) {
                current.mobaSessions.filterNot { it.id == sessionId }
            } else {
                current.mobaSessions
            }
            val updated = current.copy(
                localSessions = locals,
                mobaSessions = mobas,
                importedSshCount = mobas.size,
                importedWithPasswordCount = mobas.count { it.hasPassword }
            )
            withContext(Dispatchers.IO) { store.save(updated) }
            withContext(Dispatchers.IO) { forwardStore.deleteSession(sessionId) }
            _state.update { it.copy(vault = updated) }
        }
    }

    fun clearSection(section: HostSection) {
        viewModelScope.launch {
            val current = _state.value.vault ?: return@launch
            val updated = if (section == HostSection.Local) {
                current.copy(localSessions = emptyList())
            } else {
                current.copy(
                    mobaSessions = emptyList(),
                    importedSshCount = 0,
                    importedWithPasswordCount = 0,
                    sourceName = "",
                    importedAt = 0L,
                    decryptedPasswordCount = 0,
                    skippedNonSshCount = 0,
                    importWarnings = emptyList(),
                    importMode = ""
                )
            }
            withContext(Dispatchers.IO) { store.save(updated) }
            val removedIds = if (section == HostSection.Local) current.localSessions.map { it.id }
            else current.mobaSessions.map { it.id }
            withContext(Dispatchers.IO) { removedIds.forEach { forwardStore.deleteSession(it) } }
            _state.update { it.copy(vault = updated) }
        }
    }

    /** Duplicates any session into the local section so MobaXterm sync cannot overwrite it. */
    fun copyToLocal(sessionId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            val current = _state.value.vault ?: return@launch
            val origin = current.sessions.firstOrNull { it.id == sessionId } ?: return@launch
            val copy = origin.copy(
                id = "local-${UUID.randomUUID()}",
                sourceSection = "",
                sourceEntry = "",
                warnings = emptyList()
            )
            val updated = current.copy(
                localSessions = current.localSessions + copy
            )
            withContext(Dispatchers.IO) { store.save(updated) }
            withContext(Dispatchers.IO) { forwardStore.copySession(origin.id, copy.id) }
            _state.update { it.copy(vault = updated) }
            onDone()
        }
    }

    fun saveSyncConfig(config: MobaSyncConfig?) {
        viewModelScope.launch {
            val current = _state.value.vault ?: return@launch
            val updated = current.copy(syncConfig = config)
            withContext(Dispatchers.IO) { store.save(updated) }
            _state.update { it.copy(vault = updated) }
        }
    }

    fun applySyncedVault(
        vault: Vault,
        portForwards: Map<String, List<PortForward>> = emptyMap()
    ) {
        viewModelScope.launch {
            val current = _state.value.vault
            val merged = vault.copy(
                localSessions = current?.localSessions.orEmpty(),
                syncConfig = vault.syncConfig ?: current?.syncConfig
            )
            withContext(Dispatchers.IO) { store.save(merged) }
            withContext(Dispatchers.IO) { forwardStore.mergeImported(portForwards) }
            _state.update { it.copy(vault = merged) }
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.clear()
                knownHosts.clear()
                forwardStore.clear()
            }
            _state.update { it.copy(vault = null) }
        }
    }
}
