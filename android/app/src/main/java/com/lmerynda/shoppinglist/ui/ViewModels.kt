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
import com.lmerynda.shoppinglist.domain.rankSuggestions
import com.lmerynda.shoppinglist.domain.sortCategories
import com.lmerynda.shoppinglist.sync.HttpError
import com.lmerynda.shoppinglist.sync.SyncApi
import com.lmerynda.shoppinglist.sync.SyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class ListDetail(val listId: String) : Screen
    data object Settings : Screen
    data object SignIn : Screen
}

/** State-based navigation (a back stack of [Screen]s) and the app-wide theme. */
class AppViewModel(private val repository: Repository) : ViewModel() {
    val backStack = mutableStateListOf<Screen>(Screen.Home)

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

    fun setDarkTheme(dark: Boolean) = viewModelScope.launch { repository.setTheme(if (dark) "dark" else "light") }

    /** Back to the lists, e.g. after signing in or out. */
    fun home() {
        backStack.clear()
        backStack.add(Screen.Home)
    }
}

data class HomeState(
    val loaded: Boolean = false,
    val lists: List<ListSummary> = emptyList(),
    val accountUserId: Long? = null,
    val displayName: String? = null,
) {
    val itemsToBuy: Int get() = lists.sumOf { it.activeCount }
}

class HomeViewModel(private val repository: Repository) : ViewModel() {
    val state: StateFlow<HomeState> = combine(repository.listSummaries, repository.accountUserId, repository.displayName) { lists, userId, name ->
        HomeState(loaded = true, lists = lists, accountUserId = userId, displayName = name)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    fun createList(name: String) = viewModelScope.launch { repository.createList(name) }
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

class ListViewModel(private val repository: Repository, private val listId: String) : ViewModel() {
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

    val suggestions: StateFlow<List<Suggestion>> =
        combine(query, repository.history, repository.dictionary) { q, rows, dictionary -> rankSuggestions(q, listId, rows, dictionary) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Adds the item and clears the composer, as the PWA does (a duplicate is silently ignored). */
    fun add(name: String) {
        query.value = ""
        viewModelScope.launch { repository.addItem(listId, name) }
    }

    fun markBought(itemId: String) = viewModelScope.launch { repository.markBought(itemId) }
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
)

class SettingsViewModel(private val repository: Repository, private val sync: SyncEngine) : ViewModel() {
    private val account = combine(repository.accountUserId, repository.displayName, repository.email, repository.sessionLost) { id, name, email, lost ->
        SettingsState(id, name, email, lost)
    }

    val state: StateFlow<SettingsState> = combine(account, repository.shareEmails, repository.unsyncedCount) { state, emails, unsynced ->
        state.copy(shareEmails = emails, unsyncedCount = unsynced)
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
    val busy: Boolean = false,
    val error: String? = null,
    val signedIn: Boolean = false,
) {
    enum class Step { REQUEST, VERIFY }
}

/** Email-code sign-in, the PWA's flow: request a code, then verify it. Signing in turns on sync. */
class SignInViewModel(private val api: SyncApi, private val sync: SyncEngine, repository: Repository) : ViewModel() {
    val state = MutableStateFlow(SignInState())

    init {
        // After a lost session, offer the same account again.
        viewModelScope.launch {
            val email = repository.email.first()
            val name = repository.displayName.first()
            state.value = state.value.copy(email = email.orEmpty(), displayName = name.orEmpty())
        }
    }

    fun requestCode(displayName: String, email: String) = run {
        val code = api.requestCode(email.trim(), displayName.trim())
        state.value = state.value.copy(step = SignInState.Step.VERIFY, email = email.trim(), displayName = displayName.trim(), devCode = code)
    }

    fun verify(code: String) = run {
        sync.signIn(api.verify(state.value.email, code.trim()))
        state.value = state.value.copy(signedIn = true)
    }

    fun changeEmail() {
        state.value = state.value.copy(step = SignInState.Step.REQUEST, devCode = null, error = null)
    }

    private fun run(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.value = state.value.copy(busy = true, error = null)
        viewModelScope.launch {
            val error = try {
                withContext(Dispatchers.IO) { block() }
                null
            } catch (failure: HttpError) {
                if (failure.message == "Invalid code") "That code didn't work. Check it and try again." else failure.message
            } catch (failure: IOException) {
                "Can't reach the server. Your lists still work on this device."
            }
            state.value = state.value.copy(busy = false, error = error)
        }
    }
}
