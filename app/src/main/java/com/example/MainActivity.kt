package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ai.MeetingAiService
import com.example.audio.MeetingAudioRecorder
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.repository.MeetingRepository
import com.example.firebase.configureAppCheck
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.HomeMeetingsScreen
import com.example.ui.screens.MeetingDetailScreen
import com.example.ui.screens.RecordingScreen
import com.example.ui.screens.TasksHubScreen
import com.example.ui.theme.NotulaTheme
import com.example.ui.viewmodel.MeetingDetailViewModel
import com.example.ui.viewmodel.MeetingsViewModel
import com.example.ui.viewmodel.RecordingViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private const val ROUTE_MEETINGS = "meetings"
private const val ROUTE_TASKS = "tasks"
private const val ROUTE_RECORDING = "recording"
private const val ROUTE_DETAIL = "detail/{meetingId}"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before rendering UI or creating ViewModels.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            NotulaTheme {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { })
    } else {
        key(user.uid) {
            AuthenticatedAppShell(
                currentUserId = user.uid,
                userDisplayName = user.displayName.orEmpty(),
                userEmail = user.email.orEmpty(),
            )
        }
    }
}

@Composable
private fun AuthenticatedAppShell(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val meetingsViewModel: MeetingsViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                MeetingsViewModel(MeetingRepository(db), currentUserId)
            }
        },
    )

    val meetingsState by meetingsViewModel.meetingsState.collectAsStateWithLifecycle()
    val allTasksState by meetingsViewModel.allTasksState.collectAsStateWithLifecycle()
    val searchQuery by meetingsViewModel.searchQuery.collectAsStateWithLifecycle()
    val onlyStarred by meetingsViewModel.onlyStarred.collectAsStateWithLifecycle()

    LaunchedEffect(meetingsViewModel) {
        meetingsViewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showTopLevelNav = currentRoute == ROUTE_MEETINGS || currentRoute == ROUTE_TASKS

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showTopLevelNav && !useNavigationRail) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = currentRoute == ROUTE_MEETINGS,
                            onClick = {
                                navController.navigate(ROUTE_MEETINGS) {
                                    popUpTo(ROUTE_MEETINGS) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_MEETINGS) Icons.Filled.Description else Icons.Outlined.Description,
                                    contentDescription = stringResource(R.string.nav_meetings),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_meetings)) },
                            modifier = Modifier.testTag("nav_meetings"),
                        )
                        NavigationBarItem(
                            selected = currentRoute == ROUTE_TASKS,
                            onClick = {
                                navController.navigate(ROUTE_TASKS) {
                                    popUpTo(ROUTE_MEETINGS) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_TASKS) Icons.Filled.Checklist else Icons.Outlined.Checklist,
                                    contentDescription = stringResource(R.string.nav_tasks),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_tasks)) },
                            modifier = Modifier.testTag("nav_tasks"),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (showTopLevelNav && useNavigationRail) {
                    NavigationRail(modifier = Modifier.statusBarsPadding()) {
                        NavigationRailItem(
                            selected = currentRoute == ROUTE_MEETINGS,
                            onClick = {
                                navController.navigate(ROUTE_MEETINGS) {
                                    popUpTo(ROUTE_MEETINGS) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_MEETINGS) Icons.Filled.Description else Icons.Outlined.Description,
                                    contentDescription = stringResource(R.string.nav_meetings),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_meetings)) },
                            modifier = Modifier.testTag("rail_meetings"),
                        )
                        NavigationRailItem(
                            selected = currentRoute == ROUTE_TASKS,
                            onClick = {
                                navController.navigate(ROUTE_TASKS) {
                                    popUpTo(ROUTE_MEETINGS) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == ROUTE_TASKS) Icons.Filled.Checklist else Icons.Outlined.Checklist,
                                    contentDescription = stringResource(R.string.nav_tasks),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_tasks)) },
                            modifier = Modifier.testTag("rail_tasks"),
                        )
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_MEETINGS,
                    modifier = Modifier.weight(1f).fillMaxSize(),
                ) {
                    composable(ROUTE_MEETINGS) {
                        HomeMeetingsScreen(
                            userDisplayName = userDisplayName,
                            userEmail = userEmail,
                            meetingsState = meetingsState,
                            allTasksState = allTasksState,
                            searchQuery = searchQuery,
                            onlyStarred = onlyStarred,
                            onSearchQueryChange = meetingsViewModel::updateSearchQuery,
                            onOnlyStarredChange = meetingsViewModel::setOnlyStarred,
                            onStartRecording = { navController.navigate(ROUTE_RECORDING) },
                            onOpenMeeting = { id -> navController.navigate("detail/$id") },
                            onToggleStar = meetingsViewModel::toggleMeetingStar,
                            onSignOut = {
                                signOut(credentialManager = credentialManager, scope = scope)
                            },
                        )
                    }

                    composable(ROUTE_TASKS) {
                        TasksHubScreen(
                            tasksState = allTasksState,
                            onToggleTask = meetingsViewModel::toggleTaskCompleted,
                            onAddTask = meetingsViewModel::addStandaloneTask,
                            onUpdateTask = meetingsViewModel::updateTask,
                            onDeleteTask = meetingsViewModel::deleteTask,
                            onOpenMeeting = { id -> navController.navigate("detail/$id") },
                        )
                    }

                    composable(ROUTE_RECORDING) { backStackEntry ->
                        val recordingViewModel: RecordingViewModel = viewModel(
                            viewModelStoreOwner = backStackEntry,
                            key = "${currentUserId}_rec_${backStackEntry.id}",
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY])
                                    val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                                    RecordingViewModel(
                                        repository = MeetingRepository(db),
                                        aiService = MeetingAiService(),
                                        recorder = MeetingAudioRecorder(app),
                                        currentUserId = currentUserId,
                                    )
                                }
                            },
                        )
                        RecordingScreen(
                            viewModel = recordingViewModel,
                            onNavigateBack = { navController.popBackStack() },
                            onMeetingSaved = { savedId ->
                                navController.navigate("detail/$savedId") {
                                    popUpTo(ROUTE_RECORDING) { inclusive = true }
                                }
                            },
                        )
                    }

                    composable(
                        route = ROUTE_DETAIL,
                        arguments = listOf(navArgument("meetingId") { type = NavType.StringType }),
                    ) { backStackEntry ->
                        val meetingId = backStackEntry.arguments?.getString("meetingId").orEmpty()
                        val detailViewModel: MeetingDetailViewModel = viewModel(
                            viewModelStoreOwner = backStackEntry,
                            key = "${currentUserId}_detail_$meetingId",
                            factory = viewModelFactory {
                                initializer {
                                    val app = checkNotNull(this[APPLICATION_KEY])
                                    val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                                    MeetingDetailViewModel(
                                        repository = MeetingRepository(db),
                                        aiService = MeetingAiService(),
                                        currentUserId = currentUserId,
                                        meetingId = meetingId,
                                    )
                                }
                            },
                        )
                        MeetingDetailScreen(
                            viewModel = detailViewModel,
                            onNavigateBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }
    }
}
