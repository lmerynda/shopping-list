package com.lmerynda.shoppinglist.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lmerynda.shoppinglist.db.ItemEntity
import com.lmerynda.shoppinglist.db.ListEntity
import com.lmerynda.shoppinglist.db.ListSummary
import com.lmerynda.shoppinglist.db.Repository
import com.lmerynda.shoppinglist.db.isMine
import com.lmerynda.shoppinglist.domain.Suggestion
import com.lmerynda.shoppinglist.domain.normalizeItemName
import com.lmerynda.shoppinglist.domain.rankSuggestions
import com.lmerynda.shoppinglist.domain.sortCategories
import com.lmerynda.shoppinglist.sync.HttpError
import com.lmerynda.shoppinglist.sync.SyncApi
import com.lmerynda.shoppinglist.sync.SyncEngine
import kotlinx.coroutines.Dispatchers
import android.os.SystemClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface Screen {
    data object Home : Screen
    data class ListDetail(val listId: String) : Screen
    data object Settings : Screen
    data object SignIn : Screen
}

/** State-based navigation (a back stack of [Screen]s), the app-wide theme, and one-off messages for Home. */
class AppViewModel(private val repository: Repository) : ViewModel() {
    val backStack = mutableStateListOf<Screen>(Screen.Home)

    /** Shown once as a snackbar on Home, e.g. that a list open on screen was deleted by its owner. */
    val message = MutableStateFlow<String?>(null)

    /** The PWA opens the only list by itself once per app start. */
    var autoOpenedOnlyList = false

    val theme: StateFlow<String?> = repository.theme.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun open(screen: Screen) {
        backStack.add(screen)
    }

    /** Returns false when already at the root (let the system close the app). */
    fun back(): Boolean {
        if (backStack.size <= 1) return false
        backStack.removeAt(backStack.lastIndex)
        return true
    }

    /** `light`, `dark`, or null to follow the system. */
    fun setTheme(theme: String?) = viewModelScope.launch { repository.setTheme(theme) }

    /** Back to the lists, e.g. after signing in or out. */
    fun home() {
        backStack.clear()
        backStack.add(Screen.Home)
    }
}

private val NoSyncStatus = SyncStatus(signedIn = false, unsynced = 0, sessionLost = false, waitingLong = false, offlineLong = false)

/** When changes started waiting and when the server went out of reach, for the whole process (every screen). */
private object SyncClock {
    @Volatile var unsyncedSince = 0L
    @Volatile var unreachableSince = 0L
}

/** The sync line's state, shared by Home and the list screen. */
@OptIn(ExperimentalCoroutinesApi::class)
fun syncStatus(repository: Repository, sync: SyncEngine): Flow<SyncStatus> =
    combine(repository.accountUserId, repository.unsyncedCount, repository.sessionLost, sync.reachable) { userId, unsynced, lost, reachable ->
        listOf(userId != null, unsynced, lost, reachable)
    }.transformLatest { (signedIn, unsynced, lost, reachable) ->
        unsynced as Int
        val now = SystemClock.elapsedRealtime()
        SyncClock.unsyncedSince = if (unsynced > 0) SyncClock.unsyncedSince.takeIf { it > 0 } ?: now else 0
        SyncClock.unreachableSince = if (reachable == false) SyncClock.unreachableSince.takeIf { it > 0 } ?: now else 0
        while (true) {
            val at = SystemClock.elapsedRealtime()
            val waitingDue = if (SyncClock.unsyncedSince > 0) SyncClock.unsyncedSince + 3_000 - at else Long.MAX_VALUE
            val offlineDue = if (SyncClock.unreachableSince > 0) SyncClock.unreachableSince + 5_000 - at else Long.MAX_VALUE
            emit(SyncStatus(signedIn as Boolean, unsynced, lost as Boolean, waitingLong = waitingDue <= 0, offlineLong = offlineDue <= 0))
            val next = listOf(waitingDue, offlineDue).filter { it > 0 }.minOrNull() ?: break
            if (next == Long.MAX_VALUE) break
            delay(next)
        }
    }

data class HomeState(
    val loaded: Boolean = false,
    val lists: List<ListSummary> = emptyList(),
    val accountUserId: Long? = null,
    val displayName: String? = null,
    val sync: SyncStatus = NoSyncStatus,
    /** Who a list made now is shared with (default sharing). */
    val shareEmails: List<String> = emptyList(),
) {
    val itemsToBuy: Int get() = lists.sumOf { it.activeCount }
}

