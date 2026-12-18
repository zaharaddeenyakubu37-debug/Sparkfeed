package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.Artisan
import com.example.data.Post

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    viewModel: SparkViewModel,
    onOpenComposer: () -> Unit,
    onEditPost: (Post) -> Unit,
    onOpenPostDetail: (String) -> Unit,
    onRequireSignIn: () -> Unit,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit
) {
    val postsState by viewModel.filteredPostsState.collectAsStateWithLifecycle()
    val artisansState by viewModel.filteredArtisansState.collectAsStateWithLifecycle()
    val metrics by viewModel.categoryMetrics.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedPostIds.collectAsStateWithLifecycle()
    val feedFilter by viewModel.feedFilter.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val showChart by viewModel.showInsightsChart.collectAsStateWithLifecycle()
    val isMutating by viewModel.isMutating.collectAsStateWithLifecycle()
    var showSearchBar by remember { mutableStateOf(false) }
    var showArtisanComposer by remember { mutableStateOf(false) }
    var editingArtisan by remember { mutableStateOf<Artisan?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            },
            actions = {
                if (!viewModel.isGuest) {
                    IconButton(
                        onClick = { viewModel.toggleInsightsChart() },
                        modifier = Modifier.testTag("toggle_chart_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoGraph,
                            contentDescription = "Toggle topic chart",
                            tint = if (showChart) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        showSearchBar = !showSearchBar
                        if (!showSearchBar) viewModel.setSearchQuery("")
                    },
                    modifier = Modifier.testTag("toggle_search_button")
                ) {
                    Icon(
                        imageVector = if (showSearchBar) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "Search feed",
                        modifier = Modifier.size(22.dp)
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            )
        )

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "search_and_composer") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AnimatedVisibility(visible = showSearchBar) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = viewModel::setSearchQuery,
                                placeholder = {
                                    Text(
                                        if (viewModel.isGuest) {
                                            "Search artisans by name, skill, or location..."
                                        } else {
                                            "Search posts, ideas, or artisans..."
                                        }
                                    )
                                },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("feed_search_input")
                            )
                        }

                        // Facebook-style quick composer card
                        Card(
                            shape = MaterialTheme.shapes.large,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenComposer)
                                .testTag("quick_compose_card")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AuthorAvatar(
                                    name = viewModel.activeDisplayName(),
                                    photoUrl = viewModel.activePhotoUrl(),
                                    size = 40.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Surface(
                                    shape = MaterialTheme.shapes.extraLarge,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = stringResource(R.string.compose_hint),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                IconButton(
                                    onClick = onOpenComposer,
                                    modifier = Modifier.testTag("quick_compose_icon")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Create post or idea",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "filter_chips") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FeedFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = feedFilter == filter,
                                onClick = { viewModel.setFeedFilter(filter) },
                                label = { Text(filter.label) },
                                modifier = Modifier.testTag("feed_filter_${filter.name.lowercase()}")
                            )
                        }
                        if (selectedCategory != null) {
                            FilterChip(
                                selected = true,
                                onClick = { viewModel.clearCategoryFilter() },
                                label = { Text("${selectedCategory!!.label} ✕") }
                            )
                        }
                    }
                }

                if (showChart && !viewModel.isGuest && feedFilter != FeedFilter.ARTISANS) {
                    item(key = "topic_chart") {
                        CategoryChartCard(
                            metrics = metrics,
                            selectedCategory = selectedCategory,
                            onCategoryClick = { viewModel.toggleCategoryFilter(it) }
                        )
                    }
                }

                // Artisans Directory on Home Screen (from Firestore)
                item(key = "artisans_header") {
                    val artisanCount = (artisansState as? UiState.Success)?.data?.size
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Build,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = if (artisanCount != null) {
                                    "${stringResource(R.string.artisans_section_title)} ($artisanCount)"
                                } else {
                                    stringResource(R.string.artisans_section_title)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        TextButton(
                            onClick = {
                                editingArtisan = null
                                showArtisanComposer = true
                            },
                            modifier = Modifier.testTag("add_artisan_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.add_artisan))
                        }
                    }
                }

                when (val aState = artisansState) {
                    is UiState.Loading -> {
                        item(key = "artisans_loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            }
                        }
                    }

                    is UiState.Error -> {
                        item(key = "artisans_error") {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = aState.message,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }

                    is UiState.Success -> {
                        if (aState.data.isEmpty()) {
                            item(key = "artisans_empty") {
                                Card(
                                    shape = MaterialTheme.shapes.large,
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surface
                                    ),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.empty_artisans_title),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = stringResource(R.string.empty_artisans_subtitle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                editingArtisan = null
                                                showArtisanComposer = true
                                            },
                                            modifier = Modifier.height(48.dp)
                                        ) {
                                            Text(stringResource(R.string.add_artisan))
                                        }
                                    }
                                }
                            }
                        } else if (feedFilter == FeedFilter.ARTISANS) {
                            items(aState.data, key = { "artisan_full_${it.id}" }) { artisan ->
                                ArtisanCard(
                                    artisan = artisan,
                                    isOwner = !viewModel.isGuest && artisan.userId == viewModel.currentUserId,
                                    onEditClick = {
                                        editingArtisan = artisan
                                        showArtisanComposer = true
                                    },
                                    onDeleteClick = { viewModel.deleteArtisan(artisan.id) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            item(key = "artisans_carousel") {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    items(aState.data, key = { "artisan_row_${it.id}" }) { artisan ->
                                        ArtisanCard(
                                            artisan = artisan,
                                            isOwner = !viewModel.isGuest && artisan.userId == viewModel.currentUserId,
                                            onEditClick = {
                                                editingArtisan = artisan
                                                showArtisanComposer = true
                                            },
                                            onDeleteClick = { viewModel.deleteArtisan(artisan.id) },
                                            modifier = Modifier.width(276.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (feedFilter != FeedFilter.ARTISANS) {
                    if (viewModel.isGuest) {
                        item(key = "guest_feed_signin_banner") {
                            GuestSignInBanner(
                                title = "Sign in to explore Community Sparks",
                                subtitle = "You're browsing the Artisans Directory as a guest. Sign in with Google to view posts, pitch ideas, like & comment, and explore topic charts.",
                                onAuthSuccess = onAuthSuccess,
                                onAuthError = onAuthError,
                                modifier = Modifier.testTag("guest_feed_signin_banner")
                            )
                        }
                    } else {
                        when (val state = postsState) {
                            is UiState.Loading -> {
                                item(key = "loading") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 48.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator()
                                    }
                                }
                            }

                            is UiState.Error -> {
                                item(key = "error") {
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.errorContainer
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = state.message,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                            }

                            is UiState.Success -> {
                                if (state.data.isEmpty()) {
                                    item(key = "empty") {
                                        EmptyStateCard(
                                            title = stringResource(R.string.empty_feed_title),
                                            subtitle = stringResource(R.string.empty_feed_subtitle),
                                            actionLabel = "Share First Spark",
                                            onActionClick = onOpenComposer
                                        )
                                    }
                                } else {
                                    items(state.data, key = { it.id }) { post ->
                                        PostCard(
                                            post = post,
                                            isLiked = likedIds.contains(post.id),
                                            isOwner = post.userId == viewModel.currentUserId,
                                            onLikeClick = { viewModel.toggleLike(post) },
                                            onCommentClick = { onOpenPostDetail(post.id) },
                                            onEditClick = { onEditPost(post) },
                                            onDeleteClick = { viewModel.deletePost(post.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(72.dp))
                }
            }
        }
    }

    if (showArtisanComposer) {
        val currentArtisan = editingArtisan
        ArtisanComposerSheet(
            defaultName = if (viewModel.isGuest) "" else viewModel.activeDisplayName(),
            editingArtisan = currentArtisan,
            isSubmitting = isMutating,
            onDismiss = {
                showArtisanComposer = false
                editingArtisan = null
            },
            onSubmit = { name, skill, location, phone, bio ->
                if (currentArtisan == null) {
                    viewModel.createArtisan(
                        name = name,
                        skill = skill,
                        location = location,
                        phone = phone,
                        bio = bio,
                        onSuccess = {
                            showArtisanComposer = false
                        }
                    )
                } else {
                    viewModel.updateArtisan(
                        artisanId = currentArtisan.id,
                        name = name,
                        skill = skill,
                        location = location,
                        phone = phone,
                        bio = bio,
                        onSuccess = {
                            showArtisanComposer = false
                            editingArtisan = null
                        }
                    )
                }
            }
        )
    }
}
