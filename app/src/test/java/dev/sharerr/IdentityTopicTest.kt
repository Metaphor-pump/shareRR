package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class IdentityTopicTest {
    private val user="""{"id":123,"screen_name":"测试作者","verified":true,"verified_type":0,"verified_type_ext":1,"mbtype":12,"mbrank":4,"svip":1}"""
    private val page="""{"type":"search_topic","page_title":"#城市风景#","content1":"0讨论 0阅读 ","page_url":"https://m.weibo.cn/search?containerid=231522type%3D1%26q%3D%23test%23"}"""
    private val sample="""{"id":666,"user":$user,"page_info":$page,"text":"#城市风景#"}"""

    @Test fun verificationRankAndTopicSurviveCacheIncludingReposts() {
        val post=JSONObject("""{"id":777,"user":$user,"retweeted_status":$sample}""").asPost()!!
        val original=post.repost!!
        assertEquals(Identity(Verification.GOLD,4,true),original.identity)
        assertEquals("话题",original.feature?.kind)
        assertEquals("#城市风景#",original.feature?.title)
        assertEquals("",original.feature?.text)
        assertEquals(post,TimelineCodec.decode(TimelineCodec.encode(Timeline(listOf(post)))).posts.single())
        val cached=JSONObject(TimelineCodec.encode(Timeline(listOf(original))))
        val row=cached.getJSONArray("pages").getJSONArray(0).getJSONObject(0)
        row.remove("identity")
        row.getJSONObject("feature").put("type","网页").put("desc","0讨论 0阅读")
        val old=TimelineCodec.decode(cached.toString()).posts.single()
        assertEquals(Identity.fallback(true),old.identity)
        assertEquals(original.feature,old.feature)
    }

    @Test fun expiredMembershipDoesNotShowACrownOrTurnEveryVGold() {
        val account=JSONObject(user).put("mbtype",2).put("verified_type_ext",0)
        assertEquals(Identity(Verification.YELLOW),account.identity())
        assertEquals(Verification.BLUE,account.put("verified_type",1).identity().mark)
        assertEquals(Verification.GRAY,account.put("verified_type_ext",-1).identity().mark)
        assertEquals(Verification.NONE,account.put("verified",false).identity().mark)
        assertEquals(Identity(Verification.NONE,3,false),account.put("mbtype",3).put("svip",0).put("mbrank",3).identity())
        assertEquals(0,account.put("mbrank",10000).identity().rank)
    }

    @Test fun loyalFanBelongsToCommentAndEachChildHasAnIndependentLevel() {
        fun badge(code:String,prefix:String="0")="""{"name":"loyal_fans","type_and_level":"$code","pic_url":"https://h5.sinaimg.cn/upload/member_${prefix}_bigfan$code.png"}"""
        val reply="""{"id":99,"user":$user,"comment_badge":[${badge("2_3")}]}"""
        val root=JSONObject("""{"id":20,"user":$user,"comment_badge":[{"name":"unrelated"},${badge("3_1")}],"comments":[$reply]}""")
        val entry=root.entry(Section.COMMENT)!!
        assertEquals("钻粉1",entry.fan?.label)
        assertEquals("金粉3",entry.replies.single().fan?.label)
        assertEquals(Identity(Verification.GOLD,4,true),entry.identity)
        val joined=JSONObject("""{"comment_badge":[${badge("2_4","vvip2")}]}""").fanBadge()!!
        assertEquals("金粉4",joined.label)
        assertTrue(joined.withCrown)
        assertNull(JSONObject("""{"id":100,"user":$user}""").entry(Section.CHILD)?.fan)
        assertNull(JSONObject("""{"comment_badge":[${badge("9_9")}]}""").fanBadge())
        val bad=JSONObject("""{"comment_badge":[${badge("1_5").replace("h5.sinaimg.cn","example.org")}]}""").fanBadge()
        assertEquals("",bad?.icon)
        assertEquals("铁粉5",bad?.label)
    }

    @Test fun discussionCountNeverUsesViewsOrAnotherTopicsData() {
        fun header(title:String,desc:String)=JSONObject("""{"data":{"pageInfo":{"title":"$title","desc":"$desc"},"cards":[{"mblog":{"text":"9000新讨论"}}]}}""")
            .topicHeader("#城市风景#")
        assertEquals("2441新讨论",header("城市风景","城市风景 · 2441新讨论"))
        assertEquals("2.8万讨论",header("#城市风景#","140万阅读 2.8万讨论"))
        assertEquals("",header("城市风景","0讨论 520阅读"))
        assertEquals("",header("其他话题","100新讨论"))
        assertEquals("",header("城市风景","3万阅读"))
        val item=JSONObject(sample).put("tag_struct",org.json.JSONArray("""[{"tag_name":"城市风景 · 512新讨论"}]"""))
        assertEquals("512新讨论",item.asPost()?.feature?.text)
        val link=JSONObject(page).put("type","web").put("page_url","https://example.org/topic")
        assertEquals("网页",link.feature()?.kind)
    }
}
