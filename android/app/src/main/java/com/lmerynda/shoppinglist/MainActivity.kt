package com.lmerynda.shoppinglist

import android.app.Application
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.lmerynda.shoppinglist.ui.GoogleResult
import com.lmerynda.shoppinglist.ui.SignInScreen
import com.lmerynda.shoppinglist.ui.requestGoogleIdToken
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import com.lmerynda.shoppinglist.ui.SignInViewModel
import com.lmerynda.shoppinglist.ui.ScanPhase
import com.lmerynda.shoppinglist.ui.ScanScreen
import com.lmerynda.shoppinglist.ui.ScanViewModel
import androidx.compose.ui.platform.LocalContext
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
        MainScope().launch { repository.respellItemHistory() }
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
                    AppContent(app, repository, sync, api, theme)
                }
            }
        }
    }
}

/**
 * The screen on top of the back stack, with a short slide and fade: forward slides in from the right, back from the
 * left. Each screen's view model is fetched inside its own branch.
 */
@Composable
private fun AppContent(app: AppViewModel, repository: Repository, sync: SyncEngine, api: SyncApi, theme: String?) {
    BackHandler(enabled = app.backStack.size > 1) { app.back() }
    var depth by remember { mutableIntStateOf(app.backStack.size) }
    val forward = app.backStack.size >= depth
    depth = app.backStack.size
    AnimatedContent(
        targetState = app.backStack.last(),
        transitionSpec = {
            val direction = if (forward) 1 else -1
            (slideInHorizontally(tween(220)) { width -> direction * width / 6 } + fadeIn(tween(220)))
                .togetherWith(slideOutHorizontally(tween(180)) { width -> -direction * width / 6 } + fadeOut(tween(180)))
        },
        label = "screen",
    ) { screen -> ScreenContent(screen, app, repository, sync, api, theme) }
}

@Composable
private fun ScreenContent(screen: Screen, app: AppViewModel, repository: Repository, sync: SyncEngine, api: SyncApi, theme: String?) {
    when (screen) {
        Screen.Home -> {
            val vm: HomeViewModel = viewModel { HomeViewModel(repository, sync) }
            val state by vm.state.collectAsStateWithLifecycle()
            val message by app.message.collectAsStateWithLifecycle()
            LaunchedEffect(state.loaded, state.lists.size) {
                if (state.loaded && state.lists.size == 1 && !app.autoOpenedOnlyList) {
                    app.autoOpenedOnlyList = true
                    app.open(Screen.ListDetail(state.lists[0].id))
                }
            }
            HomeScreen(
                state = state,
                message = message,
                onMessageShown = { app.message.value = null },
                onOpenList = { app.open(Screen.ListDetail(it)) },
                onOpenSettings = { app.open(Screen.Settings) },
                onSignIn = { app.open(Screen.SignIn) },
                sharingCheck = vm.sharingCheck.collectAsStateWithLifecycle().value,
                onCreateList = { name, emails -> vm.createList(name, emails) },
                onNewListOpened = { vm.refreshSharing() },
            )
        }
        is Screen.ListDetail -> {
            val vm: ListViewModel = viewModel(key = "list-${screen.listId}") { ListViewModel(repository, sync, screen.listId) }
            val state by vm.state.collectAsStateWithLifecycle()
            val query by vm.query.collectAsStateWithLifecycle()
            val suggestions by vm.suggestions.collectAsStateWithLifecycle()
            val syncStatus by vm.syncState.collectAsStateWithLifecycle()
            ListScreen(
                state = state,
                query = query,
                suggestions = suggestions,
                sync = syncStatus,
                messages = vm.messages,
                onQueryChange = { vm.query.value = it },
                onAdd = vm::add,
                onMarkBought = { vm.markBought(it) },
                onReAdd = { vm.reAdd(it) },
                onDelete = { vm.delete() },
                onBack = { app.back() },
                onGone = { deletedHere, name ->
                    if (app.backStack.lastOrNull() == screen) {
                        // Deleted elsewhere (by its owner, on another device): say why the list closed.
                        if (!deletedHere) app.message.value = "“${name ?: "This list"}” was deleted by its owner"
                        app.back()
                    }
                },
                onSignIn = { app.open(Screen.SignIn) },
                onScanPhoto = { app.open(Screen.Scan(screen.listId, it)) },
            )
        }
        is Screen.Scan -> {
            val application = LocalContext.current.applicationContext as Application
            val vm: ScanViewModel = viewModel(key = "scan-${screen.listId}-${screen.photoUri}") {
                ScanViewModel(application, repository, sync, screen.listId, screen.photoUri)
            }
            val state by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(state.phase) {
                if (state.phase == ScanPhase.Added && app.backStack.lastOrNull() == screen) app.back()
            }
            ScanScreen(
                state = state,
                onRename = vm::rename,
                onQuantity = vm::setQuantity,
                onRemove = vm::remove,
                onAddLine = vm::addLine,
                onAddAll = vm::addAll,
                onBetterScan = vm::betterScan,
                onBack = { app.back() },
            )
        }
        Screen.Settings -> {
            val vm: SettingsViewModel = viewModel { SettingsViewModel(repository, sync) }
            val state by vm.state.collectAsStateWithLifecycle()
            SettingsScreen(
                state = state,
                theme = theme,
                onThemeChange = { app.setTheme(it) },
                onSignIn = { app.open(Screen.SignIn) },
                onShareEmailsChange = vm::setShareEmails,
                onSignOut = { vm.signOut { app.home() } },
                onBack = { app.back() },
            )
        }
        Screen.SignIn -> {
            val vm: SignInViewModel = viewModel { SignInViewModel(api, sync, repository) }
            // One id per visit, kept across a rotation or theme change (rememberSaveable), new when the screen is opened.
            val visit = rememberSaveable { java.util.UUID.randomUUID().toString() }
            LaunchedEffect(visit) { vm.start(visit) }
            val state by vm.state.collectAsStateWithLifecycle()
            val activity = LocalActivity.current
            val scope = rememberCoroutineScope()
            SignInScreen(
                state = state,
                onGoogle = {
                    if (activity != null && vm.googleStarted()) {
                        scope.launch {
                            when (val result = requestGoogleIdToken(activity)) {
                                is GoogleResult.Token -> vm.googleSignIn(result.idToken) { app.home() }
                                is GoogleResult.Failed -> vm.googleEnded(result.message)
                            }
                        }
                    }
                },
                onTestSignIn = { name, email -> vm.testSignIn(name, email) { app.home() } },
                onBack = { app.back() },
            )
        }
    }
}

object AppInfo {
    const val TITLE = "Groceries"
}
