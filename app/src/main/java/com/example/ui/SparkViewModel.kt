package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.Artisan
import com.example.data.ChatMessage
import com.example.data.ChatRoom
import com.example.data.IdeaStage
import com.example.data.Post
import com.example.data.PostCategory
import com.example.data.PostComment
import com.example.data.PostType
import com.example.data.PublicProfile
import com.example.data.RoomVisibility
import com.example.data.SocialRepository
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class FeedFilter(val label: String) {
    ALL("All"),
    IDEAS("Ideas"),
    POSTS("Posts"),
    ARTISANS("Artisans")
}

data class CategoryMetric(
    val category: PostCategory,
    val postCount: Int,
    val ideaCount: Int,
    val sparksTotal: Int
)

class SparkViewModel(
    private val repository: SocialRepository,
    val currentUserId: String,
    private val fallbackDisplayName: String,
    private val fallbackPhotoUrl: String?
) : ViewModel() {

    val isGuest: Boolean = currentUserId.isBlank()

    private val _feedFilter = MutableStateFlow(FeedFilter.ALL)
    val feedFilter: StateFlow<FeedFilter> = _feedFilter.asStateFlow()

    private val _selectedCategory = MutableStateFlow<PostCategory?>(null)
    val selectedCategory: StateFlow<PostCategory?> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _showInsightsChart = MutableStateFlow(true)
    val showInsightsChart: StateFlow<Boolean> = _showInsightsChart.asStateFlow()

    private val _isMutating = MutableStateFlow(false)
    val isMutating: StateFlow<Boolean> = _isMutating.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private fun <T> Flow<T>.toUiStateFlow(
        tag: String,
        fallbackError: String
    ): StateFlow<UiState<T>> = map<T, UiState<T>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "$tag stream failed", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: fallbackError))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val allPostsState: StateFlow<UiState<List<Post>>> =
        if (isGuest) {
            flowOf(emptyList<Post>()).toUiStateFlow("Posts", "Unable to load feed right now.")
        } else {
            repository.observePosts()
                .toUiStateFlow("Posts", "Unable to load feed right now.")
        }

    val filteredPostsState: StateFlow<UiState<List<Post>>> = combine(
        allPostsState,
        _feedFilter,
        _selectedCategory,
        _searchQuery
    ) { postsState, typeFilter, categoryFilter, query ->
        when (postsState) {
            is UiState.Loading -> UiState.Loading
            is UiState.Error -> postsState
            is UiState.Success -> {
                val trimmedQuery = query.trim().lowercase()
                val filtered = postsState.data.filter { post ->
                    val typeOk = when (typeFilter) {
                        FeedFilter.ALL, FeedFilter.ARTISANS -> true
                        FeedFilter.IDEAS -> post.resolvedType() == PostType.IDEA
                        FeedFilter.POSTS -> post.resolvedType() == PostType.POST
                    }
                    val catOk = categoryFilter == null || post.resolvedCategory() == categoryFilter
                    val searchOk = trimmedQuery.isEmpty() ||
                        post.title.lowercase().contains(trimmedQuery) ||
                        post.content.lowercase().contains(trimmedQuery) ||
                        post.authorName.lowercase().contains(trimmedQuery)
                    typeOk && catOk && searchOk
                }
                UiState.Success(filtered)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = UiState.Loading
    )

    val allArtisansState: StateFlow<UiState<List<Artisan>>> =
        repository.observeArtisans()
            .toUiStateFlow("Artisans", "Unable to load artisans right now.")

    val filteredArtisansState: StateFlow<UiState<List<Artisan>>> = combine(
        allArtisansState,
        _searchQuery
    ) { artisansState, query ->
        when (artisansState) {
            is UiState.Loading -> UiState.Loading
            is UiState.Error -> artisansState
            is UiState.Success -> {
                val trimmedQuery = query.trim().lowercase()
                val filtered = if (trimmedQuery.isEmpty()) {
                    artisansState.data
                } else {
                    artisansState.data.filter { artisan ->
                        artisan.name.lowercase().contains(trimmedQuery) ||
                            artisan.skill.lowercase().contains(trimmedQuery) ||
                            artisan.location.lowercase().contains(trimmedQuery) ||
                            artisan.phone.lowercase().contains(trimmedQuery) ||
                            artisan.bio.lowercase().contains(trimmedQuery)
                    }
                }
                UiState.Success(filtered)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = UiState.Loading
    )

    val categoryMetrics: StateFlow<List<CategoryMetric>> = allPostsState
        .map { state ->
            val posts = (state as? UiState.Success)?.data.orEmpty()
            PostCategory.entries.map { cat ->
                val matching = posts.filter { it.resolvedCategory() == cat }
                CategoryMetric(
                    category = cat,
                    postCount = matching.count { it.resolvedType() == PostType.POST },
                    ideaCount = matching.count { it.resolvedType() == PostType.IDEA },
                    sparksTotal = matching.sumOf { it.likesCount.toInt().coerceAtLeast(0) }
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = PostCategory.entries.map { CategoryMetric(it, 0, 0, 0) }
        )

    val likedPostIds: StateFlow<Set<String>> =
        if (isGuest) {
            MutableStateFlow(emptySet())
        } else {
            repository.observeUserLikedPostIds(currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Likes stream failed", firestoreError ?: error)
                    emit(emptySet())
                }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                    initialValue = emptySet()
                )
        }

    val myProfileState: StateFlow<UiState<PublicProfile?>> =
        if (isGuest) {
            MutableStateFlow(UiState.Success(null))
        } else {
            repository.observeMyProfile(currentUserId)
                .toUiStateFlow("MyProfile", "Unable to load profile.")
        }

    val publicProfilesState: StateFlow<UiState<List<PublicProfile>>> =
        if (isGuest) {
            MutableStateFlow(UiState.Success(emptyList()))
        } else {
            repository.observePublicProfiles()
                .toUiStateFlow("PublicProfiles", "Unable to load community members.")
        }

    val publicRoomsState: StateFlow<UiState<List<ChatRoom>>> =
        if (isGuest) {
            MutableStateFlow(UiState.Success(emptyList()))
        } else {
            repository.observePublicChatRooms()
                .toUiStateFlow("PublicRooms", "Unable to load public lounges.")
        }

    val privateRoomsState: StateFlow<UiState<List<ChatRoom>>> =
        if (isGuest) {
            MutableStateFlow(UiState.Success(emptyList()))
        } else {
            repository.observePrivateChatRooms(currentUserId)
                .toUiStateFlow("PrivateRooms", "Unable to load direct chats.")
        }

    fun activeDisplayName(): String {
        val profileName = (myProfileState.value as? UiState.Success)?.data?.displayName
        return profileName?.takeIf { it.isNotBlank() }
            ?: fallbackDisplayName.ifBlank { "Creator" }
    }

    fun activePhotoUrl(): String? {
        val profilePhoto = (myProfileState.value as? UiState.Success)?.data?.photoUrl
        return profilePhoto?.takeIf { it.isNotBlank() } ?: fallbackPhotoUrl
    }

    fun syncUser(user: FirebaseUser) {
        viewModelScope.launch {
            repository.syncSignedInUser(user).onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Failed to sync profile")
            }
        }
    }

    fun setFeedFilter(filter: FeedFilter) {
        _feedFilter.value = filter
    }

    fun toggleCategoryFilter(category: PostCategory) {
        _selectedCategory.value = if (_selectedCategory.value == category) null else category
    }

    fun clearCategoryFilter() {
        _selectedCategory.value = null
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleInsightsChart() {
        _showInsightsChart.value = !_showInsightsChart.value
    }

    fun createPost(
        postType: PostType,
        title: String,
        content: String,
        category: PostCategory,
        ideaStage: IdeaStage,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isMutating.value = true
            val result = repository.createPost(
                authorName = activeDisplayName(),
                authorPhotoUrl = activePhotoUrl(),
                postType = postType,
                title = title,
                content = content,
                category = category,
                ideaStage = ideaStage
            )
            _isMutating.value = false
            result.fold(
                onSuccess = {
                    _messages.tryEmit(if (postType == PostType.IDEA) "Idea pitched!" else "Post shared!")
                    onSuccess()
                },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not publish post")
                }
            )
        }
    }

    fun updatePost(
        postId: String,
        postType: PostType,
        title: String,
        content: String,
        category: PostCategory,
        ideaStage: IdeaStage,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isMutating.value = true
            val result = repository.updatePost(
                postId = postId,
                postType = postType,
                title = title,
                content = content,
                category = category,
                ideaStage = ideaStage
            )
            _isMutating.value = false
            result.fold(
                onSuccess = {
                    _messages.tryEmit("Updated successfully")
                    onSuccess()
                },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not update post")
                }
            )
        }
    }

    fun deletePost(postId: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            val result = repository.deletePost(postId)
            result.fold(
                onSuccess = {
                    _messages.tryEmit("Post deleted")
                    onSuccess()
                },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not delete post")
                }
            )
        }
    }

    fun toggleLike(post: Post) {
        val currentlyLiked = likedPostIds.value.contains(post.id)
        viewModelScope.launch {
            repository.toggleLike(post.id, currentlyLiked).onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Failed to update spark")
            }
        }
    }

    fun commentsFlow(postId: String): Flow<UiState<List<PostComment>>> =
        repository.observeComments(postId)
            .map<List<PostComment>, UiState<List<PostComment>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Comments stream failed", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "Failed to load comments"))
            }

    fun addComment(postId: String, text: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _isMutating.value = true
            val result = repository.addComment(
                postId = postId,
                authorName = activeDisplayName(),
                authorPhotoUrl = activePhotoUrl(),
                text = text
            )
            _isMutating.value = false
            result.fold(
                onSuccess = { onSuccess() },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not post comment")
                }
            )
        }
    }

    fun createChatRoom(
        name: String,
        topic: String,
        description: String,
        visibility: RoomVisibility,
        memberUids: List<String>,
        onRoomCreated: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isMutating.value = true
            val result = repository.createChatRoom(
                name = name,
                topic = topic,
                description = description,
                visibility = visibility,
                memberUids = memberUids
            )
            _isMutating.value = false
            result.fold(
                onSuccess = { roomId ->
                    _messages.tryEmit("Chat room ready")
                    onRoomCreated(roomId)
                },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not create chat room")
                }
            )
        }
    }

    fun startDirectChat(targetMember: PublicProfile, onRoomReady: (String) -> Unit) {
        val existingPrivate = (privateRoomsState.value as? UiState.Success)?.data.orEmpty()
            .firstOrNull { room ->
                room.memberUids.size == 2 &&
                    room.memberUids.contains(currentUserId) &&
                    room.memberUids.contains(targetMember.userId)
            }
        if (existingPrivate != null) {
            onRoomReady(existingPrivate.id)
            return
        }
        createChatRoom(
            name = "${activeDisplayName()} & ${targetMember.displayName}".take(60),
            topic = "Direct",
            description = "Direct chat",
            visibility = RoomVisibility.PRIVATE,
            memberUids = listOf(currentUserId, targetMember.userId),
            onRoomCreated = onRoomReady
        )
    }

    fun messagesFlow(room: ChatRoom): Flow<UiState<List<ChatMessage>>> =
        repository.observeMessages(room)
            .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Messages stream failed", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "Failed to load messages"))
            }

    fun sendMessage(room: ChatRoom, text: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            val result = repository.sendMessage(
                room = room,
                senderName = activeDisplayName(),
                senderPhotoUrl = activePhotoUrl(),
                text = text
            )
            result.fold(
                onSuccess = { onSuccess() },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Message failed to send")
                }
            )
        }
    }

    fun updateProfile(
        displayName: String,
        headline: String,
        bio: String,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isMutating.value = true
            val result = repository.updateProfile(displayName, headline, bio)
            _isMutating.value = false
            result.fold(
                onSuccess = {
                    _messages.tryEmit("Profile updated")
                    onSuccess()
                },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not update profile")
                }
            )
        }
    }

    fun createArtisan(
        name: String,
        skill: String,
        location: String,
        phone: String,
        bio: String,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isMutating.value = true
            val result = repository.createArtisan(
                name = name,
                skill = skill,
                location = location,
                phone = phone,
                bio = bio,
                photoUrl = activePhotoUrl()
            )
            _isMutating.value = false
            result.fold(
                onSuccess = {
                    _messages.tryEmit("Artisan added to directory!")
                    onSuccess()
                },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not add artisan")
                }
            )
        }
    }

    fun updateArtisan(
        artisanId: String,
        name: String,
        skill: String,
        location: String,
        phone: String,
        bio: String,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _isMutating.value = true
            val result = repository.updateArtisan(
                artisanId = artisanId,
                name = name,
                skill = skill,
                location = location,
                phone = phone,
                bio = bio
            )
            _isMutating.value = false
            result.fold(
                onSuccess = {
                    _messages.tryEmit("Artisan updated")
                    onSuccess()
                },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not update artisan")
                }
            )
        }
    }

    fun deleteArtisan(artisanId: String) {
        viewModelScope.launch {
            repository.deleteArtisan(artisanId).fold(
                onSuccess = { _messages.tryEmit("Artisan removed") },
                onFailure = { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Could not remove artisan")
                }
            )
        }
    }

    private companion object {
        const val TAG = "SparkVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
