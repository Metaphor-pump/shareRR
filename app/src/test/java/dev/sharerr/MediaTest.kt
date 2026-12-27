package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MediaTest {
    private val server = "https://f.video.weibocdn.com"
    private val intro = """{"pid":"v1","type":"video","url":"//wx1.sinaimg.cn/p.jpg","duration":21,
        "videoSrc":"$server/first.mp4?token=sampleA"}"""
    private val second = """{"pid":"v2","type":"video","url":"//wx2.sinaimg.cn/r.jpg","duration":62,
        "videoSrc":"$server/second.mp4?token=sampleB"}"""
    private val image = """{"pid":"p","url":"//wx2.sinaimg.cn/s.jpg",
        "large":{"url":"//wx2.sinaimg.cn/full.gif","geo":{"width":320,"height":2100}}}"""
    private val summary = """{"type":"video","url_ori":"https://t.cn/one",
        "media_info":{"duration":21.15,"stream_url_hd":"$server/firstHD.mp4"}}"""
    private fun parse(items: String) = JSONObject("""{"id":"789","pics":[$items],"page_info":$summary,
        "mix_media_ids":["https://t.cn/one","https://t.cn/two"]}""").asPost()!!

    @Test fun offscreenPhotosUseTheOverflowTileOrTheOriginalVisibleSource() {
        val first=androidx.compose.ui.geometry.Rect(10f,20f,110f,120f)
        val last=first.translate(200f,200f)
        val preview=Preview(List(12) {"photo$it"},0,frames=mapOf(0 to first,1 to first.translate(0f,-500f)),overflow=last)
        assertEquals(first,preview.target(0,360f,720f))
        assertEquals(last,preview.target(11,360f,720f))
        assertEquals(first,preview.copy(overflow=null).target(1,360f,720f))
        assertNull(preview.copy(index=1,overflow=null).target(11,360f,720f))
    }

    @Test fun hideOnlyRedundantFinalVideoSpan() {
        assertTrue(parse(intro).singleVideo)
        assertFalse(parse("$intro,$second").singleVideo)
        assertFalse(parse("$image,$intro").singleVideo)
        assertFalse(JSONObject("""{"id":"789","pics":[$image]}""").asPost()!!.singleVideo)
        val body="正文 #话题#"
        val label=" 作者的微博视频"
        val text=body+"\n"+label
        val url="https://t.cn/one"
        val start=body.length+1
        assertEquals(body.length,videoSuffixStart(text+" \u200b",start,text.length,url))
        assertEquals(0,videoSuffixStart(label,0,label.length,url))
        assertNull(videoSuffixStart(text+" 后文",start,text.length,url))
        assertNull(videoSuffixStart("网页链接",0,4,url))
        assertNull(videoSuffixStart("微博群",0,3,"https://weibo.com/p/230491123"))
        assertEquals(0,videoSuffixStart("视频",0,2,"https://weibo.com/tv/show/1034:123"))
    }

    @Test fun twoVideosHaveIndependentStreamsAndCovers() {
        val p = parse("$intro,$second")
        assertTrue(p.video)
        assertTrue(p.pics.isEmpty())
        assertFalse(Group.PHOTO.accepts(p))
        assertEquals(listOf(21,62),p.media.map { it.seconds })
        assertEquals("01:02",mediaTime(p.media[1].seconds))
        assertEquals(2,p.media.first().streams.size)
        assertEquals("$server/second.mp4?token=sampleB",p.media.last().streams.single().url)
        assertNotEquals(p.media.first().small,p.media.last().small)
    }

    @Test fun sixVideosNeverUseThePageSummaryForLaterClips() {
        val rows = (1..6).joinToString(",") { """{"pid":"$it","videoSrc":"$server/$it.mp4","duration":$it}""" }
        val media = parse(rows).media
        assertEquals(6,media.size)
        assertEquals("$server/6.mp4",media[5].streams.single().url)
    }

    @Test fun tallBadgeSkipsPhoneScreenshotsAndStartsAtThreeToOne() {
        val screenshot=Attachment("shot","","",width=1200,height=2608)
        assertFalse(screenshot.tall)
        assertFalse(screenshot.copy(height=3599).tall)
        assertTrue(screenshot.copy(height=3600).tall)
        assertTrue(screenshot.copy(height=7200).tall)
        assertFalse(screenshot.copy(width=0).tall)
    }

    @Test fun mixedPhotoNavigationExcludesVideoPosters() {
        val p = parse("$intro,$image,$second")
        assertEquals(listOf(true,false,true),p.media.map { it.video })
        assertTrue(p.media[1].gif && p.media[1].tall)
        assertTrue(Group.PHOTO.accepts(p) && Group.VIDEO.accepts(p))
        assertEquals(listOf("https://wx2.sinaimg.cn/full.gif"),p.fullPics)
        assertEquals(2,p.media.filter { it.video }.size)
    }

    @Test fun noAddressFallbackFromUnrelatedClips() {
        val p = parse("""$intro,{"type":"video","pid":"v2","duration":62}""")
        assertEquals(0,p.media[1].streams.size)
        val q = Movie(p.id,"播放",p.media,1)
        assertNull(q.match(parse(intro),1))
        assertEquals(62,q.match(parse("$second,$intro"),1)!!.seconds)
        assertNull(q.match(parse("$intro,$second").copy(id="777"),1))
    }

    @Test fun cachedVideosPreserveOrderAndResolveByIdOnReload() {
        val p = parse("$intro,$second")
        val raw = TimelineCodec.encode(Timeline(listOf(p)))
        assertFalse(raw.contains("token="))
        val cached = TimelineCodec.decode(raw).posts.single()
        assertTrue(cached.media.all { it.streams.isEmpty() })
        assertEquals(listOf("v1","v2"),cached.media.map { it.key })
        val q = Movie(p.id,"播放",cached.media,1)
        val fresh = parse("$intro,$second".replace("sampleB","renewed"))
        assertTrue(q.match(fresh,1)!!.streams.first().url.endsWith("renewed"))
    }

    @Test fun singleVideoAndNestedMixedList() {
        val p = parse("")
        assertEquals("$server/firstHD.mp4",p.media.single().streams.single().url)
        val nested = JSONObject("""{"id":777,"retweeted_status":{"id":778,"mix_media_info":{"items":[
            {"type":"pic","data":$image},{"type":"video","data":{"media_info":{"playback_list":[
            {"play_info":{"quality_desc":"高清","url":"$server/separate.mp4"}}]}}}]}}}""").asPost()!!
        assertEquals("$server/separate.mp4",nested.repost!!.media[1].streams.single().url)
    }

    @Test fun validateLinksAndStreams() {
        assertEquals("123",statusId("https://m.weibo.cn/status/123?from=x"))
        assertEquals("321",statusId("https://m.weibo.cn/detail/321"))
        assertNull(statusId("https://m.weibo.cn.malicious.invalid/status/321"))
        assertNull(statusId("https://m.weibo.cn/status/1/2"))
        assertEquals("",videoUrl("https://f.video.weibocdn.com.evil.invalid/v"))
        assertEquals("",videoUrl("file:///tmp/local"))
        assertEquals("",videoUrl("https://bad@f.video.weibocdn.com/"))
        assertEquals("https://f.video.weibocdn.com/v.mp4",videoUrl("//f.video.weibocdn.com/v.mp4"))
    }
}
