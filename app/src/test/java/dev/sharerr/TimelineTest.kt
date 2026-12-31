package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TimelineTest {
    private val post = JSONObject("""{"id":12345678901234567,"text":"正文","created_at":"Tue May 31 17:46:55 +0800 2022",
        "user":{"screen_name":"闻风","follow_me":true,"verified":true,"profile_image_url":"//tvax1.sinaimg.cn/a.jpg"},
        "pics":[{"url":"https://wx2.sinaimg.cn/x.jpg"},{"url":"file:///bad"}],
        "retweeted_status":{"idstr":"55","text":"转发","page_info":{"type":"video"}}}""")
    private fun page(vararg ids: Int) = Page.parse(JSONObject("""{"ok":1,"data":{"statuses":[${ids.joinToString { """{"id":$it}""" }}]}}"""))

    @Test fun arrivalKeepsVisiblePostAndBoundsTravelAcrossDetachedPages() {
        val old=page(*(1..140).toList().toIntArray()).posts
        val fresh=page(*(201..230).toList().toIntArray()).posts
        val joined=fresh.take(1)+old
        val near=feedArrival(old,4,joined,4)
        assertSame(joined,near.rows)
        assertEquals(5,near.start)
        for (updated in listOf(joined,fresh)) {
            val far=feedArrival(old,120,updated,4)
            assertEquals(updated.take(8),far.rows.take(far.start))
            assertEquals(old.subList(120,124),far.rows.drop(far.start).take(4))
            assertEquals(far.rows.distinctBy(Post::id),far.rows)
        }
    }

    @Test fun requiresConfirmedIdentity() {
        assertEquals("98", JSONObject("""{"data":{"login":true,"uid":98}}""").userId())
        assertEquals(RemoteIssue.Kind.EXPIRED,assertThrows(RemoteIssue::class.java) {
            JSONObject("""{"data":{"login":false}}""").userId()
        }.kind)
        assertThrows(RemoteIssue::class.java) { JSONObject("""{"data":{"login":true,"uid":"bad"}}""").userId() }
    }
    @Test fun parseNestedAndKeepPrecision() {
        val p = Page.parse(JSONObject("""{"ok":1,"data":{"statuses":[$post,$post]}}""")).posts.single()
        assertEquals("12345678901234567",p.id)
        assertEquals("55",p.repost?.id)
        assertTrue(p.time>0)
        assertTrue(Group.MUTUAL.accepts(p) && Group.PHOTO.accepts(p) && Group.VIDEO.accepts(p))
        assertFalse(Group.ORIGINAL.accepts(p))
        assertEquals(listOf("https://wx2.sinaimg.cn/x.jpg"),p.pics)
        assertEquals("https://tvax1.sinaimg.cn/a.jpg",p.avatar)
        assertEquals("",safeImage("https://wx2.sinaimg.cn.bad.com/pic"))
    }
    @Test fun errorIsNotEmpty() {
        assertEquals(RemoteIssue.Kind.WEB,assertThrows(RemoteIssue::class.java) { Page.parse(JSONObject("""{"ok":0}""")) }.kind)
        assertThrows(RemoteIssue::class.java) { Page.parse(JSONObject("""{"ok":1,"data":{}}""")) }
        assertTrue(page().posts.isEmpty())
    }
    @Test fun preservesOrderingAndCursor() {
        val first = Timeline().merge(page(8,6,7),false)
        val more = first.merge(page(7,5,4,4),true)
        val newer = more.merge(page(9,8,6),false)
        assertEquals(listOf("9","8","6","7","5","4"),newer.posts.map { it.id })
        assertEquals("4",newer.next)
        assertTrue(newer.merge(page(4),true).end)
        assertEquals(newer,newer.merge(page(),false))
        assertEquals(listOf("20","19"),newer.merge(page(20,19),false).posts.map { it.id })
    }
    @Test fun customGroupAndCursor() {
        val groups = Group.parse(org.json.JSONArray("""[{"name":"自定义","gid":"20010500037621942"},
            {"name":"重复","gid":"20010500037621942"},{"name":"坏数据","gid":"&uid=1"}]"""))
        val group = groups.single()
        assertEquals("/feed/group?gid=20010500037621942",group.path(null))
        assertEquals("/feed/group?gid=20010500037621942&max_id=700",group.path("700"))
        assertEquals("/feed/friends?max_id=700",Group.ALL.path("700"))
        assertThrows(IllegalArgumentException::class.java) { group.path("123&other=4") }
        val page = Page.parse(JSONObject("""{"ok":1,"data":{"max_id":"999","statuses":[{"id":777}]}}"""))
        assertEquals("999",page.next)
    }
    @Test fun chunksAndTruncation() {
        val model = Page.parse(JSONObject("""{"data":{"statuses":[$post]}}""")).posts.single()
        for (n in listOf(0,1,199,200,201,2000,2001)) {
            val t = Timeline(List(n) { model.copy(id=(it+1).toString()) },"999",true)
            val copy = TimelineCodec.decode(TimelineCodec.encode(t))
            assertEquals(t.posts.take(2000),copy.posts)
            assertEquals(if(n>2000)"2000" else "999",copy.next)
            assertEquals(n<=2000,copy.end)
        }
    }
}