class HomeViewModel(private val repository: Repository, private val sync: SyncEngine) : ViewModel() {
    val state: StateFlow<HomeState> =
        combine(repository.listSummaries, repository.accountUserId, repository.displayName, syncStatus(repository, sync), repository.shareEmails) {
            lists, userId, name, sync, emails ->
            HomeState(loaded = true, lists = lists, accountUserId = userId, displayName = name, sync = sync, shareEmails = emails)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    /** Creates the list shared with exactly [shareEmails], the people the dialog showed. */
    fun createList(name: String, shareEmails: List<String>) = viewModelScope.launch { repository.createList(name, shareEmails) }

    /** The New list dialog's check of default sharing: running, fresh from the server, or the phone's saved copy. */
    enum class SharingCheck { CHECKING, FRESH, SAVED }

    val sharingCheck = MutableStateFlow(SharingCheck.FRESH)
    private var sharingJob: kotlinx.coroutines.Job? = null

    /** The New list dialog opened: get current default sharing (2 s at most), so it names the right people. */
    fun refreshSharing() {
        sharingJob?.cancel()
        sharingCheck.value = SharingCheck.CHECKING
        sharingJob = viewModelScope.launch {
            sharingCheck.value = if (sync.refreshShareSettings()) SharingCheck.FRESH else SharingCheck.SAVED
        }
    }
}

sealed interface ListState {
    data object Loading : ListState
    data object Gone : ListState
    data class Loaded(
        val list: ListEntity,
        val mine: Boolean,
        val active: List<ItemEntity>,
        val completed: List<ItemEntity>,
    ) : ListState
}

/** A snackbar on the list screen; [undoItemId] is the item an Undo puts back. */
data class ListMessage(val text: String, val undoItemId: String? = null)

class ListViewModel(private val repository: Repository, private val sync: SyncEngine, private val listId: String) : ViewModel() {
    val query = MutableStateFlow("")

