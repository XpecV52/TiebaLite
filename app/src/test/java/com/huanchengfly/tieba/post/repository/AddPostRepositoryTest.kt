package com.huanchengfly.tieba.post.repository

import com.huanchengfly.tieba.post.arch.GlobalEvent
import com.huanchengfly.tieba.post.repository.AddPostRepository.ReplyTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddPostRepositoryTest {
    @Test
    fun zeroIdsAreOmittedForThreadReplies() {
        val target = ReplyTarget(0, 0)
        assertNull(target.postId)
        assertNull(target.subPostId)
        assertEquals(GlobalEvent.ReplySuccess(10, 30), target.success(10, 30))
    }

    @Test
    fun floorReplyRefreshesParentAndLocatesNewReply() {
        val target = ReplyTarget(20, 0)
        assertEquals(
            GlobalEvent.ReplySuccess(10, 20, postId = 20, newSubPostId = 30),
            target.success(10, 30)
        )
    }

    @Test
    fun nestedReplyKeepsOriginalAndNewReplyIdsSeparate() {
        val target = ReplyTarget(20, 25)
        assertEquals(
            GlobalEvent.ReplySuccess(10, 20, postId = 20, subPostId = 25, newSubPostId = 30),
            target.success(10, 30)
        )
    }
}
