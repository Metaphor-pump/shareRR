package dev.sharerr

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReaderUpgradeTest {
    private val account=Account("11","甲","","rr_test")
    private val incoming=ChatLine("123","22","乙","","问题",1)
    private val mine=ChatLine("124","11","甲","","回答",2)
    private val peer=ChatPeer("22","乙")
    private fun post(id:Int)=JSONObject("""{"id":$id}""").asPost()!!.copy(time=id.toLong())

    @Test fun newPostsExcludeDuplicatesAndKeepOlderCursor() {
        val base=Timeline(listOf(post(4),post(3)),"2")
        val page=Page(listOf(post(6),post(6),post(5),post(3),post(4),post(1)),"3")
        assertEquals(listOf("6","5"),base.unseen(page).map { it.id })
        assertTrue(base.unseen(Page(listOf(post(1)),null)).isEmpty())
        assertEquals("2",base.merge(page,false).next)
        assertEquals("4",base.posts.first().id)
    }

    @Test fun batchUsesOriginalsFromBothPostsAndSkipsVideos() {
        val url="https://wx1.sinaimg.cn/large/"
        val p=post(1).copy(media=listOf(Attachment("a","small",url+"a.png"),Attachment("v","",url+"v.jpg",true)),
            repost=post(2).copy(fullPics=listOf(url+"b.gif","file:///tmp/no")))
        assertEquals(listOf(url+"a.png",url+"b.gif"),p.album())
    }

    @Test fun shortLinksDispatchAndNeverFetchTheDestination()=runBlocking {
        val short="https://t.cn/x123"
        assertEquals(ReadingTarget.Short(short),readingTarget("http://t.cn/x123?from=test",""))
        suspend fun resolve(to:String)=resolveShortLink(short) { assertEquals(short,it);to }
        assertEquals(ReadingTarget.Post("211"),resolve("http://m.weibo.cn/detail/211"))
        assertEquals(ReadingTarget.Post("211"),resolve("https://weibo.cn/sinaurl?u=https%3A%2F%2Fm.weibo.cn%2Fdetail%2F211"))
        assertEquals("8123",(resolve("https://weibo.com/p/2304918123") as ReadingTarget.Group).info.id)
        assertEquals("1034:123",(resolve("https://weibo.com/tv/show/1034%3A123") as ReadingTarget.Video).key)
        val article="https://weibo.com/ttarticle/p/show?id=11"
        assertTrue(isArticleLink((resolve(article) as ReadingTarget.Web).href))
        assertEquals(ReadingTarget.Web("https://example.org/link",false),resolve("https://example.org/link"))
        assertNull(resolve(short))
        assertNull(resolve("javascript:alert(1)"))
        assertNull(resolve("https://bad@weibo.com/detail/211"))
        assertFalse(readingTarget("https://t.cn.example.org/x","") is ReadingTarget.Short)
    }

    @Test fun handlesShortLinkLandingPagesWithoutRunningScripts() {
        val url="https://weibo.com/p/230491123"
        assertEquals(url,shortLanding("""<meta http-equiv="Refresh" content="0; URL=$url">"""))
        assertEquals(url,shortLanding("""<script>window.location.replace('$url')</script>"""))
        assertNull(shortLanding("""<a href="$url">普通链接</a>"""))
        assertNull(shortLanding("""<script>location.href="javascript:bad"</script>"""))
    }

    @Test fun groupListIncludesSilentGroupsAndKeepsRecentMetadata() {
        val directory=joinedGroups(JSONObject("""{"join_groups":[{"id":"99","name":"安静群"},{"id":88,"system_name":"活跃群"},
            {"id":99},{"id":"x"}]}"""))
        val recent=directory.last().copy(unread=4,actor=directory.last().actor.copy(text="最新内容",created=42))
        val joined=groupDirectory(directory,listOf(recent))
        assertEquals(listOf("活跃群","安静群"),joined.map { it.actor.name })
        assertEquals(4,joined.first().unread)
        assertEquals("最新内容",joined.first().actor.text)
        assertTrue(joined.all { it.peer!!.group })
    }

    @Test fun recallOnlyOwnMessagesWithExplicitSuccess() {
        assertEquals(mapOf("id" to "124"),recallRequest(account,peer,mine).fields)
        assertEquals(mapOf("gid" to "22","mid" to "124"),recallRequest(account,peer.copy(group=true),mine).fields)
        assertThrows(IllegalArgumentException::class.java) {recallRequest(account,peer,incoming)}
        assertThrows(RemoteIssue::class.java) {confirmRecall(JSONObject())}
        assertThrows(RemoteIssue::class.java) {confirmRecall(JSONObject("""{"error":"over 3 mins","result":true}"""))}
        confirmRecall(JSONObject("""{"result":true}"""))
    }

    @Test fun failedReplyKeepsDraftAndConfirmedRecallSurvivesStaleRefresh() {
        var sent=""
        var calls=0
        val api=object:MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=InboxPage(emptyList(),false)
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=ChatPage("聊天",listOf(mine,incoming))
            override suspend fun send(account:Account,peer:ChatPeer,text:String) {
                if(sent.isEmpty()) { sent=text;error("模拟超时") }
                sent=text
            }
            override suspend fun recall(account:Account,peer:ChatPeer,line:ChatLine) {
                if(++calls==1) error("模拟超时")
            }
            override fun close() {}
        }
        val chat=ChatModel(account,peer,api,CoroutineScope(Dispatchers.Unconfined)) {}
        chat.reply=incoming
        chat.text="收到"
        chat.send()
        assertEquals(incoming,chat.reply)
        assertEquals("收到",chat.text)
        chat.send()
        assertEquals("「乙：问题」\n收到",sent)
        assertNull(chat.reply)
        chat.recall(incoming)
        assertEquals(0,calls)
        chat.recall(mine)
        assertEquals(mine,chat.rows.first())
        chat.recall(mine)
        chat.fetch()
        assertEquals("你撤回了一条消息",chat.rows.first().text)
        assertEquals(2,calls)
        chat.close()
    }
}
