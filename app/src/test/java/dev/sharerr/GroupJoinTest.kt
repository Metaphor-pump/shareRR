package dev.sharerr

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GroupJoinTest {
    private val link=ChatGroupLink("5120000000000001","测试群")
    private val room=ChatPeer(link.id,link.name,group=true)
    private val account=Account("41","测试账号","","rr_fake")
    private val ok=JSONObject("""{"result":true}""")

    @Test fun rulesAndMembershipAreSeparate() {
        assertEquals(GroupAccess.DIRECT,groupAccess(JSONObject("""{"validate_type":1}""")))
        assertEquals(GroupAccess.REVIEW,groupAccess(JSONObject("""{"validate_type":3}""")))
        assertEquals(GroupAccess.SPECIAL,groupAccess(JSONObject("""{"validate_type":4}""")))
        assertEquals(GroupAccess.FULL,groupAccess(JSONObject("""{"member_count":100,"max_member":100}""")))
        assertEquals(GroupAccess.FAN,groupAccess(JSONObject("""{"affiliation":[1],"affi_join_type":2,"affi_friendship":[1]}""")))
        assertTrue(membership(JSONObject().put(link.id,true),link.id)==true)
        assertTrue(membership(JSONObject().put(link.id,0),link.id)==false)
        assertNull(membership(JSONObject().put("other",1),link.id))
        assertNull(membership(JSONObject().put(link.id,"unexpected"),link.id))
    }

    @Test fun joiningRequiresConfirmationFromMembershipEndpoint()=runBlocking {
        var posts=0
        val result=joinGroup(link,GroupAccess.DIRECT,"",{posts==1}) {
            posts++
            assertEquals(link.id,it["id"])
            assertFalse(it.containsKey("msg"))
            ok
        }
        assertEquals(JoinResult.Joined,result)
        assertEquals(JoinResult.Joined,joinGroup(link,GroupAccess.DIRECT,"",{true}) {error("重复申请")})
        assertEquals(JoinResult.Unknown,joinGroup(link,GroupAccess.DIRECT,"",{false}) {ok})
        assertEquals(1,posts)
    }

    @Test fun reviewDoesNotSubscribeOrOpenChat()=runBlocking {
        assertEquals(JoinResult.Pending,joinGroup(link,GroupAccess.REVIEW," 你好&=🙂 ",{false}) {
            assertEquals("你好&=🙂",it["msg"])
            assertFalse(it.containsKey("create_attention"))
            ok
        })
        assertEquals(JoinResult.Rejected("已满"),joinGroup(link,GroupAccess.REVIEW,"申请",{false}) {
            JSONObject("""{"error":"已满","error_code":1}""")
        })
        var attempts=0
        assertEquals(JoinResult.Unknown,joinGroup(link,GroupAccess.REVIEW,"申请",{null}) { attempts++;null })
        assertEquals(1,attempts)
    }

    @Test fun rejectsEmptyAndOversizedApplications() {
        assertEquals(50,reasonLength("a".repeat(100)))
        for(msg in listOf("   ","中".repeat(51))) {
            assertThrows(IllegalArgumentException::class.java) {joinFields(link,GroupAccess.REVIEW,msg)}
        }
        assertThrows(IllegalStateException::class.java) {joinFields(link,GroupAccess.SPECIAL,"")}
    }

    @Test fun joinOpenSendReceiveAndReopen()=runBlocking {
        var joined=false
        var posts=0
        val mid="9123456789123456789"
        val ack=JSONObject("""{"ok":1,"data":{"gid":"${link.id}","msgs":[{"mid":"$mid",
            "from_user":{"id":41},"time":1600000000,"content":"群消息"}]}}""")
        val api=object:MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=InboxPage(emptyList(),false)
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String):ChatPage {
                check(joined && peer==room)
                val rows=when {
                    posts==0 -> """[{"id":"7","sender_id":"63","text":"欢迎"}]"""
                    else -> """[{"id":"$mid","sender_id":"41","text":"群消息"},{"id":"9123456789123456790","sender_id":"63","text":"收到"}]"""
                }
                if(posts==1 && since.isNotEmpty()) assertEquals("7",since)
                return ChatPage.parse(JSONObject("""{"ok":1,"data":{"title":"测试群","msgs":$rows}}"""),peer)
            }
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("不能发送为私信")
            override suspend fun sendGroupText(account:Account,peer:ChatPeer,text:String):ChatLine? {
                assertEquals(Submission("/api/groupchat/send",mapOf("gid" to link.id,"content" to "群消息")),peer.send(text))
                if(++posts>1) throw RemoteIssue(RemoteIssue.Kind.WEB,"禁言中")
                return groupReceipt(ack,peer,account.uid)
            }
            override fun close() {}
        }
        val center=MessageCenter(account,api,CoroutineScope(Dispatchers.Unconfined)) {}
        assertEquals(JoinResult.Joined,joinGroup(link,GroupAccess.DIRECT,"",{joined}) {joined=true;ok})
        val chat=center.conversation(room)
        assertEquals("欢迎",chat.rows.single().text)
        chat.text="群消息"
        chat.send()
        assertEquals(listOf("收到","群消息","欢迎"),chat.rows.map {it.text})
        assertEquals("",chat.text)
        assertEquals("收到",center.chats.rows.single().actor.text)
        chat.text="群消息"
        chat.send()
        assertEquals("群消息",chat.text)
        assertTrue(chat.sendError!!.contains("禁言中"))
        chat.close()
        center.fetch(InboxKind.CHATS)
        val reopened=center.conversation(center.chats.rows.single().peer!!)
        assertEquals("收到",reopened.rows.first().text)
        assertEquals(2,posts)
        assertNull(groupReceipt(ack,room,"99"))
        assertNull(groupReceipt(ack,room.copy(id="12"),account.uid))
        center.leftGroup(room)
        assertTrue(center.chats.rows.isEmpty())
        center.close()
    }
}
