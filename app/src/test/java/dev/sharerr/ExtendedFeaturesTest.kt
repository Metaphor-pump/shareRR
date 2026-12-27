package dev.sharerr

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExtendedFeaturesTest {
    @Test fun numericAndDesktopPermalinks() {
        assertEquals("3501756485200075",permalinkId("z0JH2lOMb"))
        assertEquals(ReadingTarget.Post("3501756485200075"),readingTarget("https://weibo.com/1234/z0JH2lOMb?from=qr","原文"))
        assertEquals("3501756485200075",statusId("https://m.weibo.cn/status/z0JH2lOMb"))
        assertEquals(ReadingTarget.Topic("#摄影#"),readingTarget("/k/%E6%91%84%E5%BD%B1",""))
        assertNull(permalinkId("00///"))
        assertNull(statusId("https://weibo.com@evil.test/1234/z0JH2lOMb"))
    }
    @Test fun articleCacheRoundTripAndAudioIsNotMovie() {
        val article=JSONObject("""{"id":"123","text":"test","page_info":{"type":"article","page_url":"https://m.weibo.cn/ttarticle/p/show?id=1",
            "page_title":"文章标题","content_html":"<p>正文</p>"}}""").asPost()!!
        assertEquals("文章",article.feature?.kind)
        assertEquals(article.feature,TimelineCodec.decode(TimelineCodec.encode(Timeline(listOf(article)))).posts.first().feature)
        val music=JSONObject("""{"id":"123","page_info":{"type":"music","page_title":"歌曲","url":"https://m.weibo.cn/","media_info":{}}}""").asPost()!!
        assertEquals("音乐",music.feature?.kind)
        assertFalse(music.video)
    }
    @Test fun languageAndAudienceAreParsed() {
        assertEquals("zh",likelyLanguage("你好，世界"))
        assertEquals("ja",likelyLanguage("今日は晴れ"))
        assertEquals("ko",likelyLanguage("안녕하세요"))
        assertEquals(1,JSONObject("""{"id":"12","visible":{"type":1}}""").asPost()?.visibleCode)
    }
    @Test fun localGroupsOnlyMatchTheirMembers() {
        val group=Group.local("local-"+java.util.UUID.randomUUID(),"旅行",mapOf("11" to "联系人"))
        val p=JSONObject("""{"id":33,"user":{"id":11},"text":"天气"}""").asPost()!!
        assertTrue(group.accepts(p))
        assertFalse(group.accepts(p.copy(authorId="2")))
        assertEquals(Group.ALL.path("28"),group.path("28"))
        assertFalse(group.members(emptyMap()).accepts(p))
    }
    @Test fun newCommentOrderUsesPageInsteadOfHotCursor() {
        val query=ThreadQuery("99",Section.COMMENT,Cursor(2),true)
        assertEquals("/api/comments/show?id=99&page=2",query.path())
        val page=ThreadPage.parse(JSONObject("""{"data":{"max":5,"data":[{"id":"2","text":"hi","user":{"id":"12"}}]}}"""),query)
        assertEquals(Cursor(3),page.next)
    }
    @Test fun remoteFiltersCannotChangeQueryOrAccount() {
        val query=SearchRequest("a&b",SearchKind.ALL)
        val data=JSONObject("""{"data":{"cards":[],"cardlistInfo":{"filters":[
            {"name":"最近","containerid":"100103type=1&q=topic&sort=time"},
            {"title":"无效","containerid":"100103type=1&q=t&uid=99"},
            {"title":"无效类型","containerid":"100103type=3&q=t&sort=hot"}]}}}""")
        val facet=SearchPage.parse(data,query).facets.single()
        assertEquals("&sort=time",facet.parameters)
        val path=query.copy(refinement=facet).path()
        assertTrue(path.contains("a%2526b"))
        assertTrue(path.contains("sort%3Dtime"))
        assertEquals("100808abc",topicContainer(JSONObject("""{"scheme":"https://m.weibo.cn/p/100808abc"}""")))
        assertEquals("",topicContainer(JSONObject("""{"containerid":"500"}""")))
    }
    @Test fun followersAreOptInAndIsolatedFromCommentCounters() {
        val counts=Unread.parse(JSONObject("""{"data":{"follower":9,"cmt":2}}"""))
        assertEquals(2,counts.filtered(Preferences()).total)
        assertEquals(11,counts.filtered(Preferences().with(Option.FOLLOW_ALERTS,true)).total)
    }
    @Test fun settingsClockAndNavigation() {
        val prefs=Preferences().with("tabs","搜索|搜索|未知").with("quietStart","1320")
            .with(Option.DO_NOT_DISTURB,true).with("sidebar","")
        assertEquals(prefs,Preferences.read(prefs.asJson()))
        assertEquals(listOf("时间线","搜索"),prefs.navigation(true))
        assertTrue(prefs.navigation(false).isEmpty())
        assertTrue(withinHours(1399,1320,480))
        assertTrue(withinHours(0,1320,480))
        assertFalse(withinHours(480,1320,480))
        assertFalse(withinHours(480,480,480))
        assertFalse(withinHours(0,480,800))
        assertTrue(withinHours(480,480,800))
    }
    @Test fun legacySettingsKeepExplicitNavigationChoiceAndRetireStartupRefresh() {
        val restored=Preferences.read("""{"HIDE_NAV":false,"START_REFRESH":true,"mode":"日间"}""")
        assertTrue(Preferences()[Option.HIDE_NAV])
        assertFalse(restored[Option.HIDE_NAV])
        assertEquals("日间",restored.mode)
        assertFalse(JSONObject(restored.asJson()).has("START_REFRESH"))
    }
    @Test fun downloadNeverTreatsPlaylistAsMovie() {
        val hls=Stream("高清","https://a.weibocdn.com/a.m3u8?list=1")
        val normal=Stream("标清","https://a.weibocdn.com/a.mp4?test=x")
        assertEquals(normal.url,downloadStream(listOf(hls,normal),0))
        assertNull(downloadStream(listOf(hls,Stream("错误","file:///abc")),1))
    }
    @Test fun qrReadsPixelsOnly() {
        val msg="https://m.weibo.cn/status/112233"
        val code=QRCodeWriter().encode(msg,BarcodeFormat.QR_CODE,420,420)
        val pixels=IntArray(420*420) { if(code.get(it%420,it/420)) -16777216 else -1 }
        assertEquals(msg,decodeCode(420,420,pixels))
        assertEquals(msg,decodeCode(420,420,IntArray(pixels.size) { pixels[it].inv() }))
        assertNull(decodeCode(420,420,IntArray(420*420)))
    }
    @Test fun cropBoundsAndEighteenPictures() {
        assertEquals(CropBox(250,0,500,500),fitCrop(1000,500,1f,1f,.5f,.5f))
        assertEquals(CropBox(0,250,250,250),fitCrop(1000,500,1f,2f,-2f,4f))
        val ids=(1..18).map { "pic$it" }
        assertEquals(ids.joinToString(","),publishRequest(null,null,"",ids,Audience.PRIVATE,false).fields["picId"])
    }
    @Test fun profileContainersAreValidated() {
        val person=Person.parse(JSONObject("""{"data":{"userInfo":{"id":"51"},"tabsInfo":{"tabs":[
          {"title":"相册","containerid":"photo-42"},{"title":"精选","containerid":"hot_53"},
          {"title":"视频","containerid":"evil&uid=2"}]}}}"""),"51")
        assertEquals(mapOf(ProfileTab.ALBUM to "photo-42",ProfileTab.POPULAR to "hot_53"),person.sections)
        val data=ProfilePage.parse(JSONObject("""{"data":{"cards":[{"pics":[{"url":"https://wx1.sinaimg.cn/a.jpg"}]}]}}"""))
        assertEquals(1,data.images.size)
    }
}
