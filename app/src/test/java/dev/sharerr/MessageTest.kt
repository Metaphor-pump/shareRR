package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*

class MessageTest {
    private val account=Account("41","测试账号","","rr_fake")
    private val actor="""{"id":63,"screen_name":"读者"}"""
    private val peer=ChatPeer("63","读者")
    private val comment="""{"user":$actor,"idstr":"9123456789123456789","text":"评论正文",
        "status":{"mid":"154321","text":"上文","user":{"id":41}}}"""

    @Test fun countsRespectTypeSwitchesAndSeparateMentions() {
        val counts=Unread.parse(JSONObject("""{"ok":1,"data":{"mention_status":2,"mention_cmt":3,"mention":5,
            "cmt":6,"dm":7,"attitude":8,"follower":312,"msgbox":-3}}"""))
        assertEquals(5,counts.mentions)
        assertEquals(26,counts.total)
        assertEquals(19,counts.filtered(Preferences().with(Option.DIRECT,false)).total)
        assertEquals(0,counts.filtered(Preferences().with(Option.UNREAD,false)).total)
        assertThrows(RemoteIssue::class.java) { Unread.parse(JSONObject("""{"ok":1,"data":{}}""")) }
    }

    @Test fun readPageVariantsPreserveIdsAndTargets() {
        val result=InboxPage.parse(JSONObject("""{"ok":1,"data":{"maxPage":2,"data":[$comment,$comment]}}"""),InboxKind.MENTION_COMMENT,1)
        assertTrue(result.more)
        val row=result.rows.single()
        assertEquals("9123456789123456789",row.actor.id)
        assertEquals("154321",row.post!!.id)
        assertEquals("63",row.actor.uid)
        val list=InboxList(InboxKind.COMMENTS)
        list.merge(result,1)
        list.merge(result,2)
        assertEquals(1,list.rows.size)
        assertEquals(0,list.next)
        val post=InboxPage.parse(JSONObject("""{"data":[{"mid":"435","user":$actor,"text":"提及"}]}"""),InboxKind.MENTION,1)
        assertEquals("435",post.rows.single().post?.id)
        assertEquals("/message/mentionsAt?page=3",InboxKind.MENTION.path(3))
        assertEquals("/message/mentionsCmt?page=2",InboxKind.MENTION_COMMENT.path(2))
        assertEquals("/message/cmt?page=1",InboxKind.COMMENTS.path(1))
        assertEquals("/message/attitude?page=1",InboxKind.LIKES.path(1))
        assertThrows(RemoteIssue::class.java) { InboxPage.parse(JSONObject("""{"data":[{}]}"""),InboxKind.CHATS,1) }
    }

    @Test fun acceptOnlyValidChatRecipients() {
        val room="""{"id":"1","scheme":"/message/chat?uid=63&unfollowing=1","user":$actor,"unread":4,"text":"一条私信"}"""
        val row=InboxPage.parse(JSONObject("""{"ok":1,"data":[$room]}"""),InboxKind.CHATS,1).rows.single()
        assertEquals(4,row.unread)
        assertEquals("/api/chat/list?uid=63&unfollowing=1&count=20&max_id=902",row.peer!!.path("902"))
        assertEquals(Submission("/api/chat/send",mapOf("uid" to "63","content" to "在吗")),peer.send(" 在吗 "))
        assertThrows(IllegalArgumentException::class.java) { peer.send(" ") }
        assertThrows(IllegalArgumentException::class.java) { ChatPeer("4&gid=1","") }
        assertThrows(IllegalArgumentException::class.java) { peer.path(since="7?") }
        for(bad in listOf("https://other.invalid/message/chat?uid=63","/message/notes","/message/chat?uid=foo")) {
            assertNull(ChatPeer.parse(JSONObject().put("scheme",bad),false))
        }
    }

    @Test fun newConversationCanStartWithOnlyHeaderData() {
        val first=ChatPage.parse(JSONObject("""{"ok":1,"data":{"title":"新会话","users":{}}}"""),peer)
        assertTrue(first.newestFirst.isEmpty())
        assertEquals("新会话",first.title)
        assertThrows(RemoteIssue::class.java) { ChatPage.parse(JSONObject("""{"ok":1,"data":{"msgs":"invalid"}}"""),peer) }
        assertThrows(RemoteIssue::class.java) { ChatPage.parse(JSONObject("""{"ok":0,"login":0}"""),peer) }
    }

