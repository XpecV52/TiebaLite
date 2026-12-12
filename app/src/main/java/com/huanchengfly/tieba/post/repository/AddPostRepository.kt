package com.huanchengfly.tieba.post.repository

import com.huanchengfly.tieba.post.api.TiebaApi
import com.huanchengfly.tieba.post.api.models.protos.addPost.AddPostResponse
import com.huanchengfly.tieba.post.arch.GlobalEvent
import com.huanchengfly.tieba.post.arch.emitGlobalEventSuspend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach

object AddPostRepository {
    // 导航参数用 0 表示缺省，发帖请求和页面刷新必须使用同一组 ID。
    internal class ReplyTarget(postId: Long?, subPostId: Long?) {
        val postId = postId?.takeIf { it != 0L }
        val subPostId = subPostId?.takeIf { it != 0L }

        fun success(threadId: Long, createdId: Long) = GlobalEvent.ReplySuccess(
            threadId = threadId,
            newPostId = postId ?: createdId,
            postId = postId,
            subPostId = subPostId,
            newSubPostId = createdId.takeIf { postId != null }
        )
    }

    fun addPost(
        content: String,
        forumId: Long,
        forumName: String,
        threadId: Long,
        tbs: String? = null,
        nameShow: String? = null,
        postId: Long? = null,
        subPostId: Long? = null,
        replyUserId: Long? = null
    ): Flow<AddPostResponse> {
        val target = ReplyTarget(postId, subPostId)
        return TiebaApi.getInstance()
            .addPostFlow(
                content,
                forumId.toString(),
                forumName,
                threadId.toString(),
                tbs,
                nameShow,
                target.postId?.toString(),
                target.subPostId?.toString(),
                replyUserId?.toString()
            )
            .onEach {
                val newPostId = checkNotNull(it.data_?.pid?.toLongOrNull())
                emitGlobalEventSuspend(target.success(threadId, newPostId))
            }
    }
}
