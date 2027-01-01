package com.ashell.ssh

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ashell.data.HistoryEntry
import com.ashell.data.QuickCommand
import com.ashell.data.QuickCommandStore
import com.ashell.data.SessionHistoryStore
import com.ashell.data.SshSession
import com.ashell.data.VaultStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MultiTerminalUiState(
    val tabs: List<TerminalTab> = emptyList(),
    val activeId: String? = null,
    val sessions: List<SshSession> = emptyList(),
    val loading: Boolean = true,
    val draft: String = ""
)

/** One entry in the multi-session terminal strip. */
data class TerminalTab(
    val id: String,
    val name: String,
    val status: SshStatus,
    val statusText: String
)

/**
 * Owns one [TerminalViewModel] per connected SSH session so multiple SSH connections
 * stay alive in one TerminalActivity and can be switched instantly without reconnecting.
 */
class MultiTerminalViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val store = VaultStore(application)
    private val quickStore = QuickCommandStore(application)
    private val historyStore = SessionHistoryStore(application)
    private val sessions = LinkedHashMap<String, TerminalSession>()
    private val _state = MutableStateFlow(MultiTerminalUiState())
    val state: StateFlow<MultiTerminalUiState> = _state.asStateFlow()

    private val _quickCommands = MutableStateFlow<List<QuickCommand>>(quickStore.load())
    val quickCommands: StateFlow<List<QuickCommand>> = _quickCommands.asStateFlow()

    private class TerminalSession(
        val id: String,
        val vm: TerminalViewModel,
        val job: kotlinx.coroutines.Job
    )

    fun start(initialSessionId: String) {
        if (_state.value.loading && _state.value.activeId == null) {
            viewModelScope.launch {
                val vault = withContext(Dispatchers.IO) { store.load() }
                _state.update { it.copy(sessions = vault?.sessions.orEmpty()) }
                open(initialSessionId)
            }
        }
    }

    fun active(): TerminalViewModel? = activeId()?.let { sessions[it]?.vm }
    fun activeId(): String? = _state.value.activeId

    fun output(): SharedFlow<OutputChunk>? = active()?.output
    fun history(): StateFlow<List<HistoryEntry>>? = active()?.history
    fun snapshot(): TerminalSnapshot? = active()?.snapshotState()

    fun statusFor(id: String): SshStatus? = sessions[id]?.vm?.state?.value?.status

    fun open(sessionId: String) {
        val existing = sessions[sessionId]
        if (existing != null) {
            select(sessionId)
            return
        }
        val session = _state.value.sessions.firstOrNull { it.id == sessionId }
            ?: store.load()?.sessions?.firstOrNull { it.id == sessionId }
        if (session == null) return
        val vm = TerminalViewModel(app)
        val job = viewModelScope.launch {
            vm.state.collect { refreshTabs() }
        }
        sessions[sessionId] = TerminalSession(sessionId, vm, job)
        _state.update { it.copy(sessions = _state.value.sessions, activeId = sessionId) }
        vm.start(sessionId)
        refreshTabs()
    }

    fun select(sessionId: String) {
        if (!sessions.containsKey(sessionId)) {
            open(sessionId)
            return
        }
        _state.update { it.copy(activeId = sessionId) }
        refreshTabs()
    }

    fun close(sessionId: String) {
        val removed = sessions.remove(sessionId) ?: return
        removed.job.cancel()
        removed.vm.shutdown()
        val next = sessions.keys.lastOrNull()
        _state.update {
            it.copy(
                activeId = if (it.activeId == sessionId) next else it.activeId,
                tabs = tabsSnapshot()
            )
        }
        refreshTabs()
    }

    fun reconnectActive() {
        active()?.reconnect()
    }

    fun setDraft(text: String) {
        _state.update { it.copy(draft = text.replace("\r\n", "\n").replace('\r', '\n').trimEnd('\n')) }
    }

    fun clearDraft() {
        _state.update { it.copy(draft = "") }
    }

    fun executeDraft() {
        val vm = active() ?: return
        val text = _state.value.draft
        if (text.isBlank() || vm.state.value.status != SshStatus.Connected) return
        vm.executeHistoryCommand(text)
        clearDraft()
    }

    fun saveQuickCommand(name: String, command: String, id: String? = null): Result<List<QuickCommand>> =
        runCatching { quickStore.upsert(name, command, id) }.onSuccess { _quickCommands.value = it }

    fun quickCommandFromHistory(command: String, name: String = ""): Boolean {
        val (items, added) = quickStore.addFromHistory(command, name)
        _quickCommands.value = items
        return added
    }

    fun deleteQuickCommand(id: String) {
        _quickCommands.value = quickStore.delete(id)
    }

    fun clearActiveHistory() {
        active()?.clearHistory()
    }

    fun syncActiveHistory() {
        active()?.syncHistory()
    }

    private fun tabsSnapshot(): List<TerminalTab> =
        sessions.values.map { entry ->
            val s = entry.vm.state.value
            TerminalTab(
                id = entry.id,
                name = s.session?.name ?: entry.id,
                status = s.status,
                statusText = s.statusText
            )
        }

    private fun refreshTabs() {
        _state.update { it.copy(loading = false, tabs = tabsSnapshot()) }
    }

    override fun onCleared() {
        sessions.values.forEach { entry ->
            entry.job.cancel()
            entry.vm.shutdown()
        }
        sessions.clear()
        super.onCleared()
    }
}
