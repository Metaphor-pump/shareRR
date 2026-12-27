package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val account=Account("1","自己","","test")
    @Test fun linksPreserveTargetAndRejectOtherSchemes() {
        assertEquals(ReadingTarget.Person("91"),readingTarget("/u/91?from=x","@作者"))
        assertEquals(ReadingTarget.Post("211"),readingTarget("https://m.weibo.cn/detail/211","网页链接"))
        assertEquals(ReadingTarget.Mention("作者"),readingTarget("","@作者"))
        assertEquals(ReadingTarget.Topic("#摄影#"),readingTarget("/search?q=word","#摄影#"))
        assertEquals(ReadingTarget.Web("https://example.com/path",false),readingTarget("https://example.com/path","链接"))
        for(url in listOf("javascript:alert(1)","intent://scan","file:///x","https://user@example.com","//x:90/"))
            assertNull(readingTarget(url,"网页链接"))
    }
    @Test fun weiboImageLinksDecodeTheRedirectOnceAndKeepPhotoOrderIndependentOfLabels() {
        val first="https://wx2.sinaimg.cn/large/first.jpg"
        assertEquals(ReadingTarget.Picture(first),readingTarget(
            "https://weibo.cn/sinaurl?u=https%3A%2F%2Fwx2.sinaimg.cn%2Flarge%2Ffirst.jpg"," 查看图片"))
        assertEquals(ReadingTarget.Picture("https://wx1.sinaimg.cn/large/second.jpg?a=%2B&b=2"),
            readingTarget("/sinaurl?source=web&u=http%3A%2F%2Fwx1.sinaimg.cn%2Flarge%2Fsecond.jpg%3Fa%3D%252B%26b%3D2","查看图片"))
        assertEquals(ReadingTarget.Picture(first),readingTarget("//wx2.sinaimg.cn/large/first.jpg","图片"))
        assertEquals(ReadingTarget.Picture("https://wx1.sinaimg.com/large/noExt"),
            readingTarget("https://wx1.sinaimg.com/large/noExt","查看图片"))
        val encoded="https%3A%2F%2Fwx2.sinaimg.cn%2Flarge%2Ffirst.jpg"
        for(url in listOf("https://example.org/sinaurl?u=$encoded","https://weibo.cn/other?u=$encoded",
            "https://weibo.cn/sinaurl?u=$encoded&u=$encoded","https://weibo.cn/sinaurl?u=https://wx2.sinaimg.cn.evil.test/a.jpg",
            "https://weibo.cn/sinaurl?u=https%3A%2F%2Fuser%40wx1.sinaimg.cn%2Fa.jpg",
            "https://weibo.cn/sinaurl?u=https://wx2.sinaimg.cn:123/a.jpg","https://wx2.sinaimg.cn/help.html",
            "https://example.org/photo.jpg")) assertTrue(url,readingTarget(url,"查看图片") is ReadingTarget.Web)
    }

    @Test fun libraryParsesMobileCardsLikesAndContacts() {
        val q=LibraryQuery(Shelf.FAVORITES)
        assertTrue(q.path(account).contains("230259"))
        val post="""{"id":123,"text":"内容","user":{"id":88,"screen_name":"旅行者"}}"""
        val json=JSONObject("""{"ok":1,"data":{"cards":[{"card_group":[{"mblog":$post},{"mblog":$post}]}],"maxPage":2}}""")
        val page=LibraryResult.parse(json,q)
        assertEquals("123",(page.rows.single() as FoundPost).post.id)
        assertTrue((page.rows.single() as FoundPost).post.favorited)
        assertTrue(page.hasNext)
        assertFalse(LibraryResult.parse(json,q.copy(page=2)).hasNext)
        val likes=LibraryResult.parse(JSONObject("""{"ok":1,"data":{"statuses":[$post]}}"""),LibraryQuery(Shelf.LIKES))
        assertEquals("p-123",likes.rows.single().key)
        val fans=LibraryQuery(Shelf.FANS,"13")
        val contacts=LibraryResult.parse(JSONObject("""{"ok":1,"data":{"cards":[{"card_group":[$post]}]}}"""),fans)
        assertEquals("u-88",contacts.rows.single().key)
        assertTrue(fans.path(account).contains("fans_-_13"))
        assertTrue(fans.copy(uid="1").path(account).contains("selffans"))
        assertThrows(IllegalArgumentException::class.java) { fans.copy(uid="1&id=2").path(account) }
    }
    @Test fun favoritesAreSavedAndReflectedWithoutLosingText() {
        val sample=JSONObject("""{"id":"33","text":"摘要","favorited":1}""").asPost()!!
        val edited=sample.copy(html="全文",liked=true,likes=66,favorited=false)
        assertTrue(TimelineCodec.decode(TimelineCodec.encode(Timeline(listOf(sample)))).posts.first().favorited)
        assertEquals(sample.copy(likes=66,liked=true,favorited=false),sample.synced(edited))
        assertFalse(sample.copy(id="44",repost=sample).synced(edited).repost!!.favorited)
    }
    @Test fun groupMembershipUsesStringIds() {
        val data=JSONObject("""{"ok":1,"data":{"lists":[{"gid":"12","name":"同学"},{"gid":"13","name":"朋友"}],"listed":{"lists":[{"idstr":"13"}]}}}""")
        val result=MemberGroups.parse(data)
        assertEquals(setOf("13"),result.joined)
        assertEquals(2,result.groups.size)
        assertEquals(mapOf("uid" to "34","gid" to "13"),membership("34","13",false).fields)
        assertThrows(IllegalArgumentException::class.java) { membership("34","13&gid=12",true) }
    }
    @Test fun nearbyNeedsExplicitCoordinatesAndFiltersInvalidValues() {
        val nearby=LibraryQuery(Shelf.NEARBY)
        assertThrows(IllegalArgumentException::class.java) { nearby.path(account) }
        assertThrows(IllegalArgumentException::class.java) { nearby.copy(coords=91.0 to 0.0).path(account) }
        assertTrue(nearby.copy(coords=12.0 to 26.0).path(account).endsWith("&lat=12.0&lon=26.0"))
    }
}
