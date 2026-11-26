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

    val suggestions: StateFlow<List<Suggestion>> = combine(query, repository.history) { q, rows -> rankSuggestions(q, listId, rows) }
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

data class SettingsState(val accountUserId: Long? = null, val displayName: String? = null, val email: String? = null)

class SettingsViewModel(repository: Repository) : ViewModel() {
    val state: StateFlow<SettingsState> = combine(repository.accountUserId, repository.displayName, repository.email) { id, name, email ->
        SettingsState(id, name, email)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsState())
}
