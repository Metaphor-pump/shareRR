package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DetailTest {
    private val comment = ThreadQuery("987",Section.COMMENT)
    private val floor = ThreadQuery("123",Section.CHILD)
    private val user = """{"id":777,"screen_name":"小满","verified":true}"""
    private val child = """{"idstr":"111111111111111111","text":"子回复","user":$user,"like_count":2}"""
    private val top = """{"id":123,"text":"根评论","user":$user,"total_number":5,"comments":[$child],
        "pic":{"url":"//wx2.sinaimg.cn/s.jpg","large":{"url":"https://wx2.sinaimg.cn/l.jpg"}}}"""

    @Test fun commentExpansionRequiresTruncationAndPrefersBundledText() {
        fun row(fields:String)=JSONObject("""{"id":"123",$fields}""").entry(Section.COMMENT)!!
        val linked=row(""""text":"开头…<a href='/detail/987?cid=123'>全文</a>","text_raw":"开头及余下内容"""")
        assertEquals("开头…",linked.expansion?.preview)
        assertEquals("/detail/987?cid=123",linked.expansion?.href)
        assertEquals("开头及余下内容",linked.expansion?.full)
        assertNull(row(""""text":"请仔细阅读全文"""").expansion)
        assertEquals("开头&lt;测试&gt;<br>第二行",row(""""text":"开头…全文","text_raw":"开头<测试>\n第二行"""").expansion?.full)
        assertEquals("",row(""""text":"开头...全文"""").expansion?.full)
        assertEquals("完整评论",row(""""isLongText":true,"text":"完整","longTextContent":"完整评论"""").expansion?.full)
    }

    @Test fun bodyLongTextAndGallery() {
        val post = JSONObject("""{"id":987,"text":"摘要","isLongText":true,"user":$user,
            "pics":[{"url":"//wx2.sinaimg.cn/s.jpg","large":{"url":"https://wx2.sinaimg.cn/l.jpg"}}],
            "retweeted_status":{"id":666,"text":"原文"}}""").asPost()!!
        assertTrue(post.longText)
        assertTrue(post.verified)
        assertEquals("原文",post.repost?.html)
        assertEquals("https://wx2.sinaimg.cn/l.jpg",post.fullPics.single())
        assertEquals(post,TimelineCodec.decode(TimelineCodec.encode(Timeline(listOf(post)))).posts.single())
    }
    @Test fun topLevelPreviewAndCursor() {
        val result=ThreadPage.parse(JSONObject("""{"ok":1,"data":{"data":[$top,$top],
            "total_number":23,"max_id":"88888888888888888","max_id_type":1}}"""),comment)
        val root=result.entries.single()
        assertEquals(5,root.replyCount)
        assertEquals("111111111111111111",root.replies.single().id)
        assertTrue(root.fullPhoto.endsWith("l.jpg"))
        assertEquals(23,result.total)
        assertEquals("/comments/hotflow?id=987&mid=987&max_id_type=1&max_id=88888888888888888",
            comment.copy(cursor=result.next!!).path())
    }
    @Test fun nestedRootAndStopCursor() {
        val result=ThreadPage.parse(JSONObject("""{"ok":1,"rootComment":[$top],"data":[$child],"total_number":1,"max_id":0}"""),floor)
        assertEquals("根评论",result.root?.text)
        assertEquals("子回复",result.entries.single().text)
        assertEquals(2,result.entries.single().likes)
        assertNull(result.next)
        assertEquals("/comments/hotFlowChild?cid=123&max_id=0&max_id_type=0",floor.path())
    }
    @Test fun repeatedCursorDoesNotLoop() {
        val data=JSONObject("""{"data":{"data":[$top],"max_id_type":1,"max_id":"100"}}""")
        assertNull(ThreadPage.parse(data,comment.copy(cursor=Cursor(2,"100","1"))).next)
    }
    @Test fun replyPictureAcceptsUrlAndKeepsThumbnailWhenLargeIsUntrusted() {
        val reply = ThreadPage.parse(JSONObject("""{"ok":1,"data":[
            {"id":81,"pic":{"url":"//wx4.sinaimg.cn/th.jpg","large":"//wx4.sinaimg.cn/full.jpg"}},
            {"id":82,"pic":{"url":"//wx4.sinaimg.cn/s.jpg","large":"https://bad.invalid/full.jpg"}}
            ]}"""),floor)
        assertEquals("https://wx4.sinaimg.cn/full.jpg",reply.entries.first().fullPhoto)
        assertEquals("https://wx4.sinaimg.cn/s.jpg",reply.entries.last().fullPhoto)
    }
    @Test fun pageIndexedRepostsAndLikers() {
        val q = ThreadQuery("987",Section.REPOST)
        val page = ThreadPage.parse(JSONObject("""{"data":{"max":2,"hot_data":[$top],"data":[$top,$child]}}"""),q)
        assertEquals(2,page.entries.size)
        assertEquals("/api/statuses/repostTimeline?id=987&page=2",q.copy(cursor=page.next!!).path())
        assertEquals("根评论",page.entries.first().repost?.html)
        val likes=ThreadPage.parse(JSONObject("""{"data":{"max":1,"data":[{"user":$user}]}}"""),ThreadQuery("987",Section.LIKE))
        assertNull(likes.next)
        assertEquals("小满",likes.entries.single().name)
    }
    @Test fun errorsAreNotEmptyPages() {
        assertThrows(RemoteIssue::class.java) { ThreadPage.parse(JSONObject("""{"ok":0,"msg":"请验证"}"""),comment) }
        assertThrows(RemoteIssue::class.java) { ThreadPage.parse(JSONObject("""{"ok":1,"data":{}}"""),floor) }
        assertTrue(ThreadPage.parse(JSONObject("""{"ok":1,"data":{"data":[]}}"""),comment).entries.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { floor.copy(id="4&abc").path() }
    }
    @Test fun editorUsesSelectedCommentAndPreservesText() {
        val parent=ThreadPage.parse(JSONObject("""{"data":{"data":[$top]}}"""),comment).entries.single()
        val action=Draft(Section.CHILD,parent).action("987","  中文😊 &?  ")
        assertEquals("/api/comments/reply",action.path)
        assertEquals("123",action.fields["cid"])
        assertEquals("中文😊 &?",action.fields["content"])
        assertThrows(IllegalArgumentException::class.java) { Draft(Section.REPOST).action("987","  ") }
    }
}
