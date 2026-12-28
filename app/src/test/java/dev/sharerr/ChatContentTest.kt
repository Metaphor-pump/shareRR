package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatContentTest {
    private val peer=ChatPeer("42","测试群",group=true)
    private fun parse(fields:String):ChatPage=ChatPage.parse(JSONObject("""{"ok":1,"data":{"msgs":[
        {"id":"123","from_uid":"7",$fields}]}}"""),peer)

    @Test fun sharedPostKeepsCaptionAndResolvesToNativePost() {
        val row=parse(""""content":"看看这个","url_objects":[{"info":{"url_short":"https://t.cn/abc"},
           "status":{"idstr":"1234567890123456789","text":"微博内容","user":{"name":"作者"},
           "thumbnail_pic":"//wx1.sinaimg.cn/small/test.jpg"}}]""").newestFirst.single()
        assertEquals("看看这个",row.body)
        val card=row.shares.single()
        assertEquals("1234567890123456789",(card.target as ReadingTarget.Post).id)
        assertEquals("https://wx1.sinaimg.cn/small/test.jpg",card.cover)
        assertTrue(row.readable.contains("微博内容"))
    }

    @Test fun picturesAndCaptionAreIndependent() {
        val row=parse(""""text":"两张图片","attachment":{"original_image":{"url":"//wx1.sinaimg.cn/large/a"},
            "thumbnail":{"url":"//wx1.sinaimg.cn/small/a"}},"pic_infos":[{"original_pic":"//wx1.sinaimg.cn/large/a"},
            {"original_pic":"//wx1.sinaimg.cn/large/b"},{"original_pic":"https://evil.example/large/c"}]""").newestFirst.single()
        assertEquals("两张图片",row.body)
        assertEquals(listOf("https://wx1.sinaimg.cn/large/a","https://wx1.sinaimg.cn/large/b"),row.pictures.map { it.original })
        assertEquals("https://wx1.sinaimg.cn/small/a",row.photo)
    }

    @Test fun mergeOnlySameGroupMessageAndSender() {
        val page=parse(""""text":"https://t.cn/abc"""")
        fun enrich(gid:Int=42,uid:Int=7,id:Int=123)=page.enriched(JSONObject("""{"gid":$gid,"messages":[{
            "id":$id,"from_uid":$uid,"url_objects":[{"info":{"url_short":"https://t.cn/abc","url_long":"https://example.org/news"},
            "object":{"object":{"display_name":"测试链接"}}},{"info":{"url_long":"javascript:alert(1)"}}]}]}"""),peer)
        assertEquals(page,enrich(uid=8))
        assertEquals(page,enrich(gid=12))
        assertEquals(page,enrich(id=90))
        val row=enrich().newestFirst.single()
        assertEquals("",row.body)
        assertEquals("测试链接",row.shares.single().title)
        assertTrue(row.readable.contains("https://example.org/news"))
    }
}