    val state: StateFlow<ListState> = combine(repository.list(listId), repository.items(listId), repository.accountUserId) { list, items, userId ->
        if (list == null) {
            ListState.Gone
        } else {
            ListState.Loaded(
                list = list,
                mine = isMine(list.ownerId, userId),
                active = sortCategories(items.filter { it.status == ItemEntity.ACTIVE }),
                completed = sortCategories(items.filter { it.status == ItemEntity.COMPLETED }),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListState.Loading)

    /**
     * Names already active on this list are left out: tapping one would do nothing. A name that is on this list (checked)
     * is offered in the list's own spelling, so the chip reads "Milk" next to the checked "Milk", not a typed "milk".
     */
    val suggestions: StateFlow<List<Suggestion>> =
        combine(query, repository.history, repository.dictionary, repository.items(listId)) { q, rows, dictionary, items ->
            val active = items.filter { it.status == ItemEntity.ACTIVE }.mapTo(HashSet()) { it.normalizedName }
            val spelling = items.associate { it.normalizedName to it.name }
            rankSuggestions(q, listId, rows, dictionary, exclude = active).map { it.copy(name = spelling[it.normalizedName] ?: it.name) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncState: StateFlow<SyncStatus> = syncStatus(repository, sync).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NoSyncStatus)

    val messages = MutableSharedFlow<ListMessage>(extraBufferCapacity = 4)

    /** Adds the item and clears the composer, as the PWA does. A name already on the list says so instead of nothing. */
    fun add(name: String) {
        query.value = ""
        val trimmed = name.trim()
        val existing = (state.value as? ListState.Loaded)?.active?.firstOrNull { it.normalizedName == normalizeItemName(trimmed) }
        viewModelScope.launch {
            repository.addItem(listId, trimmed) // a duplicate still counts as a use in the dictionary, as on the server
            if (existing != null) messages.emit(ListMessage("Already on this list: ${existing.name}"))
        }
    }

    fun markBought(item: ItemEntity) = viewModelScope.launch {
        if (repository.markBought(item.id)) messages.emit(ListMessage("${item.name} checked", undoItemId = item.id))
    }

    fun reAdd(itemId: String) = viewModelScope.launch { repository.reAdd(itemId) }

    /** The list then reads as [ListState.Gone], which closes the screen. */
    fun delete() = viewModelScope.launch { repository.deleteList(listId) }
}

data class SettingsState(
    val accountUserId: Long? = null,
    val displayName: String? = null,
    val email: String? = null,
    val sessionLost: Boolean = false,
    val shareEmails: List<String> = emptyList(),
    val unsyncedCount: Int = 0,
    val sharesRejected: Boolean = false,
)

class SettingsViewModel(private val repository: Repository, private val sync: SyncEngine) : ViewModel() {
    private val account = combine(repository.accountUserId, repository.displayName, repository.email, repository.sessionLost) { id, name, email, lost ->
        SettingsState(id, name, email, lost)
    }

    val state: StateFlow<SettingsState> =
        combine(account, repository.shareEmails, repository.unsyncedCount, repository.sharesRejected) { state, emails, unsynced, rejected ->
            state.copy(shareEmails = emails, unsyncedCount = unsynced, sharesRejected = rejected)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsState())

    fun setShareEmails(emails: List<String>) {
        viewModelScope.launch { repository.setShareEmails(emails) }
    }

    fun signOut(then: () -> Unit) {
        viewModelScope.launch {
            sync.signOut()
            then()
        }
    }
}

data class SignInState(
    val step: Step = Step.REQUEST,
    val email: String = "",
    val displayName: String = "",
    val devCode: String? = null,
    val busy: Busy? = null,
    val error: String? = null,
    /** Bumped by each new code, so the code field starts empty for it. */
    val codeRequest: Int = 0,
    /**
     * Set after a lost session: signing in again must be the same account. Another account would replace this phone's
     * data, unsynced edits included, which only an explicit sign-out (with its warning) may do.
     */
    val recoveringEmail: String? = null,
    /** Bumped each time the server refuses a code: that code is cleared; after a network failure it stays, to retry. */
    val codeRefused: Int = 0,
) {
    enum class Step { REQUEST, VERIFY }
    enum class Busy { SENDING, VERIFYING }
}

/**
 * Email-code sign-in, the PWA's flow: request a code, then verify it. Signing in turns on sync.
 * The view model outlives a visit to the screen, so [start] begins each visit afresh, once (a rotation keeps the
 * visit), and a success is handed to the caller once rather than kept as state: a kept "signed in" flag sent the next
 * visit straight back home.
 */
class SignInViewModel(private val api: SyncApi, private val sync: SyncEngine, private val repository: Repository) : ViewModel() {
    val state = MutableStateFlow(SignInState())
    private var visit: String? = null

    /** A new visit: the request step, offering the last account again (the only choice after a lost session). */
    fun start(visit: String) {
        if (visit == this.visit) return
        this.visit = visit
        state.value = SignInState()
        viewModelScope.launch {
            val email = repository.email.first()
            val name = repository.displayName.first()
            val lost = repository.sessionLost.first()
            state.value = state.value.copy(email = email.orEmpty(), displayName = name.orEmpty(), recoveringEmail = email.takeIf { lost })
        }
    }

    fun requestCode(displayName: String, email: String) = run(SignInState.Busy.SENDING) {
        val code = api.requestCode(email.trim(), displayName.trim())
        state.value = state.value.copy(
            step = SignInState.Step.VERIFY, email = email.trim(), displayName = displayName.trim(), devCode = code,
            codeRequest = state.value.codeRequest + 1,
        )
    }

    /** A new code to the same address. */
    fun resendCode() = requestCode(state.value.displayName, state.value.email)

    fun verify(code: String, onSignedIn: () -> Unit) = run(SignInState.Busy.VERIFYING, onSuccess = onSignedIn) {
        sync.signIn(api.verify(state.value.email, code.trim()))
    }

    /** Editing the code clears the last error. */
    fun clearError() {
        if (state.value.error != null) state.value = state.value.copy(error = null)
    }

    fun changeEmail() {
        state.value = state.value.copy(step = SignInState.Step.REQUEST, devCode = null, error = null)
    }

    private fun run(busy: SignInState.Busy, onSuccess: () -> Unit = {}, block: suspend () -> Unit) {
        if (state.value.busy != null) return
        state.value = state.value.copy(busy = busy, error = null)
        viewModelScope.launch {
            var refused = false
            val error = try {
                withContext(Dispatchers.IO) { block() }
                null
            } catch (failure: HttpError) {
                refused = failure.message == "Invalid code"
                if (refused) "That code didn't work. Check it and try again." else failure.message
            } catch (failure: IOException) {
                "Can't reach the server. Check your connection and tap Sign in again."
            }
            state.value = state.value.copy(busy = null, error = error, codeRefused = state.value.codeRefused + if (refused) 1 else 0)
            if (error == null) onSuccess()
        }
    }
}