    @Test fun chatHistoryAndGroupOrder() {
        val json=JSONObject("""{"ok":1,"data":{"title":"会话","users":{"63":$actor},"msgs":[
            {"id":9123456789123456789,"sender_id":63,"text":"消息","created_at":1600000000,
            "attachment":{"original_image":{"url":"https://wx1.sinaimg.cn/large/x.png"}}},
            {"id":"40","sender_id":"41","text":"回复"}]}}""")
        val messages=ChatPage.parse(json,peer)
        assertEquals("9123456789123456789",messages.newestFirst.first().id)
        assertEquals("读者",messages.newestFirst.first().name)
        assertEquals("https://wx1.sinaimg.cn/large/x.png",messages.newestFirst.first().photo)
        assertEquals(1600000000000L,messages.newestFirst.first().time)
        val room=ChatPeer("8","群",group=true)
        assertEquals("40",ChatPage.parse(json,room).newestFirst.first().id)
        assertEquals("/api/groupchat/list?gid=8&count=20&max_mid=40",room.path("40"))
        assertEquals("/api/groupchat/send",room.send("文字").path)
    }

    private open class FakeMessages : MessageApi {
        var attempts=0
        override suspend fun unread(account: Account)=Unread(mapOf(InboxKind.COMMENTS to 2,InboxKind.LIKES to 3))
        override suspend fun inbox(account: Account,kind: InboxKind,page: Int)=InboxPage(emptyList(),false)
        override suspend fun chat(account: Account,peer: ChatPeer,before: String,since: String): ChatPage {
            val ids=when {
                before.isNotEmpty() -> listOf("2","1")
                since.isNotEmpty() -> listOf("4","3")
                else -> listOf("3","2")
            }
            return ChatPage("会话",ids.map { ChatLine(it,"63","读者","","内容",1) })
        }
        override suspend fun send(account: Account,peer: ChatPeer,text: String) { attempts++;error("模拟超时") }
        override fun close() {}
    }
    @Test fun directoryMergesServerProfilesAndSpeakersWithoutReplacingFreshNames() {
        val room=ChatPeer("8","群",group=true)
        val api=object:FakeMessages() {
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String):ChatPage {
                val name=if(before.isBlank()) "新名" else "旧名"
                val row=if(before.isBlank()) "93" else "92"
                return ChatPage.parse(JSONObject("""{"ok":1,"data":{"title":"群",
                    "last_read_mid":"${if(before.isBlank()) "92" else "1"}",
                    "users":{"63":{"id":"63","screen_name":"$name"},"85":{"screen_name":"静默成员"},
                    "87":{"id":"88","screen_name":"错误映射"},"0":{"screen_name":"系统"}},
                    "msgs":[{"id":"$row","sender_id":"98","sender_screen_name":"发言人","text":"好"}]}}"""),room)
            }
        }
        val chat=ChatModel(account,room,api,CoroutineScope(Dispatchers.Unconfined)) {}
        chat.fetch(true)
        assertEquals("92",chat.readBoundary)
        assertEquals(setOf("新名","静默成员","发言人"),chat.participants.map {it.name}.toSet())
        val page=ChatBrowser(chat,true,CoroutineScope(Dispatchers.Unconfined))
        page.edit("85")
        assertEquals("静默成员",page.people.single().name)
        page.messagesFrom(page.people.single())
        assertTrue(page.matches.isEmpty())
        page.messagesFrom(chat.participants.single {it.uid=="98"})
        assertEquals(listOf("93","92"),page.matches.map {it.id})
        page.close()
        chat.close()
    }

    @Test fun chatHistoryFindsSparseMatchesStopsAtBoundAndDoesNotSkipOrRepeatRows() {
        val calls=mutableListOf<String>()
        val api=object:FakeMessages() {
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String):ChatPage {
                assertEquals("63",peer.id)
                assertEquals("",since)
                calls.add(before)
                fun line(id:Int)=ChatLine(id.toString(),if(id==3)"41" else "63","作者","",
                    when(id){3->"相片";1->"查找 Android https://weibo.com";else->"别的文字"},id.toLong(),
                    if(id==3)"image" else "")
                val id=before.toIntOrNull()
                return ChatPage("",when(id) {null->listOf(line(8));1->listOf(line(1));else->listOf(line(id),line(id-1))})
            }
        }
        val scope=CoroutineScope(Dispatchers.Unconfined)
        val chat=ChatModel(account,peer,api,scope) {}
        val page=ChatBrowser(chat,false,scope)
        page.edit("android")
        page.earlier()
        assertEquals(5,page.pages)
        assertEquals(emptyList<ChatLine>(),page.matches)
        page.earlier()
        assertEquals(2,page.pages)
        assertEquals("1",page.matches.single().id)
        page.earlier()
        assertFalse(chat.more)
        assertEquals(8,chat.rows.size)
        assertEquals(listOf("","8","7","6","5","4","3","2","1"),calls)
        page.edit("")
        page.select(ChatFilter.PICTURES)
        assertEquals("3",page.matches.single().id)
        page.select(ChatFilter.LINKS)
        assertEquals("1",page.matches.single().id)
        page.select(ChatFilter.MINE)
        assertEquals("3",page.matches.single().id)
        page.close()
        chat.close()
    }

    @Test fun searchCancellationRejectsLateResultsAndFailureRetriesSameCursor() {
        val waiting=CompletableDeferred<Unit>()
        var requests=0
        val api=object:FakeMessages() {
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String):ChatPage {
                if(before.isNotBlank()) {
                    assertEquals("2",before)
                    when(++requests) {
                        1 -> withContext(NonCancellable) {waiting.await()}
                        2 -> error("模拟分页中断")
                    }
                }
                return super.chat(account,peer,before,since)
            }
        }
        val scope=CoroutineScope(Dispatchers.Unconfined)
        val chat=ChatModel(account,peer,api,scope) {}
        val page=ChatBrowser(chat,false,scope)
        page.earlier()
        assertTrue(page.searching)
        page.edit("读者")
        waiting.complete(Unit)
        assertFalse(page.searching)
        assertFalse(chat.loading)
        assertEquals(2,chat.rows.size)
        page.earlier()
        assertNotNull(page.problem)
        page.earlier()
        assertNull(page.problem)
        assertEquals(3,page.matches.size)
        page.close()
        chat.close()
    }

    @Test fun readingRechecksRealUnreadCountsEvenWhenAnOlderPollIsRunning() {
        val hold=CompletableDeferred<Unit>()
        val requests=mutableListOf<InboxKind>()
        var reads=0
        val api=object:FakeMessages() {
            override suspend fun unread(account:Account):Unread {
                if(++reads==1) hold.await()
                return Unread(mapOf(InboxKind.CHATS to if(reads<3) 1 else 0,InboxKind.COMMENTS to if(reads==1) 5 else 0))
            }
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int):InboxPage {
                requests.add(kind)
                return InboxPage(emptyList(),false)
            }
        }
        val center=MessageCenter(account,api,CoroutineScope(Dispatchers.Unconfined)) {}
        center.checkAfterReading={true}
        center.poll()
        center.fetch(InboxKind.COMMENTS)
        hold.complete(Unit)
        assertEquals(1,center.unread.total)
        val chat=center.conversation(peer)
        assertEquals(0,center.unread.total)
        chat.fetch(true)
        assertEquals(3,reads)
        assertEquals(listOf(InboxKind.COMMENTS),requests)
        center.close()
    }

    @Test fun failedSendIsNotReplayedAndOverlappingPagesDoNotDuplicate() {
        val api=FakeMessages()
        val chat=ChatModel(account,peer,api,CoroutineScope(Dispatchers.Unconfined)) {}
        chat.fetch(true)
        chat.text="保留草稿"
        chat.send()
        chat.fetch()
        assertEquals(1,api.attempts)
        assertEquals("保留草稿",chat.text)
        assertNotNull(chat.sendError)
        assertEquals(listOf("4","3","2","1"),chat.rows.map {it.id})
        chat.close()
    }
    @Test fun countPollingDoesNotReadInboxAndClosingIgnoresLateCompletions() {
        val pending=CompletableDeferred<Unit>()
        var calls=0
        val api=object: FakeMessages() {
            override suspend fun inbox(account: Account,kind: InboxKind,page: Int): InboxPage {
                calls++
                if(kind==InboxKind.LIKES) withContext(NonCancellable) { pending.await() }
                return InboxPage(emptyList(),false)
            }
        }
        val center=MessageCenter(account,api,CoroutineScope(Dispatchers.Unconfined)) {}
        center.poll()
        assertEquals(0,calls)
        center.fetch(InboxKind.COMMENTS)
        assertEquals(3,center.unread.total)
        center.fetch(InboxKind.LIKES)
        center.close()
        pending.complete(Unit)
        assertFalse(center.lists.getValue(InboxKind.LIKES).loaded)
        assertEquals(2,calls)
    }
}
