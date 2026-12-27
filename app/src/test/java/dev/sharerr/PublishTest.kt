package dev.sharerr

import org.junit.Assert.*
import org.junit.Test

class PublishTest {
    @Test fun originalRepostAndCommentPreserveSelections() {
        val post=publishRequest(null,null,"  #主题# 👋 ",listOf("a","b"),Audience.FRIENDS,false)
        assertEquals("/api/statuses/update",post.path)
        assertEquals(mapOf("content" to "#主题# 👋","picId" to "a,b","visible" to "6"),post.fields)
        val picture=publishRequest(null,null," ",listOf("image1"),Audience.PRIVATE,false)
        assertEquals("分享图片",picture.fields["content"])
        assertEquals("1",picture.fields["visible"])
        val repost=publishRequest(Draft(Section.REPOST),"999","",emptyList(),Audience.PUBLIC,true)
        assertEquals("/api/statuses/repost",repost.path)
        assertEquals("转发微博",repost.fields["content"])
        assertEquals("1",repost.fields["dualPost"])
        val comment=publishRequest(Draft(Section.COMMENT),"999","",listOf("pc1"),Audience.PUBLIC,false)
        assertEquals("/api/comments/create",comment.path)
        assertEquals("图片评论",comment.fields["content"])
        assertEquals("pc1",comment.fields["picId"])
        assertFalse("dualPost" in comment.fields)
    }
    @Test fun repliesKeepParentAndEmoji() {
        val row=Entry("123","88","作者","","",0,"",0,false,false)
        val action=publishRequest(Draft(Section.CHILD,row),"987","[doge] @测试 ",listOf("p"),Audience.PUBLIC,true)
        assertEquals("/api/comments/reply",action.path)
        assertEquals("123",action.fields["cid"])
        assertEquals("987",action.fields["mid"])
        assertEquals("[doge] @测试",action.fields["content"])
        assertEquals("1",action.fields["dualPost"])
        assertEquals(3,publishLength("中文😄"))
        assertEquals(2,publishLength("abc"))
    }
    @Test fun limitsBlockInvalidPosts() {
        assertThrows(IllegalArgumentException::class.java) {
            publishRequest(null,null,"x",List(19){"p$it"},Audience.PUBLIC,false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            publishRequest(Draft(Section.REPOST),"1","x",listOf("a","b"),Audience.PUBLIC,true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            publishRequest(Draft(Section.COMMENT),"1","文".repeat(141),emptyList(),Audience.PUBLIC,false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            publishRequest(null,null,"x",listOf("a,b"),Audience.PUBLIC,false)
        }
    }
}
