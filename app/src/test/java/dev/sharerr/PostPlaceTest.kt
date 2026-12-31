package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PostPlaceTest {
    private val page="""{"type":"place","page_title":"武汉·湖畔公园","page_id":"100101B01234",
        "page_url":"https://m.weibo.cn/p/100101B01234","content1":"湖畔路","content2":"3人来过 9条微博 8张图片"}"""
    private fun post(card:String)=JSONObject("""{"id":1,"page_info":$card}""").asPost()!!

    @Test fun placeReplacesGenericCardAndSurvivesRepostAndCache() {
        val item=JSONObject("""{"id":1,"region_name":"发布于湖北","retweeted_status":{"id":2,"page_info":$page}}""").asPost()!!
        assertNull(item.place)
        val inner=item.repost!!
        assertNull(inner.feature)
        val place=inner.place!!
        assertEquals("湖畔公园 · 武汉",place.label)
        assertEquals("湖畔路 · 3人来过 9条微博 8张图片",place.summary)
        assertTrue(place.matchesSuffix(" 武汉·湖畔公园 ",place.link))
        assertFalse(place.matchesSuffix("武汉·湖畔公园","https://weibo.com/p/100101B09999"))
        assertFalse(place.matchesSuffix("武汉·湖畔公园","https://example.org/p/100101B01234"))
        assertFalse(place.matchesSuffix("作者另写的文字",place.link))
        assertFalse(place.matchesSuffix("武汉·湖畔公园","https://m.weibo.cn/detail/1234"))
        assertTrue(place.matchesSuffix("武汉·湖畔公园","https://weibo.cn/sinaurl?u=https%3A%2F%2Fweibo.com%2Fp%2F100101B01234"))
        assertTrue(place.matchesSuffix("武汉·湖畔公园","https://t.cn/ABCD"))
        assertEquals(item,TimelineCodec.decode(TimelineCodec.encode(Timeline(listOf(item)))).posts.single())
    }

    @Test fun promotesOnlyConfirmedPlaceLinksInOlderSnapshots() {
        val old=JSONObject(TimelineCodec.encode(Timeline(listOf(post("{}")))))
        val row=old.getJSONArray("pages").getJSONArray(0).getJSONObject(0)
        fun restore(url:String):Post {
            row.put("feature",Feature("网页","武汉·公园","","",url,"").json())
            return TimelineCodec.decode(old.toString()).posts.single()
        }
        val restored=restore("https://m.weibo.cn/p/index?containerid=100101B123")
        assertNull(restored.feature)
        assertEquals("100101B123",restored.place!!.container)
        for(url in listOf("https://weibo.com/p/100808123","https://weibo.com.evil.example/p/100101B123",
            "https://example.org/?containerid=100101B123","https://weibo.com/p/100101B123%26other")) {
            val generic=restore(url)
            assertNull(generic.place)
            assertEquals("网页",generic.feature?.kind)
        }
    }

    @Test fun independentAnnotationsKeepVideoOrArticleAndNeverUseIPOrUserLocation() {
        val article=JSONObject("""{"id":11,"page_info":{"type":"article","page_title":"城市记录",
            "page_url":"https://weibo.com/ttarticle/p/show?id=123"},
            "annotations":[{},{"place":{"poiid":"B987","title":"公园"}}]}""").asPost()!!
        assertEquals("文章",article.feature!!.kind)
        assertEquals("公园",article.place!!.label)
        assertEquals("100101B987",article.place!!.container)
        val video=JSONObject("""{"id":9,"page_info":{"type":"video"},"url_struct":[{"object_type":"place",
            "url_title":"城中书屋","object_id":"1022:100101B1"}]}""").asPost()!!
        assertEquals("城中书屋",video.place!!.name)
        assertNull(JSONObject("""{"id":3,"region_name":"发布于北京","user":{"location":"武汉"},"text":"武汉·公园"}""").asPost()!!.place)
        assertEquals("100101B12",post("""{"page_title":"广场","page_url":"sinaweibo://pageinfo?containerid=100101B12"}""").place?.container)
    }

    @Test fun placeLookupUsesOnlyThePostContainerAndEscapesPagination() {
        val place=post(page).place!!
        val account=Account("1","测试","","test")
        val query=LibraryQuery(Shelf.PLACE,place=place,cursor="a&b",page=2)
        assertEquals("/api/container/getIndex?containerid=100101B01234&openApp=0&page=2&since_id=a%26b",query.path(account))
        assertThrows(IllegalArgumentException::class.java) {
            query.copy(place=place.copy(container="100101B01&lat=45")).path(account)
        }
        val result=LibraryResult.parse(JSONObject("""{"data":{"cards":[{"card_group":[{"mblog":{"id":12,"text":"地点动态"}}]}]}}"""),query)
        assertEquals("12",(result.rows.single() as FoundPost).post.id)
    }
}
