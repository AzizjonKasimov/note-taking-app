package com.azizjon.notes.people.life

import com.azizjon.notes.life.LifeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Drafts a session on the PC left in the notes repo (`people/drafts/`), oldest first. They wait in
 * the Today box from Notes 2.6, and come with a sync of the notes repo.
 */
class PcDrafts(
    private val source: PeopleDrafts,
    private val scope: CoroutineScope,
    life: LifeRepository,
) {
    private val _drafts = MutableStateFlow<List<InboxDraft>>(emptyList())
    val drafts: StateFlow<List<InboxDraft>> = _drafts.asStateFlow()

    init {
        scope.launch { life.sync.map { it.lastSyncAt }.distinctUntilChanged().collect { refresh() } }
    }

    /** Reads the drafts waiting in the phone's copy of the notes repo. */
    fun refresh() {
        scope.launch { _drafts.value = runCatching { source.drafts() }.getOrDefault(emptyList()) }
    }

    /** Hides the draft at once, so a second tap cannot use it twice, then removes its file from the notes repo. */
    fun take(id: String): InboxDraft? {
        val draft = _drafts.value.firstOrNull { it.id == id } ?: return null
        _drafts.update { list -> list.filterNot { it.id == id } }
        scope.launch { runCatching { source.takeDraft(id) } }
        return draft
    }
}
