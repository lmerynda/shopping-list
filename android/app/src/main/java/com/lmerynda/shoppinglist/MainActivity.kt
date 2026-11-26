package com.lmerynda.shoppinglist

import android.app.Application
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lmerynda.shoppinglist.db.AppDatabase
import com.lmerynda.shoppinglist.sync.SyncApi
import com.lmerynda.shoppinglist.sync.SyncEngine
import com.lmerynda.shoppinglist.db.Repository
import com.lmerynda.shoppinglist.ui.AppViewModel
import com.lmerynda.shoppinglist.ui.GroceriesTheme
import com.lmerynda.shoppinglist.ui.HomeScreen
import com.lmerynda.shoppinglist.ui.HomeViewModel
import com.lmerynda.shoppinglist.ui.ListScreen
import com.lmerynda.shoppinglist.ui.ListViewModel
import com.lmerynda.shoppinglist.ui.Screen
import com.lmerynda.shoppinglist.ui.SettingsScreen
import com.lmerynda.shoppinglist.ui.SettingsViewModel
import com.lmerynda.shoppinglist.ui.SignInScreen
import com.lmerynda.shoppinglist.ui.SignInViewModel
import com.lmerynda.shoppinglist.ui.exposeTestTags

/** Holds the one database, sync engine and repository for the process. */
class ShoppingApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.open(this) }
    val api: SyncApi by lazy { SyncApi(BuildConfig.API_URL) }
    val sync: SyncEngine by lazy { SyncEngine(this, database, api) }
    val repository: Repository by lazy { Repository(database, sync) }

    override fun onCreate() {
        super.onCreate()
        sync.watchNetwork()
    }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as ShoppingApp

    override fun onStart() {
        super.onStart()
        app.sync.onForeground()
    }

    override fun onStop() {
        app.sync.onBackground()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = app.repository
        val sync = app.sync
        val api = app.api
        setContent {
            val app: AppViewModel = viewModel { AppViewModel(repository) }
            val theme by app.theme.collectAsStateWithLifecycle()
            val dark = when (theme) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            GroceriesTheme(dark) {
                Surface(Modifier.fillMaxSize().exposeTestTags(), color = MaterialTheme.colorScheme.surface) {
                    AppContent(app, repository, sync, api, dark)
                }
            }
        }
    }
}

@Composable
private fun AppContent(app: AppViewModel, repository: Repository, sync: SyncEngine, api: SyncApi, dark: Boolean) {
    BackHandler(enabled = app.backStack.size > 1) { app.back() }
    when (val screen = app.backStack.last()) {
        Screen.Home -> {
            val vm: HomeViewModel = viewModel { HomeViewModel(repository) }
            val state by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(state.loaded, state.lists.size) {
                if (state.loaded && state.lists.size == 1 && !app.autoOpenedOnlyList) {
                    app.autoOpenedOnlyList = true
                    app.open(Screen.ListDetail(state.lists[0].id))
                }
            }
            HomeScreen(
                state = state,
                onOpenList = { app.open(Screen.ListDetail(it)) },
                onOpenSettings = { app.open(Screen.Settings) },
                onCreateList = { vm.createList(it) },
            )
        }
        is Screen.ListDetail -> {
            val vm: ListViewModel = viewModel(key = "list-${screen.listId}") { ListViewModel(repository, screen.listId) }
            val state by vm.state.collectAsStateWithLifecycle()
            val query by vm.query.collectAsStateWithLifecycle()
            val suggestions by vm.suggestions.collectAsStateWithLifecycle()
            ListScreen(
                state = state,
                query = query,
                suggestions = suggestions,
                onQueryChange = { vm.query.value = it },
                onAdd = vm::add,
                onMarkBought = { vm.markBought(it) },
                onReAdd = { vm.reAdd(it) },
                onDelete = { vm.delete() },
                onBack = { app.back() },
                onGone = { if (app.backStack.lastOrNull() == screen) app.back() },
                onOpenSettings = { app.open(Screen.Settings) },
            )
        }
        Screen.Settings -> {
            val vm: SettingsViewModel = viewModel { SettingsViewModel(repository, sync) }
            val state by vm.state.collectAsStateWithLifecycle()
            SettingsScreen(
                state = state,
                dark = dark,
                onDarkChange = { app.setDarkTheme(it) },
                onSignIn = { app.open(Screen.SignIn) },
                onShareEmailsChange = vm::setShareEmails,
                onSignOut = { vm.signOut { app.home() } },
                onBack = { app.back() },
            )
        }
        Screen.SignIn -> {
            val vm: SignInViewModel = viewModel { SignInViewModel(api, sync, repository) }
            val state by vm.state.collectAsStateWithLifecycle()
            SignInScreen(
                state = state,
                onRequestCode = vm::requestCode,
                onVerify = vm::verify,
                onChangeEmail = vm::changeEmail,
                onDone = { app.home() },
                onBack = { app.back() },
            )
        }
    }
}

object AppInfo {
    const val TITLE = "Groceries"
}
