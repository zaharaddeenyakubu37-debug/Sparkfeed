package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import com.example.data.Post
import com.example.data.SocialRepository
import com.example.ui.AuthScreen
import com.example.ui.ChatDirectoryScreen
import com.example.ui.ChatRoomScreen
import com.example.ui.FeedScreen
import com.example.ui.PostComposerSheet
import com.example.ui.PostDetailScreen
import com.example.ui.ProfileScreen
import com.example.ui.SignInPromptDialog
import com.example.ui.SparkViewModel
import com.example.ui.theme.SparkFeedTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

const val ROUTE_FEED = "feed"
const val ROUTE_CHAT = "chat"
const val ROUTE_PROFILE = "profile"
const val ROUTE_POST_DETAIL = "post_detail/{postId}"
const val ROUTE_CHAT_ROOM = "chat_room/{roomId}"

private data class TopDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SparkFeedTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var isGuestMode by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
            if (auth.currentUser != null) {
                isGuestMode = false
            }
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null && !isGuestMode) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = Firebase.auth.currentUser
                isGuestMode = false
            },
            onContinueAsGuest = { isGuestMode = true }
        )
    } else {
        val sessionKey = user?.uid ?: "guest"
        key(sessionKey) {
            SparkFeedShell(
                user = user,
                isGuest = user == null,
                onAuthSuccess = {
                    currentUser = Firebase.auth.currentUser
                    isGuestMode = false
                },
                onExitGuest = { isGuestMode = false }
            )
        }
    }
}

