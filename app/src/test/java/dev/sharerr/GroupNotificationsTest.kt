package dev.sharerr

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GroupNotificationsTest {
    private val account=Account("11","甲","","rr_test")
    private val items=parseGroupNotifications(JSONObject("""{"result":true,"messages":[
      {"id":"81","type":421,"gid":"27","from_uid":49,"from_user":{"screen_name":"读者"},
       "group_info":{"name":"摄影群"},"msg":"喜欢摄影","status":2,"time":1700000000},
      {"id":"82","type":499,"group_info":{"id":"27"},"msg":"{\"title\":\"摄影群\",\"content1\":\"已加入群聊\"}"},
      {"id":"82","type":499,"group_info":{"id":"27"},"msg":{"title":"摄影群","content1":"已加入群聊"}}
    ]}"""))

    @Test fun onlyPendingRequestsCanBeReviewedAndConfirmationMustMatch() {
        val item=items.last().copy(status="待处理")
        assertThrows(IllegalArgumentException::class.java) { reviewRequest(items.last(),true) }
        assertEquals(mapOf("id" to "27","mid" to "81","status" to "2"),reviewRequest(item,true).fields)
        assertEquals("8",reviewRequest(item,false).fields["status"])
        val confirmation=JSONObject("""{"message":{"id":81,"gid":27,"status":2}}""")
        confirmReview(confirmation,item,true)
        assertThrows(RemoteIssue::class.java) { confirmReview(confirmation,item,false) }
        assertThrows(RemoteIssue::class.java) { confirmReview(confirmation,item.copy(groupId="33"),true) }
    }

    @Test fun handlesNoticesAndJoinRequests() {
        assertEquals(listOf("82","81"),items.map { it.id })
        assertEquals("已加入群聊",items.first().body)
        assertEquals("27",items.first().groupId)
        val request=items.last()
        assertEquals("读者",request.applicant?.name)
        assertEquals("入群理由：喜欢摄影",request.body)
        assertEquals("已同意",request.status)
        assertEquals(1700000000000L,request.time)
        assertTrue(parseGroupNotifications(JSONObject("""{"result":1,"messages":[]}""")).isEmpty())
        assertThrows(RemoteIssue::class.java) { parseGroupNotifications(JSONObject("""{"result":false,"messages":[]}""")) }
    }

    @Test fun retriesSameCursorAndStopsOnOverlappingLastPage() {
        val requests=mutableListOf<String>()
        val api=object:MessageApi {
            override suspend fun groupNotifications(account:Account,before:String):List<GroupNotification> {
                requests+=before
                return when(requests.size) {
                    1 -> items.take(1)
                    2 -> error("模拟超时")
                    else -> items
                }
            }
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=error("不读取私信")
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=error("不打开会话")
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("禁止发送")
            override fun close() {}
        }
        val page=GroupNotifications(account,api,CoroutineScope(Dispatchers.Unconfined))
        page.fetch(true)
        assertNotNull(page.error)
        assertEquals(items.take(1),page.rows)
        page.retry()
        assertEquals(items,page.rows)
        assertNull(page.error)
        page.fetch(true)
        assertFalse(page.more)
        assertEquals(listOf("","82","82","81"),requests)
        page.close()
    }
}
