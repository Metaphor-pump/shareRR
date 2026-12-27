package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatGroupLinkTest {
    private val id="5120000000000001"
    private val link=ChatGroupLink(id,"测试群")

    @Test fun recognizesGroupCardsBeforeGenericWebLinks() {
        for(url in listOf("https://weibo.com/p/230491$id","//www.weibo.com/p/230491$id/?from=feed",
            "/client/version/group?containerid=230491$id","/p/index?containerid=230491$id",
            "sinaweibo://groupchat?id=$id","sinaweibo://groupinfo?type=1&group_id=$id",
            "/feature/openapp?scheme=sinaweibo%3A%2F%2Fgroupinfo%3Fgroup_id%3D$id",
            "/sinaurl?u=https%3A%2F%2Fweibo.com%2Fp%2F230491$id",link.scheme,link.web)) {
            assertEquals(url,ReadingTarget.Group(link),readingTarget(url," 测试群 "))
        }
    }

    @Test fun skipGroupBannerForPostsAndCachedPreviewsButKeepInlineLink() {
        val url="https://weibo.com/p/230491$id"
        val body="""欢迎加入<a href="$url">测试群</a>"""
        val cached=Feature("网页","测试群","","",url,"").json()
        val post=JSONObject().put("id","123").put("text",body).put("page_info",cached).asPost()!!
        assertNull(post.feature)
        assertNull(cached.feature())
        assertEquals(body,post.html)
        assertEquals(ReadingTarget.Group(link),readingTarget(url,"测试群"))
        assertNotNull(cached.put("page_url","https://example.org/").feature())
    }

    @Test fun rejectsUnrelatedRoutesAndMalformedIds() {
        for(url in listOf("https://weibo.com.example/p/230491$id","https://user@weibo.com/p/230491$id",
            "https://weibo.com:123/p/230491$id","/p/2304910","/p/230491abc","/p/230491$id/more",
            "/u/$id","/client/version/group?containerid=100505$id","sinaweibo://groupchat?id=1&id=2",
            "sinaweibo://groupinfo?group_id=12%263","javascript://weibo.com/p/230491$id")) {
            assertFalse(url,readingTarget(url,"测试群") is ReadingTarget.Group)
        }
    }

    @Test fun readsMemberPreviewWithoutTrustingInvalidRows() {
        val data=JSONObject("""{"id":$id,"name":"测试群","owner":2,"member_count":35,"max_member":100,
            "avatar":"javascript:bad","member_infos":[{"uid":1},{"uid":2,"screen_name":"群主"},
            {"uid":1},{"uid":"bad"},null]}""")
        val card=groupCard(data,id)!!
        assertEquals(listOf("群主","1"),card.people.map { it.name })
        assertEquals(35,card.count)
        assertEquals(100,card.limit)
        assertEquals("",card.face)
        assertNull(card.joined)
        assertNull(groupCard(data,"123"))
        assertNull(groupCard(data.put("error_code",10012),id))
        assertNull(groupCard(JSONObject(),id))
    }
}
