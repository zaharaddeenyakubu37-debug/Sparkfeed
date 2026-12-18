package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class PostType(val label: String) {
    POST("Post"),
    IDEA("Idea");

    companion object {
        fun fromRaw(raw: String?): PostType =
            entries.firstOrNull { it.name == raw } ?: POST
    }
}

enum class PostCategory(val label: String) {
    Tech("Tech"),
    Design("Design"),
    Business("Business"),
    Community("Community"),
    Creative("Creative"),
    Life("Life");

    companion object {
        fun fromRaw(raw: String?): PostCategory =
            entries.firstOrNull { it.name == raw } ?: Community
    }
}

enum class IdeaStage(val label: String) {
    NONE("General"),
    SPARK("Spark"),
    EXPLORING("Exploring"),
    BUILDING("Building"),
    LAUNCHED("Launched");

    companion object {
        fun fromRaw(raw: String?): IdeaStage =
            entries.firstOrNull { it.name == raw } ?: NONE

        val selectableStages: List<IdeaStage> = listOf(SPARK, EXPLORING, BUILDING, LAUNCHED)
    }
}

enum class RoomVisibility {
    PUBLIC,
    PRIVATE;

    companion object {
        fun fromRaw(raw: String?): RoomVisibility =
            entries.firstOrNull { it.name == raw } ?: PUBLIC
    }
}

@Keep
@IgnoreExtraProperties
data class PrivateUser(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String? = null,
    val bio: String? = null,
    val photoUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PublicProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val headline: String = "",
    val bio: String = "",
    val photoUrl: String? = null,
    val visibility: String = "PUBLIC",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Post(
    @DocumentId val id: String = "",
    val userId: String = "",
    val authorName: String = "",
    val authorPhotoUrl: String? = null,
    val postType: String = PostType.POST.name,
    val title: String = "",
    val content: String = "",
    val category: String = PostCategory.Community.name,
    val ideaStage: String = IdeaStage.NONE.name,
    val visibility: String = "PUBLIC",
    val likesCount: Long = 0L,
    val commentsCount: Long = 0L,
    val lastCommentId: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedType(): PostType = PostType.fromRaw(postType)
    fun resolvedCategory(): PostCategory = PostCategory.fromRaw(category)
    fun resolvedStage(): IdeaStage = IdeaStage.fromRaw(ideaStage)
}

@Keep
@IgnoreExtraProperties
data class PostLike(
    @DocumentId val id: String = "",
    val userId: String = "",
    val postId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PostComment(
    @DocumentId val id: String = "",
    val postId: String = "",
    val userId: String = "",
    val authorName: String = "",
    val authorPhotoUrl: String? = null,
    val text: String = "",
    val visibility: String = "PUBLIC",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatRoom(
    @DocumentId val id: String = "",
    val name: String = "",
    val topic: String = "General",
    val description: String = "",
    val visibility: String = RoomVisibility.PUBLIC.name,
    val createdBy: String = "",
    val memberUids: List<String> = emptyList(),
    val lastMessageText: String = "",
    val lastMessageSenderName: String = "",
    val lastMessageId: String? = null,
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedVisibility(): RoomVisibility = RoomVisibility.fromRaw(visibility)
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val roomId: String = "",
    val userId: String = "",
    val senderName: String = "",
    val senderPhotoUrl: String? = null,
    val text: String = "",
    val roomVisibility: String = RoomVisibility.PUBLIC.name,
    val roomMemberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Artisan(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val skill: String = "",
    val location: String = "",
    val phone: String = "",
    val bio: String = "",
    val photoUrl: String? = null,
    val visibility: String = "PUBLIC",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