@Composable
private fun SparkFeedShell(
    user: FirebaseUser?,
    isGuest: Boolean,
    onAuthSuccess: () -> Unit,
    onExitGuest: () -> Unit
) {
    val uid = user?.uid ?: ""
    val fallbackName = user?.displayName?.takeIf { it.isNotBlank() }
        ?: user?.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
        ?: if (isGuest) "Guest" else "Creator"
    val fallbackPhoto = user?.photoUrl?.toString()

    val viewModel: SparkViewModel = viewModel(
        key = uid.ifBlank { "guest" },
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val db = try { FirebaseFirestore.getInstance(try { app.getString(R.string.firestore_database_id) } catch (e: Exception) { "(default)" }) } catch (e: Exception) { FirebaseFirestore.getInstance() }
                SparkViewModel(
                    repository = SocialRepository(db),
                    currentUserId = uid,
                    fallbackDisplayName = fallbackName,
                    fallbackPhotoUrl = fallbackPhoto
                )
            }
        }
    )

    LaunchedEffect(uid) {
        if (user != null) {
            viewModel.syncUser(user)
        }
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val showAuthError: (String) -> Unit = { msg ->
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val topDestinations = remember {
        listOf(
            TopDestination(
                route = ROUTE_FEED,
                labelRes = R.string.nav_feed,
                selectedIcon = Icons.Rounded.Home,
                unselectedIcon = Icons.Outlined.Home,
                testTag = "nav_feed_tab"
            ),
            TopDestination(
                route = ROUTE_CHAT,
                labelRes = R.string.nav_chat,
                selectedIcon = Icons.AutoMirrored.Rounded.Chat,
                unselectedIcon = Icons.AutoMirrored.Outlined.Chat,
                testTag = "nav_chat_tab"
            ),
            TopDestination(
                route = ROUTE_PROFILE,
                labelRes = R.string.nav_profile,
                selectedIcon = Icons.Rounded.Person,
                unselectedIcon = Icons.Outlined.Person,
                testTag = "nav_profile_tab"
            )
        )
    }

    val isTopLevelRoute = currentRoute == ROUTE_FEED ||
        currentRoute == ROUTE_CHAT ||
        currentRoute == ROUTE_PROFILE

    var showComposer by remember { mutableStateOf(false) }
    var editingPost by remember { mutableStateOf<Post?>(null) }
    var showSignInDialog by remember { mutableStateOf(false) }
    val isMutating by viewModel.isMutating.collectAsStateWithLifecycle()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (isTopLevelRoute && !useRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        topDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = stringResource(dest.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (!selected) {
                                        navController.navigate(dest.route) {
                                            popUpTo(ROUTE_FEED) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (currentRoute == ROUTE_FEED) {
                    FloatingActionButton(
                        onClick = {
                            if (isGuest) {
                                showSignInDialog = true
                            } else {
                                editingPost = null
                                showComposer = true
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("fab_new_spark")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Create post or idea"
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isTopLevelRoute && useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        topDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = stringResource(dest.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    if (!selected) {
                                        navController.navigate(dest.route) {
                                            popUpTo(ROUTE_FEED) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_FEED,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_FEED) {
                        FeedScreen(
                            viewModel = viewModel,
                            onOpenComposer = {
                                if (isGuest) {
                                    showSignInDialog = true
                                } else {
                                    editingPost = null
                                    showComposer = true
                                }
                            },
                            onEditPost = { post ->
                                editingPost = post
                                showComposer = true
                            },
                            onOpenPostDetail = { postId ->
                                navController.navigate("post_detail/$postId")
                            },
                            onRequireSignIn = { showSignInDialog = true },
                            onAuthSuccess = onAuthSuccess,
                            onAuthError = showAuthError
                        )
                    }

                    composable(ROUTE_CHAT) {
                        ChatDirectoryScreen(
                            viewModel = viewModel,
                            onOpenRoom = { roomId ->
                                navController.navigate("chat_room/$roomId")
                            },
                            onAuthSuccess = onAuthSuccess,
                            onAuthError = showAuthError
                        )
                    }

                    composable(ROUTE_PROFILE) {
                        ProfileScreen(
                            viewModel = viewModel,
                            onEditPost = { post ->
                                editingPost = post
                                showComposer = true
                            },
                            onOpenPostDetail = { postId ->
                                navController.navigate("post_detail/$postId")
                            },
                            onAuthSuccess = onAuthSuccess,
                            onAuthError = showAuthError,
                            onExitGuest = onExitGuest
                        )
                    }

                    composable(
                        route = ROUTE_POST_DETAIL,
                        arguments = listOf(navArgument("postId") { type = NavType.StringType })
                    ) { entry ->
                        val postId = entry.arguments?.getString("postId") ?: return@composable
                        PostDetailScreen(
                            postId = postId,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onEditPost = { post ->
                                editingPost = post
                                showComposer = true
                            }
                        )
                    }

                    composable(
                        route = ROUTE_CHAT_ROOM,
                        arguments = listOf(navArgument("roomId") { type = NavType.StringType })
                    ) { entry ->
                        val roomId = entry.arguments?.getString("roomId") ?: return@composable
                        ChatRoomScreen(
                            roomId = roomId,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }

    if (showComposer) {
        val currentEdit = editingPost
        PostComposerSheet(
            editingPost = currentEdit,
            isSubmitting = isMutating,
            onDismiss = {
                showComposer = false
                editingPost = null
            },
            onSubmit = { postType, title, content, category, ideaStage ->
                if (currentEdit == null) {
                    viewModel.createPost(
                        postType = postType,
                        title = title,
                        content = content,
                        category = category,
                        ideaStage = ideaStage,
                        onSuccess = {
                            showComposer = false
                        }
                    )
                } else {
                    viewModel.updatePost(
                        postId = currentEdit.id,
                        postType = postType,
                        title = title,
                        content = content,
                        category = category,
                        ideaStage = ideaStage,
                        onSuccess = {
                            showComposer = false
                            editingPost = null
                        }
                    )
                }
            }
        )
    }

    if (showSignInDialog) {
        SignInPromptDialog(
            title = "Sign in to SparkFeed",
            message = "Browse and add artisans freely as a guest, or sign in with Google to publish posts, pitch ideas, and join chats.",
            onDismiss = { showSignInDialog = false },
            onAuthSuccess = {
                showSignInDialog = false
                onAuthSuccess()
            },
            onAuthError = showAuthError
        )
    }
}
