package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*

class ChatUpgradeTest {
    private val group=groupCard(JSONObject("""{"id":"13","owner":"1","name":"旅行","admins":[2],
        "emeccs":["5"],"user_custom_msg_setting":1,"member_infos":[{"uid":1},{"uid":2},{"uid":3},{"uid":5}]}"""),"13")!!
    private fun change(action:RoomAction,id:String)=RoomChange(action,ChatParticipant(id,"成员"))

    @Test fun roomRolesAndWriteTargets() {
        assertEquals("群主",group.role("1"))
        assertEquals("管理员",group.role("2"))
        assertEquals("超级管理员",group.role("5"))
        assertFalse(change(RoomAction.REMOVE,"1").allowed("2",group))
        assertFalse(change(RoomAction.REMOVE,"2").allowed("2",group))
        assertFalse(change(RoomAction.REMOVE,"2").allowed("3",group))
        assertFalse(change(RoomAction.REMOVE,"5").allowed("2",group))
        assertFalse(change(RoomAction.PROMOTE,"3").allowed("2",group))
        assertFalse(change(RoomAction.INVITE,"3").allowed("2",group))
        assertFalse(change(RoomAction.INVITE,"8").allowed("3",group.copy(inviteDisabled=true)))
        assertFalse(change(RoomAction.INVITE,"3&uids=1").allowed("1",group))
        assertThrows(IllegalArgumentException::class.java) { change(RoomAction.DEMOTE,"2").request("13","3",group) }
        assertEquals(Submission("groupchat/kick.json",mapOf("id" to "13","uids" to "3")),
            change(RoomAction.REMOVE,"3").request("13","2",group))
        assertEquals("3",change(RoomAction.PROMOTE,"3").request("13","1",group).fields["admin_uid"])
        assertEquals("2",change(RoomAction.DEMOTE,"2").request("13","1",group).fields["admin_uid"])
        assertEquals("0",RoomChange(RoomAction.QUIET).request("13","3",group).fields["user_custom_msg_setting"])
        assertEquals("昵称",RoomChange(RoomAction.NICK,value=" 昵称 ").request("13","3",group).fields["nick"])
        assertFalse(RoomChange(RoomAction.ANNOUNCE,value="文本").allowed("3",group))
        assertEquals("公告",RoomChange(RoomAction.ANNOUNCE,value="公告").request("13","2",group).fields["content"])
    }

    @Test fun writesNeedPositiveAcknowledgement() {
        for(reply in listOf(null,JSONObject(),JSONObject("""{"error_code":1,"result":true}"""),JSONObject("""{"result":false}""")))
            assertThrows(RemoteIssue::class.java) { roomResult(reply,RoomAction.INVITE) }
        assertTrue(roomResult(JSONObject("""{"need_validate_invite_uids":[4]}"""),RoomAction.INVITE).contains("等待"))
        assertTrue(roomResult(JSONObject("""{"result":true}"""),RoomAction.INVITE).contains("成功"))
    }

    @Test fun separateBadgesAndSystemAlerts() {
        val badge=Preferences().withBadge(Option.DIRECT,false)
        assertFalse(badge[Option.DIRECT])
        assertTrue(Preferences.read(badge.asJson()).systemType(Option.DIRECT))
        val counts=Unread(mapOf(InboxKind.CHATS to 3,InboxKind.MENTION to 5))
        val prefs=Preferences().with(Option.DIRECT,false).with("notify-DIRECT","true").with("notify-MENTIONS","false")
        assertEquals(5,counts.filtered(prefs).total)
        assertEquals(3,counts.forNotification(prefs).total)
        assertEquals(0,counts.forNotification(prefs.with(Option.UNREAD,false)).total)
        assertTrue(InboxItem.parse(JSONObject("""{"user":{"id":45},"is_subscription":1}"""),InboxKind.CHATS)!!.subscription)
        assertFalse(InboxItem.parse(JSONObject("""{"gid":45,"is_subscription":1}"""),InboxKind.CHATS)!!.subscription)
    }

    @Test fun parseTextAndStructuredReplies() {
        assertEquals("回答",parseQuote("「读者：问题」\n回答")!!.remaining)
        assertEquals("「读者：问题」",parseQuote("「@读者:问题」\n- - - - -\n回答")!!.label)
        assertNull(parseQuote("正文「读者：问题」\n内容"))
        val ref=chatReference(JSONObject("""{"reply_message":{"mid":"9876543210987654321","text":"原文"}}"""))
        assertEquals("9876543210987654321",ref?.id)
        assertEquals("原文",ref?.label)
        val both=ChatLine("1","2","乙","","「甲：原文」\n正文",1,reference=ref)
        assertEquals("正文",both.messageBody)
        assertEquals(ref,both.quoteBlock)
        assertNull(chatReference(JSONObject("""{"reply_id":"3?uid=4"}""")))
    }

