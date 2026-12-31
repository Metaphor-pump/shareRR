package dev.sharerr

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder

class SearchTest {
    private val account=Account("300","测试账号","","test")
    private val author="""{"id":12,"screen_name":"<em>测试</em>用户","verified":true,"following":1}"""
    private val post=JSONObject("""{"id":813,"text":"匹配内容","user":$author}""").asPost()!!
    private val person=FoundUser.parse(JSONObject(author))!!
    private val visibility=Visibility(Preferences(),emptyList())

    @Test fun originalHistoryLimitAndCacheWindow() {
        val terms=(1..10).fold(emptyList<String>()) { history,n-> recentSearches(history,"词$n") }
        assertEquals(8,terms.size)
        assertEquals("词3",terms.last())
        assertEquals(listOf("词5","词10","词9"),recentSearches(terms,"  词5 ").take(3))
        assertEquals(terms,recentSearches(terms,"   "))
        val cached=CachedBoard(listOf(HotBoard(false,listOf(HotWord("测试")))),1000)
        assertTrue(cached.fresh(180999))
        assertFalse(cached.fresh(181000))
        assertFalse(cached.fresh(999))
    }
    @Test fun channelAndCursorEncoding() {
        val url=SearchRequest("春 天+#&page=3",SearchKind.LIVE,SearchCursor(2,"a+b/4&x=3")).path()
        assertEquals(1,Regex("&page=").findAll(url).count())
        assertEquals("100103type=61&q=春 天%2B#%26page=3&t=",URLDecoder.decode(
            url.substringAfter("containerid=").substringBefore('&'),"UTF-8"))
        assertTrue(url.endsWith("&page=2&since_id=a%2Bb%2F4%26x%3D3"))
        assertTrue(SearchRequest("a",SearchKind.POPULAR).path().contains("type%3D60"))
        assertTrue(SearchRequest("a",SearchKind.USERS).path().contains("type%3D3%26"))
        assertEquals("/api/search/suggest?keyword=R%26D",suggestionPath(" R&D "))
        assertThrows(IllegalArgumentException::class.java) {SearchRequest("",SearchKind.ALL)}
    }
    @Test fun nestedCardsAndServerChannelOrder() {
        val item="""{"card_type":9,"mblog":{"idstr":"9123456789123456789","text":"甲","user":$author}}"""
        val json=JSONObject("""{"ok":1,"data":{"cardlistInfo":{"page":2,"cardlist_head_cards":[
            {"channel_list":[{"containerid":"100103type=61&q=x"},{"containerid":"100103type=3&q=x"},
            {"containerid":"https://invalid.test/"},{"containerid":"100103type=999"}]}]},
            "cards":[{"card_type":11,"card_group":[{"card_type":3,"users":[$author]},$item,$item]},
            {"card_type":10,"user":$author}]}}""")
        val all=SearchPage.parse(json,SearchRequest("测试",SearchKind.ALL))
        assertEquals(listOf(SearchKind.LIVE,SearchKind.USERS),all.channels)
        assertEquals(listOf("u-12","p-9123456789123456789"),all.rows.map { it.key })
        assertEquals(SearchCursor(2),all.next)
        val people=SearchPage.parse(json,SearchRequest("测试",SearchKind.USERS))
        assertEquals("测试用户",(people.rows.single() as FoundUser).name)
        assertTrue(people.rows.single() is FoundUser)
        val list=SearchList(SearchKind.ALL)
        list.merge(all,false)
        list.merge(all,true)
        assertEquals(2,list.rows.size)
        assertNull(list.next)
    }
    @Test fun rankingArtSurvivesCacheAndRejectsUntrustedLinks() {
        val board=HotBoard.parse(JSONObject("""{"data":{"cards":[{"card_group":[
            {"card_type":4,"desc":"顶","pic":"//simg.s.weibo.com/img_search_stick%403x.png"},
            {"card_type":4,"desc":"词","pic":"https://wx1.sinaimg.cn/img_search_12.png","icon":"//simg.s.weibo.com/hot.png"},
            {"card_type":4,"desc":"其他","pic":"https://example.org/img_search_13.png","icon":"file:///bad"}
        ]}]}}""")).single()
        assertEquals("https://simg.s.weibo.com/img_search_stick%403x.png",board.words[0].rankImage)
        assertEquals(HotWord("词",rank=12,rankImage="https://wx1.sinaimg.cn/img_search_12.png",
            icon="https://simg.s.weibo.com/hot.png"),board.words[1])
        assertEquals(HotWord("其他",rank=13),board.words[2])
        val items=org.json.JSONArray(board.words.map(HotWord::asJson))
        assertEquals(board,HotBoard.restore(org.json.JSONArray().put(JSONObject().put("items",items))).single())
    }
    @Test fun hotAndRisingDoNotMixWithRecommendations() {
        val result=HotBoard.parse(JSONObject("""{"ok":1,"data":{"cards":[
            {"title":"实时热点","card_group":[{"card_type":4,"pic":"img_search_stick%403x.png","desc":"置顶词"},
            {"card_type":4,"desc":"热词","desc_extr":13512,"pic":"img_search_1.png"},{"card_type":4,"desc":"热词"}]},
            {"title":"实时上升热点","card_group":[{"card_type":4,"desc":"上升词"}]},
            {"card_group":[{"card_type":4,"desc":"其他"}]}]}}"""))
        assertEquals(2,result.size)
        assertTrue(result[0].words.first().pinned)
        assertEquals(HotWord("热词","13512",false,1),result[0].words.last())
        assertTrue(result[1].rising)
        val compact=HotBoard.parse(JSONObject("""{"data":{"cards":[{"card_group":[{"card_type":4,"desc":"微博热搜"},
            {"card_type":17,"group":[{"title_sub":"简版词"}]}]}]}}"""))
        assertEquals("简版词",compact.single().words.single().word)
    }
    @Test fun emptyResponseDiffersFromFailedOrExpiredResponse() {
        val query=SearchRequest("测试",SearchKind.ALL)
        assertTrue(SearchPage.parse(JSONObject("""{"ok":1,"data":{"cards":[]}}"""),query).rows.isEmpty())
        assertTrue(SearchPage.parse(JSONObject("""{"ok":0,"msg":"没有找到相关结果"}"""),query).rows.isEmpty())
        assertThrows(RemoteIssue::class.java) {SearchPage.parse(JSONObject("""{"ok":1,"data":{}}"""),query)}
        val issue=assertThrows(RemoteIssue::class.java) {SearchPage.parse(JSONObject("""{"ok":0,"login":false}"""),query)}
        assertEquals(RemoteIssue.Kind.EXPIRED,issue.kind)
        val hints=SearchHints.parse(JSONObject("""{"data":{"users":[$author,$author],"suggestion":[{"suggestion":"测试"}]}}"""))
        assertEquals("测试",hints.words.single())
        assertEquals("12",hints.users.single().id)
    }
    @Test fun filtersRespectPostTimeRelationshipsAndReaderRules() {
        val now=1000000000000
        val first=FoundPost(post.copy(time=now-2000,likes=1))
        val second=FoundPost(post.copy(time=now-90000000,likes=8,repost=post))
        val rows=listOf(second,person,first)
        assertEquals(listOf(first),SearchFilter(age=SearchAge.DAY).apply(rows,visibility,now))
        assertEquals(listOf(second),SearchFilter(content=ContentChoice.FORWARDED).apply(rows,visibility))
        assertEquals(listOf(first,second),SearchFilter(order=SearchOrder.NEWEST).apply(rows,visibility))
        assertEquals(listOf(second,first),SearchFilter(order=SearchOrder.HOT).apply(rows,visibility))
        assertEquals(listOf(person),SearchFilter(followedOnly=true).apply(listOf(person,person.copy(following=false)),visibility))
        assertTrue(SearchFilter().apply(rows,Visibility(Preferences(),listOf(Rule(Kind.USER,"12")))).isEmpty())
    }

