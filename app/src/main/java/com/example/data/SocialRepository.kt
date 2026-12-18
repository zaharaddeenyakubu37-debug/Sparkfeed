package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class SocialRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun <T> Flow<T>.logFirestoreErrors(
        expectedUid: String?,
        operationType: OperationType,
        path: String
    ): Flow<T> = catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }

    suspend fun syncSignedInUser(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val privatePath = "users/$uid"
        val publicPath = "publicProfiles/$uid"
        return try {
            require(uid.isNotBlank()) { "User ID cannot be blank" }
            val safeName = (user.displayName?.trim()?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
                ?: "Creator").take(60)
            val safeEmail = user.email?.trim()?.takeIf { it.isNotBlank() }?.take(120)
            val safePhoto = user.photoUrl?.toString()?.trim()?.takeIf { it.isNotBlank() }?.take(500)

            val privateRef = db.collection("users").document(uid)
            val privateSnap = privateRef.get().await()
            if (!privateSnap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "email" to safeEmail,
                    "bio" to "",
                    "photoUrl" to safePhoto,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                privateRef.set(payload).await()
            } else {
                val updatePayload = mutableMapOf<String, Any>(
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (safeEmail != null) updatePayload["email"] = safeEmail
                if (safePhoto != null) updatePayload["photoUrl"] = safePhoto
                privateRef.update(updatePayload).await()
            }

            val publicRef = db.collection("publicProfiles").document(uid)
            val publicSnap = publicRef.get().await()
            if (!publicSnap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "headline" to "SparkFeed Builder",
                    "bio" to "Sharing ideas and connecting with the community.",
                    "photoUrl" to safePhoto,
                    "visibility" to "PUBLIC",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                publicRef.set(payload).await()
            } else if (safePhoto != null) {
                publicRef.update(
                    mapOf(
                        "photoUrl" to safePhoto,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "$privatePath / $publicPath")
            Result.failure(e)
        }
    }

    suspend fun updateProfile(
        displayName: String,
        headline: String,
        bio: String
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val publicPath = "publicProfiles/$uid"
        return try {
            val activeUid = requireUserId()
            val cleanName = displayName.trim().take(60)
            val cleanHeadline = headline.trim().take(120)
            val cleanBio = bio.trim().take(240)
            require(cleanName.isNotEmpty()) { "Display name cannot be empty." }

            val batch = db.batch()
            batch.update(
                db.collection("publicProfiles").document(activeUid),
                mapOf(
                    "displayName" to cleanName,
                    "headline" to cleanHeadline,
                    "bio" to cleanBio,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                db.collection("users").document(activeUid),
                mapOf(
                    "displayName" to cleanName,
                    "bio" to cleanBio,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, publicPath)
            Result.failure(e)
        }
    }

    fun observeMyProfile(userId: String): Flow<PublicProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Mismatched user profile observation." }
        val path = "publicProfiles/$userId"
        emitAll(
            db.collection("publicProfiles").document(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        PublicProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .logFirestoreErrors(uid, OperationType.GET, path)
        )
    }

    fun observePublicProfiles(): Flow<List<PublicProfile>> = flow {
        val uid = requireUserId()
        val path = "publicProfiles"
        emitAll(
            db.collection(path)
                .whereEqualTo("visibility", "PUBLIC")
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PublicProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.displayName.lowercase() }
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    fun observePosts(): Flow<List<Post>> = flow {
        val uid = requireUserId()
        val path = "posts"
        emitAll(
            db.collection(path)
                .whereEqualTo("visibility", "PUBLIC")
                .limit(100)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Post::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    fun observeUserLikedPostIds(userId: String): Flow<Set<String>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Mismatched likes observation." }
        val path = "likes(collectionGroup)"
        emitAll(
            db.collectionGroup("likes")
                .whereEqualTo("userId", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc ->
                        doc.getString("postId")
                    }.toSet()
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun createPost(
        authorName: String,
        authorPhotoUrl: String?,
        postType: PostType,
        title: String,
        content: String,
        category: PostCategory,
        ideaStage: IdeaStage
    ): Result<Unit> {
        var docPath = "posts"
        return try {
            val uid = requireUserId()
            val cleanAuthor = authorName.trim().ifBlank { "Creator" }.take(60)
            val cleanTitle = title.trim().take(120)
            val cleanContent = content.trim().take(1500)
            val finalStage = if (postType == PostType.IDEA && ideaStage == IdeaStage.NONE) {
                IdeaStage.SPARK
            } else if (postType == PostType.POST) {
                IdeaStage.NONE
            } else {
                ideaStage
            }
            require(cleanContent.isNotEmpty()) { "Post content cannot be empty." }
            if (postType == PostType.IDEA) {
                require(cleanTitle.isNotEmpty()) { "Please enter an idea title." }
            }

            val docRef = db.collection("posts").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "authorName" to cleanAuthor,
                "authorPhotoUrl" to authorPhotoUrl?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                "postType" to postType.name,
                "title" to cleanTitle,
                "content" to cleanContent,
                "category" to category.name,
                "ideaStage" to finalStage.name,
                "visibility" to "PUBLIC",
                "likesCount" to 0L,
                "commentsCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updatePost(
        postId: String,
        postType: PostType,
        title: String,
        content: String,
        category: PostCategory,
        ideaStage: IdeaStage
    ): Result<Unit> {
        val docPath = "posts/$postId"
        return try {
            requireUserId()
            require(postId.isNotBlank()) { "Post ID cannot be blank." }
            val cleanTitle = title.trim().take(120)
            val cleanContent = content.trim().take(1500)
            val finalStage = if (postType == PostType.IDEA && ideaStage == IdeaStage.NONE) {
                IdeaStage.SPARK
            } else if (postType == PostType.POST) {
                IdeaStage.NONE
            } else {
                ideaStage
            }
            require(cleanContent.isNotEmpty()) { "Content cannot be empty." }
            if (postType == PostType.IDEA) {
                require(cleanTitle.isNotEmpty()) { "Idea title cannot be empty." }
            }

            db.collection("posts").document(postId).update(
                mapOf(
                    "postType" to postType.name,
                    "title" to cleanTitle,
                    "content" to cleanContent,
                    "category" to category.name,
                    "ideaStage" to finalStage.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deletePost(postId: String): Result<Unit> {
        val docPath = "posts/$postId"
        return try {
            requireUserId()
            require(postId.isNotBlank()) { "Post ID cannot be blank." }
            db.collection("posts").document(postId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleLike(postId: String, currentlyLiked: Boolean): Result<Unit> {
        val docPath = "posts/$postId"
        return try {
            val uid = requireUserId()
            require(postId.isNotBlank()) { "Post ID cannot be blank." }
            val postRef = db.collection("posts").document(postId)
            val likeRef = postRef.collection("likes").document(uid)

            val batch = db.batch()
            if (currentlyLiked) {
                batch.delete(likeRef)
                batch.update(
                    postRef,
                    mapOf(
                        "likesCount" to FieldValue.increment(-1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    likeRef,
                    mapOf(
                        "userId" to uid,
                        "postId" to postId,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    postRef,
                    mapOf(
                        "likesCount" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    fun observeComments(postId: String): Flow<List<PostComment>> = flow {
        val uid = requireUserId()
        require(postId.isNotBlank()) { "Post ID cannot be blank." }
        val path = "posts/$postId/comments"
        emitAll(
            db.collection("posts").document(postId).collection("comments")
                .whereEqualTo("visibility", "PUBLIC")
                .limit(100)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        PostComment::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun addComment(
        postId: String,
        authorName: String,
        authorPhotoUrl: String?,
        text: String
    ): Result<Unit> {
        val path = "posts/$postId/comments"
        return try {
            val uid = requireUserId()
            require(postId.isNotBlank()) { "Post ID cannot be blank." }
            val cleanText = text.trim().take(600)
            val cleanAuthor = authorName.trim().ifBlank { "Creator" }.take(60)
            require(cleanText.isNotEmpty()) { "Comment cannot be empty." }

            val postRef = db.collection("posts").document(postId)
            val commentRef = postRef.collection("comments").document()
            val commentPayload = mapOf(
                "postId" to postId,
                "userId" to uid,
                "authorName" to cleanAuthor,
                "authorPhotoUrl" to authorPhotoUrl?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                "text" to cleanText,
                "visibility" to "PUBLIC",
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            val batch = db.batch()
            batch.set(commentRef, commentPayload)
            batch.update(
                postRef,
                mapOf(
                    "commentsCount" to FieldValue.increment(1L),
                    "lastCommentId" to commentRef.id,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observePublicChatRooms(): Flow<List<ChatRoom>> = flow {
        val uid = requireUserId()
        val path = "chatRooms"
        emitAll(
            db.collection(path)
                .whereEqualTo("visibility", "PUBLIC")
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatRoom::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    fun observePrivateChatRooms(userId: String): Flow<List<ChatRoom>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Mismatched private chat rooms observation." }
        val path = "chatRooms"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", uid)
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatRoom::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).filter { it.resolvedVisibility() == RoomVisibility.PRIVATE }
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun createChatRoom(
        name: String,
        topic: String,
        description: String,
        visibility: RoomVisibility,
        memberUids: List<String>
    ): Result<String> {
        var docPath = "chatRooms"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(60)
            val cleanTopic = topic.trim().ifBlank { "General" }.take(30)
            val cleanDescription = description.trim().take(160)
            require(cleanName.isNotEmpty()) { "Room name cannot be empty." }

            val normalizedMembers = (listOf(uid) + memberUids).distinct().take(50)
            val docRef = db.collection("chatRooms").document()
            docPath = docRef.path

            val payload = mapOf(
                "name" to cleanName,
                "topic" to cleanTopic,
                "description" to cleanDescription,
                "visibility" to visibility.name,
                "createdBy" to uid,
                "memberUids" to normalizedMembers,
                "lastMessageText" to "",
                "lastMessageSenderName" to "",
                "messageCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    fun observeMessages(room: ChatRoom): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId()
        require(room.id.isNotBlank()) { "Room ID cannot be blank." }
        val path = "chatRooms/${room.id}/messages"
        val query = if (room.resolvedVisibility() == RoomVisibility.PUBLIC) {
            db.collection("chatRooms").document(room.id).collection("messages")
                .whereEqualTo("roomVisibility", RoomVisibility.PUBLIC.name)
                .limit(100)
        } else {
            db.collection("chatRooms").document(room.id).collection("messages")
                .whereArrayContains("roomMemberUids", uid)
                .limit(100)
        }
        emitAll(
            query.snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun sendMessage(
        room: ChatRoom,
        senderName: String,
        senderPhotoUrl: String?,
        text: String
    ): Result<Unit> {
        val path = "chatRooms/${room.id}/messages"
        return try {
            val uid = requireUserId()
            require(room.id.isNotBlank()) { "Room ID cannot be blank." }
            val cleanText = text.trim().take(800)
            val cleanSender = senderName.trim().ifBlank { "Creator" }.take(60)
            require(cleanText.isNotEmpty()) { "Message cannot be empty." }

            val roomRef = db.collection("chatRooms").document(room.id)
            val msgRef = roomRef.collection("messages").document()

            val msgPayload = mapOf(
                "roomId" to room.id,
                "userId" to uid,
                "senderName" to cleanSender,
                "senderPhotoUrl" to senderPhotoUrl?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                "text" to cleanText,
                "roomVisibility" to room.visibility,
                "roomMemberUids" to room.memberUids,
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            val batch = db.batch()
            batch.set(msgRef, msgPayload)
            batch.update(
                roomRef,
                mapOf(
                    "lastMessageText" to cleanText.take(200),
                    "lastMessageSenderName" to cleanSender,
                    "lastMessageId" to msgRef.id,
                    "messageCount" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observeArtisans(): Flow<List<Artisan>> = flow {
        val currentUid = auth.currentUser?.uid
        val path = "artisans"
        emitAll(
            db.collection(path)
                .whereEqualTo("visibility", "PUBLIC")
                .limit(100)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Artisan::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .logFirestoreErrors(currentUid, OperationType.LIST, path)
        )
    }

    suspend fun createArtisan(
        name: String,
        skill: String,
        location: String,
        phone: String,
        bio: String,
        photoUrl: String?
    ): Result<Unit> {
        var docPath = "artisans"
        return try {
            val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: "guest"
            val cleanName = name.trim().take(60)
            val cleanSkill = skill.trim().take(80)
            val cleanLocation = location.trim().take(100)
            val cleanPhone = phone.trim().take(30)
            val cleanBio = bio.trim().take(240)
            require(cleanName.isNotEmpty()) { "Artisan name cannot be empty." }
            require(cleanSkill.isNotEmpty()) { "Artisan skill cannot be empty." }
            require(cleanLocation.isNotEmpty()) { "Artisan location cannot be empty." }
            require(cleanPhone.length >= 3) { "Please enter a valid phone number." }

            val docRef = db.collection("artisans").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "name" to cleanName,
                "skill" to cleanSkill,
                "location" to cleanLocation,
                "phone" to cleanPhone,
                "bio" to cleanBio,
                "photoUrl" to photoUrl?.trim()?.takeIf { it.isNotBlank() }?.take(500),
                "visibility" to "PUBLIC",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateArtisan(
        artisanId: String,
        name: String,
        skill: String,
        location: String,
        phone: String,
        bio: String
    ): Result<Unit> {
        val docPath = "artisans/$artisanId"
        return try {
            requireUserId()
            require(artisanId.isNotBlank()) { "Artisan ID cannot be blank." }
            val cleanName = name.trim().take(60)
            val cleanSkill = skill.trim().take(80)
            val cleanLocation = location.trim().take(100)
            val cleanPhone = phone.trim().take(30)
            val cleanBio = bio.trim().take(240)
            require(cleanName.isNotEmpty()) { "Artisan name cannot be empty." }
            require(cleanSkill.isNotEmpty()) { "Artisan skill cannot be empty." }
            require(cleanLocation.isNotEmpty()) { "Artisan location cannot be empty." }
            require(cleanPhone.length >= 3) { "Please enter a valid phone number." }

            db.collection("artisans").document(artisanId).update(
                mapOf(
                    "name" to cleanName,
                    "skill" to cleanSkill,
                    "location" to cleanLocation,
                    "phone" to cleanPhone,
                    "bio" to cleanBio,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteArtisan(artisanId: String): Result<Unit> {
        val docPath = "artisans/$artisanId"
        return try {
            requireUserId()
            require(artisanId.isNotBlank()) { "Artisan ID cannot be blank." }
            db.collection("artisans").document(artisanId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}

