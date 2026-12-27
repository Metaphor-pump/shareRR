package dev.sharerr

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PreferencesTest {
    private val post=JSONObject("""{"id":1,"text":"外层","source":"<a>手机端</a>","user":{"id":11,"screen_name":"小满"},
        "retweeted_status":{"id":2,"text":"转发的<a>消息</a>","user":{"id":12,"screen_name":"立夏"}}}""").asPost()!!

    @Test fun themeAndDefaults() {
        assertEquals(Preferences(),Preferences.read("bad"))
        val p=Preferences(day="天空蓝",night="夜间蓝",mode="系统",font=18,gap=2,shape="方形")
            .with(Option.ACTIONS,false).with(Option.FAB_LEFT,true)
        assertEquals(p,Preferences.read(p.asJson()))
        assertTrue(Preferences.read("{}")[Option.CARDS])
        assertEquals(23,Preferences.read("""{"font":1024}""").font)
    }
    @Test fun darkExportIsIndependentOfTheReadingThemeAndImageQuality() {
        val old=Preferences.read("""{"mode":"夜间","POSTER_ORIGINAL":true}""")
        assertFalse(old[Option.POSTER_DARK])
        val saved=Preferences.read(old.with(Option.POSTER_DARK,true).asJson())
        assertTrue(saved[Option.POSTER_ORIGINAL])
        assertTrue(saved.copy(mode="日间")[Option.POSTER_DARK])
        assertEquals(old.mode,saved.mode)
        assertFalse(Preferences.read(saved.with(Option.POSTER_DARK,false).asJson())[Option.POSTER_DARK])
    }
    @Test fun ruleScopesAndMarkup() {
        val config=Preferences()
        val word=listOf(Rule(Kind.WORD,"转发的消息"))
        assertTrue(Visibility(config,word).hide(post))
        assertFalse(Visibility(config.with(Option.FILTER_QUOTED,false),word).hide(post))
        assertFalse(Visibility(config.with(Option.FILTER_PROFILES,false),word).hide(post,true))
        assertFalse(Visibility(config.with(Option.FILTER,false),word).hide(post))
        assertTrue(Visibility(config,listOf(Rule(Kind.SOURCE,"手机"))).hide(post))
        assertFalse(Visibility(config,listOf(Rule(Kind.WORD,"外层",false))).hide(post))
        assertTrue(Visibility(config.with(Option.HIDE_REPOSTS,true), emptyList()).hide(post))
    }
    @Test fun exactUserOrId() {
        for (value in listOf("11","12","@小满","立夏"))
            assertTrue(Visibility(Preferences(),listOf(Rule(Kind.USER,value))).hide(post))
        assertFalse(Visibility(Preferences(),listOf(Rule(Kind.USER,"小"))).hide(post))
    }
    @Test fun profileParseAndUidGate() {
        val data=JSONObject("""{"ok":1,"data":{"userInfo":{"id":11,"screen_name":"小满",
            "avatar_hd":"//wx3.sinaimg.cn/a.jpg","followers_count_str":"10万","following":1},
            "tabsInfo":{"tabs":[{"tab_type":"weibo","containerid":"123456"}]}}}""")
        val p=Person.parse(data,"11")
        assertTrue(p.following)
        assertEquals("123456",p.container)
        assertEquals("10万",p.followers)
        assertEquals("https://wx3.sinaimg.cn/a.jpg",p.face)
        assertThrows(RemoteIssue::class.java) { Person.parse(data,"33") }
    }
    @Test fun groupedProfileCardsAndPagination() {
        val data=ProfilePage.parse(JSONObject("""{"ok":1,"data":{"cardlistInfo":{"since_id":"123"},
            "cards":[{"card_group":[{"mblog":{"id":"1"}},{"mblog":{"id":"2"}}]},{"mblog":{"id":1}}]}}"""))
        assertEquals(listOf("1","2"),data.posts.map { it.id })
        assertEquals("/api/container/getIndex?containerid=10760311&since_id=123",profilePath("10760311",2,data.since))
        assertTrue(data.more)
        assertThrows(IllegalArgumentException::class.java) { profilePath("12&bad",3,"") }
        assertFalse(ProfilePage.parse(JSONObject("""{"ok":1,"data":{"cards":[]}}""")).more)
    }
}