    private open class Fake : SearchApi,SearchStorage {
        var saved=emptyList<String>()
        var hotCalls=0
        override fun history()=saved
        override fun saveHistory(terms: List<String>) { saved=terms }
        override fun cached()=CachedBoard(emptyList(),0)
        override fun cache(value: CachedBoard) {}
        override suspend fun hot(account: Account): List<HotBoard> {
            hotCalls++
            return listOf(HotBoard(false,listOf(HotWord("词条"))))
        }
        override suspend fun suggest(account: Account,term: String)=SearchHints(listOf(term+"推荐"))
        override suspend fun results(account: Account,request: SearchRequest)=SearchPage(emptyList(),null)
        override fun close() {}
    }
    @Test fun oldSearchCannotReplaceNewSearch() {
        val deferred=CompletableDeferred<Unit>()
        val fake=object:Fake() {
            override suspend fun results(account: Account,request: SearchRequest): SearchPage {
                if(request.term=="旧") withContext(NonCancellable) { deferred.await() }
                return SearchPage(listOf(FoundPost(post.copy(html=request.term))),null)
            }
        }
        val model=SearchModel(account,fake,fake,CoroutineScope(Dispatchers.Unconfined),{Preferences()})
        model.submit("旧")
        model.submit("新")
        deferred.complete(Unit)
        assertEquals("新",(model.current.rows.single() as FoundPost).post.html)
        model.select(SearchKind.LIVE)
        model.edit()
        model.submit("新词")
        assertEquals(SearchKind.LIVE,model.selected)
        assertEquals(listOf("新词","新","旧"),model.history)
        assertTrue(model.back())
        assertEquals(SearchMode.EDIT,model.mode)
        assertEquals(1,fake.hotCalls)
        model.close()
    }
    @Test fun historyAndSuggestionsCanBeDisabledAndRankingReturnsToItsOwnPage() {
        val fake=Fake()
        val settings=Preferences().with(Option.SAVE_SEARCH_HISTORY,false).with(Option.SEARCH_HINTS,false)
            .with(Option.HIDE_HOT_SEARCH,true)
        val m=SearchModel(account,fake,fake,CoroutineScope(Dispatchers.Unconfined),{settings})
        m.type("输入")
        assertFalse(m.suggesting)
        assertEquals(0,fake.hotCalls)
        m.type("")
        m.showRanking()
        m.submit("词条")
        assertTrue(fake.saved.isEmpty())
        assertTrue(m.back())
        assertEquals(SearchMode.RANKING,m.mode)
        m.back()
        assertFalse(m.back())
        m.close()
    }
}