    @Test fun quoteFetchesOnlyAsFarAsTheOriginalAndPreservesBoundary() {
        val requests=mutableListOf<String>()
        val api=object:MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=error("no inbox")
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("no send")
            override fun close() {}
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String):ChatPage {
                requests+=before
                return ChatPage("",when(before) {
                    "" -> listOf(ChatLine("105","1","甲","","回答",5,reference=ChatReference("100","消息")),
                        ChatLine("104","1","甲","","消息",4))
                    "104" -> listOf(ChatLine("100","1","甲","","消息",1))
                    else -> error("too far")
                })
            }
        }
        val chat=ChatModel(Account("1","甲","","app"),ChatPeer("2","乙"),api,
            CoroutineScope(Dispatchers.Unconfined),initialUnread=1) {}
        chat.followQuote(chat.rows.first())
        assertEquals("100",chat.selectedLine)
        assertEquals("104",chat.readBoundary)
        assertEquals(listOf("","104"),requests)
        chat.close()
    }

    @Test fun newArrivalsAndRepeatedPagesDoNotMoveTheUnreadBoundary() {
        val api=object:MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=error("no inbox")
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("no send")
            override fun close() {}
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String):ChatPage {
                val ids=when {
                    before=="104" -> listOf("104","103","102")
                    since=="105" -> listOf("106","105")
                    since=="106" -> listOf("105","104")
                    else -> listOf("105","104")
                }
                return ChatPage("",ids.map {ChatLine(it,"2","乙","","消息",it.toLong())})
            }
        }
        val chat=ChatModel(Account("1","甲","","app"),ChatPeer("2","乙"),api,
            CoroutineScope(Dispatchers.Unconfined),initialUnread=3) {}
        assertTrue(chat.hasReadMarker)
        chat.fetch(automatic=true)
        chat.fetch(automatic=true)
        chat.showReadMarker()
        assertEquals("102",chat.readBoundary)
        assertEquals("102",chat.selectedLine)
        assertEquals(listOf("106","105","104","103","102"),chat.rows.map {it.id})
        chat.close()
    }

    @Test fun releaseRequiresMatchingSignedAssetMetadata() {
        fun json()=JSONObject("""{"tag_name":"v0.8.36","draft":false,"prerelease":false,
            "assets":[{"state":"uploaded","id":8,"size":200,"name":"ShareRR-0.8.36.apk","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]}""")
        val value=parseRelease(json())
        assertTrue(value.newer("0.8.9"))
        assertFalse(value.newer("0.8.36"))
        assertFalse(value.newer("0.10.0"))
        for(item in listOf(json().put("draft",true),json().put("prerelease",true),json().put("tag_name","v0.8.37"),
            json().apply {getJSONArray("assets").getJSONObject(0).put("digest","sha256:bad")}))
            assertThrows(IllegalArgumentException::class.java) {parseRelease(item)}
    }

    @Test fun onlyCompleteVerifiedUpdatesSurviveDownload() {
        val dir=kotlin.io.path.createTempDirectory("update-check").toFile()
        val release=AppRelease("0.8.36","",8,3,"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        var verified=0
        var percent=0
        try {
            for(body in listOf("ab","abcd","bad")) {
                assertThrows(java.io.IOException::class.java) {
                    runBlocking { cacheRelease(dir,release,body.byteInputStream(),{}) { verified++ } }
                }
                assertTrue(dir.listFiles()!!.isEmpty())
            }
            assertEquals(0,verified)
            assertThrows(IllegalStateException::class.java) {
                runBlocking { cacheRelease(dir,release,"abc".byteInputStream(),{}) { error("签名不符") } }
            }
            assertTrue(dir.listFiles()!!.isEmpty())
            val file=runBlocking { cacheRelease(dir,release,"abc".byteInputStream(),{percent=it}) { verified++ } }
            assertEquals("abc",file.readText())
            assertEquals(1,verified)
            assertEquals(100,percent)
        } finally { dir.deleteRecursively() }
    }

    @Test fun playerDragClampsAndScalesWithViewport() {
        assertEquals(1f,adjustedLevel(.6f,-700f,1000),.001f)
        assertEquals(0f,adjustedLevel(.6f,500f,1000),.001f)
        assertEquals(.75f,adjustedLevel(.5f,-325f,2000),.001f)
    }
}
