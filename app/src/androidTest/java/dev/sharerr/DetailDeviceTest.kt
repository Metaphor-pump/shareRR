package dev.sharerr

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.BackEventCompat
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.asImage
import coil3.imageLoader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DetailDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val automation = inst.uiAutomation
    private val profile = "rr_" + UUID.randomUUID()
    private val account = Account("910001","测试账号","",profile)
    private val author = """{"id":91,"screen_name":"测试作者"}"""
    private val post = JSONObject("""{"id":999,"user":$author,"text":"正文摘要","isLongText":true,
        "comments_count":21,"reposts_count":1,"attitudes_count":0}""").asPost()!!
    private val child = """{"id":90,"user":$author,"text":"选中的回复"}"""
    private val root = """{"id":81,"user":$author,"text":"根评内容","comments":[$child],"total_number":1}"""
    private val api = object : Weibo,DetailApi,ProfileApi,SearchApi {
        override suspend fun hot(account: Account)=listOf(
            HotBoard(false,(1..16).map {
                val label=if(it==10) "测试热词10这是一条需要换行显示的较长热搜标题" else "测试热词$it"
                HotWord(label,"1234",false,it)
            }),
            HotBoard(true,listOf(HotWord("新上榜","10",false,1)))
        )
        override suspend fun suggest(account: Account,term: String)=SearchHints(listOf(term+"联想"))
        override suspend fun results(account: Account,request: SearchRequest): SearchPage {
            val person=FoundUser("91","测试作者","","用户结果简介","321",true,true)
            return when(request.kind) {
                SearchKind.USERS->SearchPage(listOf(person),null)
                else -> if(request.cursor.page==1) SearchPage(listOf(FoundPost(post.copy(
                    html="第一条${request.kind.label}结果"))),SearchCursor(2)) else
                    SearchPage(listOf(FoundPost(post.copy(id="998",html="翻页的内容"))),null)
            }
        }
        override suspend fun check(profile: String) = account.uid
        override suspend fun account(profile: String, uid: String) = account
        override suspend fun groups(profile: String) = emptyList<Group>()
        override suspend fun feed(account: Account,group: Group,before: String?) = Page(listOf(post),null)
        override suspend fun show(account: Account,id: String) = post
        override suspend fun person(account: Account,uid: String)=Person(uid,"测试作者",bio="个人页介绍",count="16")
        override suspend fun profilePosts(account: Account,container: String,page: Int,since: String) =
            ProfilePage(listOf(post.copy(id="15",html="作者动态")),"",false)
        override suspend fun expand(account: Account,post: Post) = post.copy(html="完整正文",longText=false)
        override suspend fun submit(account: Account,action: Submission) = error("此测试禁止提交")
        override fun close() {}
        override suspend fun thread(account: Account,query: ThreadQuery): ThreadPage {
            delay(250)
            val reply = when(query.section) {
                Section.COMMENT -> if (query.cursor.page == 1) {
                    val rest = (2..20).joinToString(",") { """{"id":$it,"user":$author,"text":"评论$it"}""" }
                    """{"data":{"data":[$root,$rest],"max_id":"400","total_number":21}}"""
                } else """{"data":{"data":[{"id":20},{"id":21,"text":"最后一条"}],"max_id":0}}"""
                Section.REPOST -> """{"data":{"data":[{"id":712,"text":"单条转发"}],"max":1}}"""
                Section.LIKE -> """{"data":{"data":[]}}"""
                Section.CHILD -> """{"rootComment":[$root],"data":[$child],"total_number":1,"max_id":0}"""
            }
            return ThreadPage.parse(JSONObject(reply),query)
        }
    }

    private fun find(node: AccessibilityNodeInfo?,label: String,exact: Boolean=false): AccessibilityNodeInfo? {
        if (node == null) return null
        if ((if(exact) node.text?.toString()==label else node.text?.toString()?.contains(label)==true) || node.contentDescription?.toString()==label)
            return node
        for (i in 0 until node.childCount) find(node.getChild(i),label,exact)?.let { return it }
        return null
    }
    private fun bounds(label: String,exact: Boolean=false): Rect {
        repeat(50) {
            if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
            val found = find(automation.rootInActiveWindow,label,exact)
            if (found != null) return Rect().apply { found.getBoundsInScreen(this) }
            SystemClock.sleep(100)
        }
        error("未找到 $label")
    }
    private fun tap(label: String, holdMs: Long = 40L,exact: Boolean=false) {
        val box = bounds(label,exact)
        val t = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,box.exactCenterX(),box.exactCenterY(),0)
            inst.sendPointerSync(event)
            event.recycle()
            SystemClock.sleep(if (action == MotionEvent.ACTION_DOWN) holdMs else 40)
        }
        SystemClock.sleep(320)
    }

    @Test fun groupSelectionReturnsToFollowRowAndRequiresConfirmation() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val local=Group.local("local-"+UUID.randomUUID(),"线下好友")
        store.saveGroup(account.uid,local)
        val writes=mutableListOf<Submission>()
        var read=0
        val mock=object:DetailApi by api,LibraryApi {
            override suspend fun submit(account:Account,action:Submission) { writes+=action }
            override suspend fun library(account:Account,query:LibraryQuery)=
                JSONObject("""{"ok":1,"data":{"users":[$author],"total":1}}""")
            override suspend fun memberships(account:Account,uid:String):JSONObject {
                read++
                val ids=if(writes.isEmpty()) "[]" else """[{"idstr":"314"}]"""
                return JSONObject("""{"ok":1,"data":{"lists":[{"gid":"314","name":"科研小组"}],"listed":{"lists":$ids}}}""")
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            lateinit var follows:LibraryModel
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,api,store,mock,api)
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                bounds("正文摘要")
                scenario.onActivity {
                    home.library(Shelf.FOLLOWS,account.uid,"我的关注")
                    follows=home.current as LibraryModel
                }
                bounds("我的关注")
                SystemClock.sleep(410)
                tap("取消关注",exact=true)
                bounds("确认不再关注 @测试作者？")
                tap("取消",exact=true)
                scenario.onActivity {
                    assertSame(follows,home.current)
                    assertTrue(writes.isEmpty())
                }
                tap("设置分组")
                bounds("科研小组")
                scenario.onActivity {
                    val opened=home.current as GroupDestination
                    assertTrue(opened.origin!!.width>0f)
                    assertEquals("91",opened.person!!.uid)
                }
                tap("科研小组")
                tap("线下好友 · 本机")
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                bounds("放弃未保存的选择")
                tap("取消",exact=true)
                tap("返回",exact=true)
                tap("确认",exact=true)
                bounds("我的关注")
                scenario.onActivity {
                    assertSame(follows,home.current)
                    assertTrue(writes.isEmpty())
                    assertTrue(store.localGroups(account.uid).single().members!!.isEmpty())
                }
                tap("设置分组")
                tap("科研小组")
                tap("线下好友 · 本机")
                scenario.onActivity {
                    assertTrue(writes.isEmpty())
                    assertTrue((home.current as GroupDestination).edit.dirty)
                }
                tap("确定",exact=true)
                bounds("我的关注")
                scenario.onActivity {
                    assertSame(follows,home.current)
                    assertEquals(listOf(membership("91","314",true)),writes)
                    assertTrue(read>=4)
                    assertEquals("测试作者",store.localGroups(account.uid).single().members?.get("91"))
                }
                tap("取消关注",exact=true)
                tap("确认",exact=true)
                bounds("暂无匹配内容")
                scenario.onActivity {
                    assertSame(follows,home.current)
                    assertEquals(2,writes.size)
                    assertEquals(Submission("/api/friendships/destory",mapOf("uid" to "91")),writes.last())
                    assertTrue(follows.rows.isEmpty())
                }
            } finally {
                scenario.onActivity { while(home.current!=null) home.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun managementReturnRefreshesOnlyVerifiedAccountAndCurrentSurface() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        val other=account.copy(uid="902",profile="rr_"+UUID.randomUUID(),name="其他人")
        store.saveAccounts(listOf(account,other),account.uid)
        var verifiedId=account.uid
        var fresh="资料初始值"
        var directory="旧分组"
        var reads=0
        val mock=object:Weibo by api {
            override suspend fun check(profile:String)=verifiedId
            override suspend fun groups(profile:String)=Group.parse(org.json.JSONArray("""[{"gid":"21","name":"$directory"}]"""))
            override fun close() {}
        }
        val people=object:ProfileApi by api {
            override suspend fun person(account:Account,uid:String):Person {
                reads++
                return Person(uid,fresh,count="16")
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,mock,store,api,people)
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                bounds("正文摘要")
                scenario.onActivity {
                    home.showPerson(account.uid,account.name)
                    assertEquals("资料初始值",home.profile!!.person.name)
                    fresh="资料更新后"
                    home.open("u/"+account.uid,"普通页面")
                    home.leaveWeb()
                    assertEquals(1,reads)
                    home.open("users/"+account.uid+"?set=1","编辑资料",WebSync.PROFILE)
                    home.leaveWeb()
                }
                bounds("资料更新后")
                scenario.onActivity {
                    assertEquals(2,reads)
                    assertEquals(fresh,home.profile!!.person.name)
                    assertEquals(account.copy(name=fresh),home.user)
                    assertEquals(listOf(home.user,other),store.accounts())
                    fresh="错误身份不可写入"
                    verifiedId=other.uid
                    home.open("users/"+account.uid+"?set=1","编辑资料",WebSync.PROFILE)
                    home.leaveWeb()
                    assertFalse(home.verified)
                    assertEquals(2,reads)
                    assertEquals("资料更新后",home.user!!.name)
                    assertEquals(other,store.accounts().last())
                    verifiedId=account.uid
                    home.closePost()
                    home.manageGroups()
                    directory="分组已更新"
                    home.open("p/index?containerid=231093_-_selffollowed","微博关注管理",WebSync.GROUPS)
                    home.leaveWeb()
                }
                bounds("分组已更新")
                scenario.onActivity {
                    assertEquals(1,(home.current as GroupDestination).revision)
                    assertEquals(directory,home.groups.single().title)
                    assertEquals(directory,store.groups(account.uid).single().title)
                }
            } finally {
                scenario.onActivity { while(home.current!=null) home.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun delayedWebReturnStaysWithItsOwnerAndOnlyRefreshesManagedLists() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        var pending:CompletableDeferred<String>?=null
        val web=object:Weibo by api {
            override suspend fun check(profile:String)=pending?.await() ?: account.uid
            override fun close() {}
        }
        val queries=mutableListOf<Shelf>()
        val own=post.copy(authorId=account.uid,author=account.name,html="自己的微博",longText=false)
        var body=own
        val reader=object:DetailApi by api,LibraryApi {
            override suspend fun show(account:Account,id:String)=body
            override suspend fun library(account:Account,query:LibraryQuery):JSONObject {
                queries+=query.kind
                return JSONObject("""{"ok":1,"data":{"cards":[],"total":0}}""")
            }
            override suspend fun memberships(account:Account,uid:String)=error("不可读取用户分组")
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            fun waitUntil(condition:()->Boolean) {
                repeat(120) {
                    var ok=false
                    scenario.onActivity { ok=condition() }
                    if(ok) return
                    SystemClock.sleep(50)
                }
                fail("管理页返回超时")
            }
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,web,store,reader,api)
                }
                waitUntil { !home.loading && home.verified }
                scenario.onActivity {
                    home.library(Shelf.FANS,account.uid)
                    home.open("p/index?containerid=231016_-_selffans","微博粉丝管理",WebSync.LIST)
                    home.leaveWeb()
                }
                waitUntil { queries.count {it==Shelf.FANS}==2 && !(home.current as LibraryModel).loading }
                scenario.onActivity {
                    pending=CompletableDeferred()
                    home.open("p/index?containerid=231016_-_selffans","微博粉丝管理",WebSync.LIST)
                    home.leaveWeb()
                    assertTrue(home.loading)
                    home.closePost()
                    home.library(Shelf.SUPER)
                    home.library(Shelf.TOPIC,title="摄影",container="100808aa")
                    pending!!.complete(account.uid)
                    pending=null
                }
                waitUntil { !home.loading && !(home.current as LibraryModel).loading }
                scenario.onActivity {
                    assertEquals(listOf(Shelf.FANS,Shelf.FANS,Shelf.SUPER,Shelf.TOPIC),queries)
                    home.open("p/100808aa","话题主页",WebSync.LIST)
                    home.leaveWeb()
                }
                waitUntil { queries.size==6 && !(home.current as LibraryModel).loading }
                scenario.onActivity {
                    assertEquals(setOf(Shelf.SUPER,Shelf.TOPIC),queries.takeLast(2).toSet())
                    home.closePost()
                    home.closePost()
                    home.showPost(own)
                    body=own.copy(visibleCode=1)
                    home.openFeature("https://weibo.com/detail/999","微博管理",WebSync.POST)
                    home.leaveWeb()
                }
                waitUntil { home.detail?.post?.visibleCode==1 }
            } finally {
                scenario.onActivity { pending?.cancel();while(home.current!=null) home.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test fun inlinePicturesOpenAtTappedLinkAndReturnToDetail() {
        val context=inst.targetContext
        val store=LocalStore(context,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val urls=listOf("https://wx2.sinaimg.cn/large/first.jpg","https://wx1.sinaimg.cn/large/second.jpg")
        fun anchor(url:String) = """<a href="https://weibo.cn/sinaurl?u=${java.net.URLEncoder.encode(url,"UTF-8")}" data-hide=""><span class="url-icon"><img src="icon.png"></span><span class="surl-text">查看图片</span></a>"""
        val sample=post.copy(longText=false,html="多图链接示例<br>${anchor(urls[0])}<br>"+
            "<a href='/n/转发用户'>@转发用户</a><br>#测试话题#<br>${anchor(urls[1])}")
        val detail=object:DetailApi by api {
            override suspend fun show(account:Account,id:String)=sample
        }
        val original=context.imageLoader
        val loader=original.newBuilder().components {
            add(object:coil3.intercept.Interceptor {
                override suspend fun intercept(chain:coil3.intercept.Interceptor.Chain):coil3.request.ImageResult {
                    val i=urls.indexOf(chain.request.data)
                    if(i<0) return chain.proceed()
                    val photo=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
                    photo.eraseColor(if(i==0) android.graphics.Color.GREEN else android.graphics.Color.MAGENTA)
                    return coil3.request.SuccessResult(photo.asImage(),chain.request,coil3.decode.DataSource.MEMORY)
                }
            })
        }.build()
        try {
            coil3.SingletonImageLoader.setUnsafe(loader)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var home:HomeModel
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,api,store,detail,api)
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                bounds("正文摘要")
                scenario.onActivity { home.showPost(sample) }
                bounds("多图链接示例")
                SystemClock.sleep(650)
                val body=bounds("多图链接示例")
                val shot=automation.takeScreenshot()
                val pixels=shot.copy(Bitmap.Config.ARGB_8888,false)
                try {
                    // All four link lines should be teal. An underline would form
                    // a continuous colored row much wider than a single glyph.
                    val row=IntArray(body.width())
                    for(n in 1..4) {
                        var longest=0
                        for(y in body.top+body.height()*n/5 until body.top+body.height()*(n+1)/5) {
                            pixels.getPixels(row,0,row.size,body.left,y,row.size,1)
                            var run=0
                            for(c in row) {
                                run=if(android.graphics.Color.green(c)>android.graphics.Color.red(c)+50) run+1 else 0
                                longest=maxOf(longest,run)
                            }
                        }
                        assertTrue("链接行 $n 无颜色或出现下划线，连续 $longest 像素",longest in 1 until body.height()/5)
                    }
                } finally { pixels.recycle();shot.recycle() }
                for(i in listOf(1,0)) {
                    val text=bounds("多图链接示例")
                    val x=text.left+32*context.resources.displayMetrics.density
                    val y=text.top+text.height()*(if(i==0) 1.5f else 4.5f)/5
                    val now=SystemClock.uptimeMillis()
                    for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                        val e=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x,y,0)
                        inst.sendPointerSync(e)
                        e.recycle()
                        SystemClock.sleep(48)
                    }
                    bounds("${i+1}/2",exact=true)
                    scenario.onActivity {
                        val preview=requireNotNull(home.linkedPhotos)
                        assertEquals(urls,preview.photos)
                        assertEquals(i,preview.index)
                        assertTrue(preview.frames.getValue(i).contains(androidx.compose.ui.geometry.Offset(x,y)))
                    }
                    inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    assertEquals(body,bounds("多图链接示例"))
                    scenario.onActivity {
                        assertNull(home.linkedPhotos)
                        assertEquals(sample.id,home.detail?.post?.id)
                    }
                }
                scenario.onActivity { home.closePost() }
            }
        } finally {
            coil3.SingletonImageLoader.setUnsafe(original)
            loader.shutdown()
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun placeTagReplacesOnlyTheTrailingLinkAndOpensLocalPosts() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val tag="湖畔公园 · 武汉"
        val location="<a href='https://weibo.com/p/100101B01234'><span><img src='https://example.invalid/poi'></span>武汉·湖畔公园</a>"
        val sample=JSONObject("""{"id":999,"user":$author,"text":"傍晚随拍 <a href='/k/风景'>#风景#</a> $location",
            "page_info":{"type":"place","page_title":"武汉·湖畔公园","page_url":"https://m.weibo.cn/p/100101B01234",
                "content1":"湖畔路","content2":"3人来过 9条微博 8张图片"}}""").asPost()!!
        fun display(html:String):String {
            val rich=decodedText(html)
            return postBody(rich,
                rich.getSpans(0,rich.length,android.text.style.URLSpan::class.java),true,sample.place)
        }
        val video="<a href='https://t.cn/abc'>作者的微博视频</a>"
        assertEquals("文字",display("文字 $video $location"))
        assertEquals("文字",display("文字 $location $video"))
        assertEquals("文字 武汉·湖畔公园",display("文字 武汉·湖畔公园"))
        assertTrue(display("$location 后面还有内容").contains("武汉·湖畔公园"))
        val longPlace=PostPlace("武汉·"+"城市自然保护区".repeat(7),"100101B123")
        val second=sample.copy(id="9999",html="另一处地点",place=longPlace)
        val feed=object:Weibo by api {
            override suspend fun feed(account:Account,group:Group,before:String?)=Page(listOf(sample,second),null)
        }
        var requests=0
        val mock=object:DetailApi by api,LibraryApi {
            override suspend fun show(account:Account,id:String)=sample
            override suspend fun memberships(account:Account,uid:String)=error("unexpected request")
            override suspend fun library(account:Account,query:LibraryQuery):JSONObject {
                requests++
                assertEquals(Shelf.PLACE,query.kind)
                assertEquals("100101B01234",query.place?.container)
                assertNull(query.coords)
                return JSONObject("""{"ok":1,"data":{"cards":[{"mblog":{"id":819,"text":"公园的其他微博","user":$author}}],"total":1}}""")
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,feed,store,mock,api)
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                val short=bounds(tag)
                val long=bounds(longPlace.label)
                assertEquals(short.height(),long.height())
                assertTrue(long.right<=inst.targetContext.resources.displayMetrics.widthPixels)
                bounds("傍晚随拍 #风景#",exact=true)
                tap("傍晚随拍")
                bounds("微博正文")
                SystemClock.sleep(450)
                val pill=bounds(tag)
                if(InstrumentationRegistry.getArguments().getString("renderPlaces")=="true") {
                    val shot=automation.takeScreenshot()
                    try {
                        File(inst.targetContext.cacheDir,"place-tag.png").outputStream().use {
                            shot.compress(Bitmap.CompressFormat.PNG,100,it)
                        }
                    } finally { shot.recycle() }
                }
                val body=bounds("傍晚随拍 #风景#",exact=true)
                assertTrue(pill.top>=body.bottom)
                assertTrue(pill.height()<=26*inst.targetContext.resources.displayMetrics.density)
                assertNull(find(automation.rootInActiveWindow,"武汉·湖畔公园"))
                assertNull(find(automation.rootInActiveWindow,"湖畔路"))
                assertEquals(0,requests)
                tap(tag)
                bounds("公园的其他微博")
                bounds("此地微博")
                bounds("地图",exact=true)
                bounds("微博地点页")
                scenario.onActivity { assertNull(home.page) }
                tap("返回")
                bounds("微博正文")
                SystemClock.sleep(420)
                assertEquals(pill,bounds(tag))
                assertEquals(1,requests)
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun topicPillAndBadgesMatchTheSelectedPostAndBackGoesStraightToIt() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val owner="""{"id":91,"screen_name":"城市摄影记录者","verified":true,"verified_type":0,"verified_type_ext":1,"svip":1,"mbtype":12,"mbrank":4}"""
        val card="""{"type":"search_topic","page_title":"#城市风景#","content1":"0讨论 0阅读 ","page_url":"https://m.weibo.cn/search?containerid=231522type%3D1"}"""
        val html="一组城市照片<br><a href='/search?q=first'>#城市风景#</a><a href='/search?q=second'>#热点聚焦#</a>"
        val sample=JSONObject("""{"id":999,"user":$owner,"source":"微博网页版","page_info":$card,"text":"$html","comments_count":3}""").asPost()!!
        val data=JSONObject("""{"data":{"data":[
            {"id":31,"user":{"id":80,"screen_name":"普通读者"},"text":"没有徽章"},
            {"id":32,"user":{"id":81,"screen_name":"小星"},"comment_badge":[{"name":"loyal_fans","type_and_level":"3_1"}],"text":"这是第一张照片"},
            {"id":33,"user":{"id":82,"screen_name":"一个很长很长很长很长很长的昵称测试看看能否保留图标"},"comment_badge":[{"name":"loyal_fans","type_and_level":"2_3"}],"text":"这是第二张照片"}
        ],"max_id":0,"total_number":3}}""")
        var lookups=0
        val mock=object:DetailApi by api,LibraryApi {
            override suspend fun show(account:Account,id:String)=sample
            override suspend fun thread(account:Account,query:ThreadQuery)=ThreadPage.parse(data,query)
            override suspend fun memberships(account:Account,uid:String)=error("unexpected request")
            override suspend fun library(account:Account,query:LibraryQuery):JSONObject {
                assertEquals(Shelf.TOPIC,query.kind)
                assertEquals("#城市风景#",query.title)
                lookups++
                return JSONObject("""{"data":{"pageInfo":{"title":"城市风景","desc":"2441新讨论"}}}""")
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,api,store,mock,api)
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                tap("正文摘要")
                bounds("2441新讨论")
                SystemClock.sleep(600)
                val body=bounds("一组城市照片")
                val pill=bounds("2441新讨论")
                val density=inst.targetContext.resources.displayMetrics.density
                assertTrue(pill.height()<32*density)
                val mark=bounds("金V")
                val vip=bounds("超级会员4级")
                assertTrue(vip.left>=mark.right)
                assertTrue(kotlin.math.abs(mark.centerY()-vip.centerY())<=2)
                assertEquals(34f,bounds("钻粉1").width()/density,1f)
                assertEquals(34f,bounds("金粉3").width()/density,1f)
                scenario.onActivity {
                    home.settings.change(home.settings.config.copy(mode="日间",day="淡雅紫"))
                }
                SystemClock.sleep(400)
                assertEquals(pill,bounds("2441新讨论"))
                assertEquals(vip,bounds("超级会员4级"))
                scenario.onActivity {
                    home.settings.change(home.settings.config.with(Option.BADGES,false))
                }
                SystemClock.sleep(400)
                if(android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
                for(name in listOf("超级会员4级","金V","钻粉1","金粉3")) assertNull(find(automation.rootInActiveWindow,name))
                assertEquals(pill,bounds("2441新讨论"))
                fun results(name:String) {
                    bounds("第一条综合结果")
                    SystemClock.sleep(450)
                    scenario.onActivity {
                        val search=home.current as SearchModel
                        assertEquals("#$name#",search.keyword)
                        assertEquals(SearchKind.ALL,search.selected)
                        assertNull(home.page)
                    }
                }
                tap("2441新讨论")
                results("城市风景")
                tap("返回")
                assertEquals(pill,bounds("2441新讨论"))
                SystemClock.sleep(300)
                val now=SystemClock.uptimeMillis()
                for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                    val e=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,body.left+111*density,body.top+body.height()*.75f,0)
                    inst.sendPointerSync(e)
                    e.recycle()
                    SystemClock.sleep(48)
                }
                results("热点聚焦")
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                assertEquals(body,bounds("一组城市照片"))
                scenario.onActivity {
                    assertEquals(sample.id,home.detail?.post?.id)
                    assertEquals(1,lookups)
                }
            } finally {
                scenario.onActivity { home.closePost() }
                SearchStore(inst.targetContext,store.namespace,account.uid).clear()
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun longImageMenuSelectionAndAnimatedBack() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            fun checkPaper(dark:Boolean) {
                bounds(if(dark) "切换为浅色长图" else "切换为深色长图")
                // Semantics precede the 350 ms reveal of the preview corners.
                SystemClock.sleep(450)
                val image=bounds("微博长图")
                val shot=automation.takeScreenshot()
                val pixels=shot.copy(Bitmap.Config.ARGB_8888,false)
                try {
                    assertEquals(if(dark) 0xff212121.toInt() else android.graphics.Color.WHITE,
                        pixels.getPixel(image.left+image.width()/50,image.top+12))
                } finally { pixels.recycle();shot.recycle() }
                scenario.onActivity {
                    assertEquals(dark,PreferenceStore(it,store.namespace+"-reader").config[Option.POSTER_DARK])
                    assertEquals("夜间",model.settings.config.mode)
                }
            }
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                tap("正文摘要")
                bounds("完整正文")
                tap("更多",exact=true)
                tap("生成长图")
                bounds("深色模式")
                tap("不包括评论")
                bounds("长图预览")
                val plainHeight=bounds("微博长图").height()
                checkPaper(false)
                bounds("保存图片")
                bounds("分享图片")
                tap("重新生成")
                tap("深色模式")
                tap("包括评论",exact=true)
                bounds("选择评论")
                tap("根评内容")
                tap("生成 (1)")
                bounds("长图预览")
                val selectedHeight=bounds("微博长图").height()
                assertTrue(selectedHeight>plainHeight)
                checkPaper(true)
                tap("切换为浅色长图")
                checkPaper(false)
                assertEquals(selectedHeight,bounds("微博长图").height())
                tap("切换为深色长图")
                checkPaper(true)
                assertEquals(selectedHeight,bounds("微博长图").height())
                tap("返回")
                bounds("完整正文")
                tap("选中的回复")
                bounds("查看原微博")
                // A second back event while exiting must not pop the page underneath.
                scenario.onActivity { activity ->
                    activity.onBackPressedDispatcher.onBackPressed()
                    activity.onBackPressedDispatcher.onBackPressed()
                    assertNotNull(model.detail?.floor)
                }
                bounds("微博正文")
                scenario.onActivity {
                    assertNull(model.detail?.floor)
                    it.onBackPressedDispatcher.onBackPressed()
                    assertNotNull(model.detail)
                }
                bounds("正文摘要")
                scenario.onActivity { assertNull(model.detail) }
                tap("正文摘要")
                bounds("完整正文")
                tap("返回")
                bounds("正文摘要")
            } finally {
                scenario.onActivity { model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun videoEdgeDragCancelsAndCompletesWithoutScrubbingAndInboxReturns() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val source=post.copy(video=true,media=listOf(Attachment("movie","","",true)))
        val timeline=object:Weibo by api {
            override suspend fun feed(account: Account,group: Group,before: String?)=Page(listOf(source),null)
        }
        val message=object:MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=InboxPage(emptyList(),false)
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=ChatPage("",emptyList())
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("禁止发送")
            override fun close() {}
        }
        val metrics=inst.targetContext.resources.displayMetrics
        fun slide(dx:Float) {
            val t=SystemClock.uptimeMillis()
            fun finger(action:Int,amount:Float) {
                val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,
                    metrics.density*16+metrics.widthPixels*amount,metrics.heightPixels*.42f,0)
                inst.sendPointerSync(e)
                e.recycle()
                SystemClock.sleep(15)
            }
            finger(MotionEvent.ACTION_DOWN,0f)
            for(i in 1..10) finger(MotionEvent.ACTION_MOVE,dx*i/10)
            SystemClock.sleep(180)
            finger(MotionEvent.ACTION_UP,dx)
            SystemClock.sleep(550)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,timeline,store,api,api,message)
                    activity.setContent {ReaderTheme(model.settings) {ShareApp(model)}}
                }
                tap("播放视频 1/1")
                SystemClock.sleep(1400)
                // A fresh AVD shows the OS immersive-mode tutorial above the first full-screen app.
                val root=automation.rootInActiveWindow
                if(root?.packageName=="com.android.systemui" && find(root,"Viewing full screen")!=null) {
                    find(root,"Got it",true)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    SystemClock.sleep(500)
                }
                bounds("视频选项")
                fun vertical(left:Boolean) {
                    val start=SystemClock.uptimeMillis()
                    fun send(action:Int,f:Float) {
                        val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                            metrics.widthPixels*(if(left) .22f else .78f),metrics.heightPixels*(.58f-.23f*f),0)
                        inst.sendPointerSync(e)
                        e.recycle()
                        SystemClock.sleep(18)
                    }
                    send(MotionEvent.ACTION_DOWN,0f)
                    try {
                        for(i in 1..10) send(MotionEvent.ACTION_MOVE,i/10f)
                        bounds(if(left) "亮度 " else "音量 ")
                    } finally { send(MotionEvent.ACTION_UP,1f) }
                }
                var originalBrightness=0f
                scenario.onActivity {originalBrightness=it.window.attributes.screenBrightness}
                vertical(true)
                vertical(false)
                slide(.11f)
                scenario.onActivity {assertNotNull(model.movie)}
                tap("视频选项")
                bounds("下载当前视频")
                bounds("开启评论弹幕")
                bounds("浮窗播放")
                bounds("系统投屏")
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                SystemClock.sleep(400)
                slide(.65f)
                scenario.onActivity {
                    assertNull(model.movie)
                    assertEquals(originalBrightness,it.window.attributes.screenBrightness,.001f)
                }
                tap("消息",exact=true)
                bounds("收到的评论")
                slide(.11f)
                scenario.onActivity {assertEquals("消息",model.homeTab)}
                slide(.65f)
                scenario.onActivity {assertEquals("时间线",model.homeTab)}
                bounds("正文摘要")
            } finally {store.discard(account);store.saveAccounts(emptyList(),"")}
        }
    }
    @Test fun detailSwipeCancelsThenCompletes() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                tap("正文摘要")
                bounds("完整正文")
                SystemClock.sleep(450)
                val title=bounds("微博正文")
                val metrics=inst.targetContext.resources.displayMetrics
                val action=bounds("转发微博")
                val point=metrics.widthPixels*3/5
                var edgeColor:Int?=null
                // Measure the moving lower clip edge. The title keeps its layout
                // position because the entire return path is a draw transform.
                fun bottom(): Int {
                    val shot=automation.takeScreenshot()
                    val frame=shot.copy(Bitmap.Config.ARGB_8888,false)
                    try {
                        if(edgeColor==null) edgeColor=frame.getPixel(point,action.centerY())
                        return (action.bottom-1 downTo frame.height/3).first { frame.getPixel(point,it)==edgeColor }
                    } finally {
                        frame.recycle()
                        shot.recycle()
                    }
                }
                val full=bottom()
                var end=0f
                scenario.onActivity { end=requireNotNull(model.detail?.origin).visible.bottom }
                fun swipe(vararg stops: Float) {
                    val t=SystemClock.uptimeMillis()
                    fun send(action: Int,f: Float) {
                        val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,
                            (.12f+f)*metrics.widthPixels,metrics.heightPixels*.55f,0)
                        inst.sendPointerSync(e)
                        e.recycle()
                        SystemClock.sleep(16)
                    }
                    send(MotionEvent.ACTION_DOWN,0f)
                    var previous=0f
                    try {
                        for(stop in stops) {
                            for(i in 1..12) send(MotionEvent.ACTION_MOVE,previous+(stop-previous)*i/12)
                            previous=stop
                            SystemClock.sleep(160)
                            val actual=(full-bottom())/(full-end)
                            assertEquals("edge at held drag $stop",stop,actual,.07f)
                            scenario.onActivity { assertNotNull(model.detail) }
                        }
                    } finally { send(MotionEvent.ACTION_UP,previous) }
                    SystemClock.sleep(450)
                }
                swipe(.13f)
                assertEquals(title,bounds("微博正文"))
                assertEquals(full,bottom())
                swipe(.6f,.13f)
                assertEquals(full,bottom())
                // System edge navigation is delivered separately from in-page drags.
                fun edge(fraction: Float) = BackEventCompat(0f,0f,fraction,BackEventCompat.EDGE_LEFT)
                scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackStarted(edge(0f)) }
                SystemClock.sleep(100)
                scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackProgressed(edge(.52f)) }
                SystemClock.sleep(300)
                assertEquals(.52f,(full-bottom())/(full-end),.05f)
                scenario.onActivity { it.onBackPressedDispatcher.dispatchOnBackCancelled() }
                SystemClock.sleep(400)
                assertEquals(full,bottom())
                swipe(.62f)
                bounds("正文摘要")
                scenario.onActivity { assertNull(model.detail) }
            } finally {
                scenario.onActivity { model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun shortDragDoesNotRefreshBut135DpRefreshesOnceAndCapturesCard() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        // Overlap with the previous page so LazyColumn can still find the old top key.
        val old=(1..12).map { post.copy(id=(999-it).toString(),html="旧内容第${it}条") }
        var calls=0
        val traffic=object: Weibo by api {
            override suspend fun feed(account: Account,group: Group,before: String?): Page {
                calls++
                if(calls==1) return Page(old,null)
                delay(250)
                return Page(listOf(post)+old.take(2),null)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,traffic,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                val top=bounds("旧内容第1条").top
                fun pull(dp: Int) {
                    val screen=inst.targetContext.resources.displayMetrics
                    val t=SystemClock.uptimeMillis()
                    fun send(action: Int,f: Float) {
                        val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,screen.widthPixels*.48f,
                            screen.heightPixels*.36f+dp*screen.density*f,0)
                        inst.sendPointerSync(e)
                        e.recycle()
                        SystemClock.sleep(16)
                    }
                    send(MotionEvent.ACTION_DOWN,0f)
                    for(i in 1..16) send(MotionEvent.ACTION_MOVE,i/16f)
                    send(MotionEvent.ACTION_UP,1f)
                    SystemClock.sleep(720)
                }
                pull(60)
                scenario.onActivity { assertEquals(1,calls) }
                pull(135)
                scenario.onActivity { assertEquals(2,calls) }
                val body=bounds("正文摘要")
                assertEquals(top.toFloat(),body.top.toFloat(),2f)
                tap("正文摘要")
                bounds("完整正文")
                scenario.onActivity {
                    val source=requireNotNull(model.detail?.origin)
                    assertTrue(source.visible.contains(androidx.compose.ui.geometry.Offset(body.exactCenterX(),body.exactCenterY())))
                }
            } finally {
                scenario.onActivity { model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun doubleTapTitleRefreshesFromScrolledPositionAcrossDetachedPages() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val old=(1..24).map { post.copy(id=it.toString(),html="原微博第${it}条") }
        store.save(profile,Timeline(old,end=true),Group.ALL)
        store.anchor(account.uid,Group.ALL,Anchor("15",0))
        var calls=0
        val traffic=object: Weibo by api {
            override suspend fun feed(account:Account,group:Group,before:String?):Page {
                calls++
                return Page(old.map { it.copy(id="9"+it.id,html="最新微博第${it.id}条") },null)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,traffic,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                val top=bounds("原微博第15条").top
                val title=bounds("全部微博")
                tapAt(title.exactCenterX(),title.exactCenterY(),2)
                bounds("最新微博第1条")
                automation.waitForIdle(150,3000)
                assertEquals(top.toFloat(),bounds("最新微博第1条").top.toFloat(),2f)
                scenario.onActivity {
                    assertEquals(1,calls)
                    assertEquals("91",model.timeline.posts.first().id)
                    assertEquals(old.size,model.timeline.posts.size)
                }
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun clippedCardUsesVisiblePartAndRestoresItsOffset() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val density=inst.targetContext.resources.displayMetrics.density
        val cached=(1..25).map { post.copy(id=it.toString(),html="滚动位置第${it}条") }
        store.save(profile,Timeline(cached,end=true),Group.ALL)
        store.anchor(account.uid,Group.ALL,Anchor("11",(62*density).toInt()))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                val tapped=bounds("滚动位置第11条")
                val toolbar=bounds("全部微博")
                tap("滚动位置第11条")
                bounds("微博正文")
                scenario.onActivity {
                    val source=requireNotNull(model.detail?.origin)
                    assertTrue(source.visible.top>=toolbar.bottom)
                    assertTrue(source.visible.top-source.bounds.top>35*density)
                    assertTrue(source.visible.top<=tapped.top+1)
                }
                tap("返回")
                assertEquals(tapped,bounds("滚动位置第11条"))
            } finally {
                scenario.onActivity { model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun cardReturnsThroughTheSamePixelsInReverse() {
        val site=CardSite("source")
        val updated=mutableStateOf(false)
        val viewport=MotionSite()
        val motion=DetailMotion(false)
        val origin=mutableStateOf<CardOrigin?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val layer=if(motion.moving) rememberGraphicsLayer() else null
                    val flight=remember(origin.value,layer) { origin.value?.let { CardFlight(it,motion,layer) } }
                    CompositionLocalProvider(LocalCardFlight provides flight) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            if(updated.value) {
                                val replacement=remember { CardSite("source") }
                                Box(Modifier.align(Alignment.CenterStart).size(160.dp).cardSource(replacement).background(Color.Green))
                            } else {
                                Box(Modifier.align(Alignment.Center).size(160.dp).cardSource(site).background(Color.Red))
                            }
                            if(flight!=null) Box(Modifier.fillMaxSize().track(viewport)
                                .transformCard(flight,viewport,Color.Blue).background(Color.Blue))
                        }
                    }
                }
            }
            inst.waitForIdleSync()
            SystemClock.sleep(450)
            scenario.onActivity { origin.value=requireNotNull(site.origin()) }
            fun sample(open: Float): List<Int> {
                scenario.onActivity { motion.seek(open) }
                SystemClock.sleep(280)
                val snapshot=automation.takeScreenshot()
                val bitmap=snapshot.copy(Bitmap.Config.ARGB_8888,false)
                return try {
                    listOf(.08f,.23f,.5f,.92f).map { bitmap.getPixel((bitmap.width*it).toInt(),bitmap.height/2) }
                } finally {
                    bitmap.recycle()
                    snapshot.recycle()
                }
            }
            val black=android.graphics.Color.BLACK
            val red=android.graphics.Color.RED
            val blue=android.graphics.Color.BLUE
            assertEquals(listOf(black,black,red,black),sample(0f))
            val middle=sample(.45f)
            assertEquals(black,middle.first())
            // The expanded card now draws its recorded pixels beyond the old left edge.
            assertTrue(android.graphics.Color.red(middle[1])>0 && android.graphics.Color.blue(middle[1])>0)
            assertEquals(List(4){blue},sample(1f))
            assertEquals(middle,sample(.45f))
            assertEquals(listOf(black,black,red,black),sample(0f))
            // Recreate the source at a new location with fresh content while reading.
            sample(1f)
            scenario.onActivity { updated.value=true }
            val changed=sample(.45f)
            assertTrue(android.graphics.Color.green(changed.first())>0 && android.graphics.Color.blue(changed.first())>0)
            assertEquals(android.graphics.Color.GREEN,sample(0f).first())
        }
    }

    private fun dragHome(dx:Float,during:()->Unit={}) {
        val metrics=inst.targetContext.resources.displayMetrics
        val start=SystemClock.uptimeMillis()
        fun event(action:Int,i:Int) {
            val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                metrics.widthPixels*(.5f-dx/2+dx*i/14),metrics.heightPixels*.38f,0)
            inst.sendPointerSync(e)
            e.recycle()
            SystemClock.sleep(16)
        }
        event(MotionEvent.ACTION_DOWN,0)
        for(i in 1..14) event(MotionEvent.ACTION_MOVE,i)
        SystemClock.sleep(180)
        during()
        event(MotionEvent.ACTION_UP,14)
        SystemClock.sleep(650)
    }

    @Test fun drawerLinksSettingsAndTheirChildrenSlideAsWholePages() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val width=inst.targetContext.resources.displayMetrics.widthPixels
        fun checkSlide() {
            SystemClock.sleep(350)
            val before=bounds("返回",true)
            dragHome(.17f) {
                val moving=bounds("返回",true)
                assertEquals(before.width(),moving.width())
                assertEquals(before.centerY(),moving.centerY())
                assertTrue("Back arrow must translate horizontally: $before -> $moving",
                    (moving.centerX()-before.centerX()) in (width*.09f).toInt()..(width*.20f).toInt())
            }
            assertEquals(before,bounds("返回",true))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    val model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                tap("打开侧栏")
                tap("草稿箱",exact=true)
                bounds("暂无草稿")
                checkSlide()
                tap("返回")
                tap("设置",exact=true)
                bounds("外观与布局")
                checkSlide()
                tap("首页与导航")
                bounds("悬浮按钮位置")
                checkSlide()
                tap("底栏项目及排序")
                checkSlide()
                tap("返回")
                bounds("悬浮按钮位置")
                tap("返回")
                bounds("外观与布局")
                tap("返回")
                bounds("夜间模式")
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun customHomePagesSwipeWithoutOpeningAnOverlayOrFetchingNeighbours() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val calls=mutableListOf<String>()
        val web=object:Weibo by api,SearchApi by api {
            override suspend fun hot(account: Account):List<HotBoard> {
                calls+="热搜"
                return api.hot(account)
            }
            override fun close() {}
        }
        val lists=object:DetailApi by api,LibraryApi {
            override suspend fun library(account:Account,query:LibraryQuery):JSONObject {
                calls+=query.kind.label
                return JSONObject("""{"ok":1,"data":{"cards":[{"mblog":{"id":999,"text":"内容来自${query.kind.label}","user":$author}}],"maxPage":1}}""")
            }
            override suspend fun memberships(account:Account,uid:String)=error("不涉及关系操作")
        }
        val people=object:ProfileApi by api {
            override suspend fun person(account:Account,uid:String):Person {
                calls+="我的主页"
                return api.person(account,uid)
            }
        }
        val metrics=inst.targetContext.resources.displayMetrics
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            fun selected(title:String) {
                scenario.onActivity {
                    assertEquals(title,home.homeTab)
                    assertNull(home.overlay)
                    assertNull(home.editor)
                }
            }
            fun configure(order:String) {
                scenario.onActivity { home.settings.change(home.settings.config.with("tabs",order)) }
                SystemClock.sleep(450)
            }
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,web,store,lists,people)
                    activity.setContent {ReaderTheme(home.settings) { ShareApp(home) }}
                }
                bounds("正文摘要")
                val t=bounds("时间线",true)
                val messages=bounds("消息",true)
                val search=bounds("搜索",true)
                assertTrue(t.centerX()<messages.centerX() && messages.centerX()<search.centerX())
                assertEquals(t.centerY(),search.centerY())
                assertTrue(calls.isEmpty())
                tap("搜索",exact=true)
                bounds("搜索用户和微博")
                bounds("测试热词1")
                selected("搜索")
                scenario.onActivity { assertEquals(listOf("热搜"),calls) }
                val header=bounds("搜索用户和微博")
                dragHome(.16f) {
                    assertTrue(bounds("搜索用户和微博").centerX()>header.centerX()+metrics.widthPixels*.07f)
                    assertEquals(t,bounds("时间线",true))
                }
                selected("搜索")
                tap("时间线",exact=true)
                selected("时间线")
                configure("时间线|发微博|收藏|热门微博|草稿箱")
                dragHome(-.18f)
                selected("时间线")
                scenario.onActivity { assertEquals(listOf("热搜"),calls) }
                dragHome(-.68f)
                bounds("内容来自我收藏的微博")
                selected("收藏")
                tap("内容来自我收藏的微博")
                bounds("微博正文")
                tap("返回")
                bounds("内容来自我收藏的微博")
                selected("收藏")
                dragHome(-.68f)
                bounds("内容来自热门微博")
                selected("热门微博")
                dragHome(-.68f)
                bounds("暂无草稿")
                selected("草稿箱")
                tap("收藏",exact=true)
                bounds("内容来自我收藏的微博")
                selected("收藏")
                scenario.onActivity { assertEquals(listOf("热搜","我收藏的微博","热门微博"),calls) }
                configure("时间线|特别关注|浏览历史|扫一扫|我的微博")
                selected("时间线")
                dragHome(-.68f)
                bounds("仅显示关注流")
                selected("特别关注")
                dragHome(-.68f)
                bounds("清空记录")
                selected("浏览历史")
                dragHome(-.68f)
                bounds("开启相机",true)
                selected("扫一扫")
                scenario.onActivity { assertFalse("我的主页" in calls) }
                dragHome(-.68f)
                bounds("个人页介绍")
                selected("我的微博")
                tap("返回")
                bounds("正文摘要")
                selected("时间线")
                scenario.onActivity { assertEquals(1,calls.count {it=="我的主页"}) }
            } finally {
                scenario.onActivity { home.keepTabs(emptyList()) }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
                SearchStore(inst.targetContext,store.namespace,account.uid).clear()
                home.history.clear(account.uid)
                inst.targetContext.getSharedPreferences(store.namespace+"-reader",android.content.Context.MODE_PRIVATE).edit().clear().apply()
            }
        }
    }

    @Test fun offlineHomeRestoresGroupSlidesControlsAndPagesWithoutLosingPosition() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        val group=Group.parse(org.json.JSONArray("""[{"gid":67,"name":"收藏的作者"}]""")).single()
        val saved=Anchor("17",47)
        store.saveAccounts(listOf(account),account.uid)
        store.groups(account.uid,listOf(group))
        store.group(account.uid,group)
        store.anchor(account.uid,group,saved)
        store.save(profile,Timeline((1..50).map { post.copy(id=it.toString(),html="本地第${it}条") },"51"),group)
        val network=mutableListOf<String>()
        val server=object:Weibo by api {
            override suspend fun check(profile:String):String { network+="check";return account.uid }
            override suspend fun groups(profile:String):List<Group> {network+="groups";return emptyList()}
            override suspend fun feed(account:Account,group:Group,before:String?):Page {
                network+="feed"
                return Page(listOf(post),null)
            }
        }
        val messages=object:MessageApi {
            override suspend fun unread(account:Account):Unread {network+="unread";return Unread()}
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int):InboxPage {
                network+="inbox"
                return InboxPage(emptyList(),false)
            }
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=error("禁止打开会话")
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("禁止发送")
            override fun close() {}
        }
        val screen=inst.targetContext.resources.displayMetrics
        fun swipe(dx:Float,dy:Float,start:Float=.5f-dx/2,hold:()->Unit={}) {
            val t=SystemClock.uptimeMillis()
            fun finger(action:Int,f:Float) {
                val x=screen.widthPixels*(start+dx*f)
                val y=screen.heightPixels*((.5f-dy/2)+dy*f)
                val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,x,y,0)
                inst.sendPointerSync(event)
                event.recycle()
                SystemClock.sleep(16)
            }
            finger(MotionEvent.ACTION_DOWN,0f)
            for(i in 1..16) finger(MotionEvent.ACTION_MOVE,i/16f)
            SystemClock.sleep(180)
            hold()
            finger(MotionEvent.ACTION_UP,1f)
            SystemClock.sleep(650)
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model:HomeModel
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,server,store,api,api,messages)
                    model.settings.change(model.settings.config.copy(mode="日间"))
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("本地第17条")
                val title=bounds(group.title)
                val nav=bounds("时间线")
                val fab=bounds("分组列表")
                val edit=bounds("发微博")
                fun checkBars(shown:Boolean,button:Boolean=shown) {
                    val shot=automation.takeScreenshot()
                    val pixels=shot.copy(Bitmap.Config.ARGB_8888,false)
                    try {
                        val x=(5*screen.density).toInt()
                        val color=0xff009688.toInt()
                        assertEquals("顶栏",shown,color==pixels.getPixel(x,title.centerY()))
                        assertEquals("底栏",shown,color==pixels.getPixel(x,nav.centerY()))
                        assertEquals("悬浮按钮",button,color==pixels.getPixel(fab.centerX()-(18*screen.density).toInt(),fab.centerY()))
                    } finally {pixels.recycle();shot.recycle()}
                }
                checkBars(true)
                swipe(.14f,0f) {
                    // A short drag tracks the finger and then returns to the timeline.
                    val sheet=bounds("账号管理",true)
                    assertTrue(sheet.right in 1..(screen.widthPixels*.25f).toInt())
                }
                bounds(group.title)
                swipe(.64f,0f)
                assertTrue(bounds("账号管理",true).right>screen.widthPixels*.55f)
                swipe(-.64f,0f)
                bounds(group.title)
                tap("打开侧栏")
                bounds("夜间模式")
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                SystemClock.sleep(500)
                bounds(group.title)
                assertEquals(saved,store.anchor(account.uid,group))
                swipe(0f,-.23f)
                checkBars(false)
                swipe(0f,.10f)
                checkBars(true)
                val position=store.anchor(account.uid,group)
                assertNotEquals(saved,position)
                swipe(-.16f,0f) {
                    // Both pages move horizontally, while the bottom navigation stays put.
                    assertTrue(bounds("发微博").centerX()<edit.centerX()-screen.widthPixels*.06f)
                    assertEquals(nav,bounds("时间线"))
                }
                scenario.onActivity {
                    assertEquals("时间线",model.homeTab)
                    assertTrue(network.toString(),network.isEmpty())
                }
                tap("消息")
                bounds("收到的评论")
                checkBars(true, false)
                tap("时间线")
                bounds(group.title)
                assertEquals(position,store.anchor(account.uid,group))
                swipe(-.67f,0f)
                bounds("收到的评论")
                swipe(.67f,0f)
                bounds(group.title)
                assertEquals(position,store.anchor(account.uid,group))
                scenario.onActivity {
                    assertEquals(2,network.count {it=="inbox"})
                    assertTrue(network.all {it=="inbox" || it=="unread"})
                    model.settings.change(model.settings.config.with(Option.HIDE_NAV,false))
                }
                swipe(0f,-.2f)
                checkBars(true)
                val revised=store.anchor(account.uid,group)
                scenario.onActivity {
                    model.settings.change(model.settings.config.with("tabs","消息|搜索|时间线"))
                }
                SystemClock.sleep(400)
                assertTrue(bounds("消息",exact=true).left<bounds("时间线").left)
                swipe(.60f,0f,start=.06f)
                bounds("夜间模式")
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                SystemClock.sleep(520)
                bounds(group.title)
                swipe(.67f,0f)
                bounds("搜索用户和微博")
                scenario.onActivity {
                    assertEquals("搜索",model.homeTab)
                    assertNull(model.overlay)
                }
                swipe(.67f,0f)
                bounds("收到的评论")
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                SystemClock.sleep(550)
                bounds(group.title)
                assertEquals(revised,store.anchor(account.uid,group))
                scenario.onActivity { assertEquals(3,network.count {it=="inbox"}) }
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun titleBoundsTheWaitAndDoubleTapSkipsTheMenu() {
        val taps=java.util.concurrent.LinkedBlockingQueue<Boolean>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val base=androidx.compose.ui.platform.LocalViewConfiguration.current
                    val slow=remember(base) { object:androidx.compose.ui.platform.ViewConfiguration by base {
                        override val doubleTapTimeoutMillis=3000L
                    } }
                    CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides slow) {
                        Box(Modifier.fillMaxSize().titleTaps({ Int.MAX_VALUE },{taps.offer(false)},{taps.offer(true)}),contentAlignment=Alignment.Center) {
                            androidx.compose.material3.Text("分组标题")
                        }
                    }
                }
            }
            // A long system timeout must not delay the menu for several seconds.
            tap("分组标题")
            assertEquals(false,taps.poll(400,java.util.concurrent.TimeUnit.MILLISECONDS))
            tap("分组标题")
            assertEquals(true,taps.poll(400,java.util.concurrent.TimeUnit.MILLISECONDS))
            assertTrue(taps.isEmpty())
            val label=bounds("分组标题")
            tapAt(label.exactCenterX(),label.exactCenterY(),2)
            assertEquals(true,taps.poll())
            assertTrue("双击不应先打开菜单",taps.isEmpty())
        }
    }

    private fun tapAt(x:Float,y:Float,count:Int) {
        repeat(count) {
            val t=SystemClock.uptimeMillis()
            for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,x,y,0)
                inst.sendPointerSync(event)
                event.recycle()
                SystemClock.sleep(50)
            }
        }
        SystemClock.sleep(500)
        if(android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
    }

    @Test fun groupMenusAndOrderingStayLocalUntilConfirmed() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        val groups=Group.parse(org.json.JSONArray("""[{"gid":"61","name":"同学","member_count":25},{"gid":"62","name":"同事","member_count":3}]"""))
        store.saveAccounts(listOf(account),account.uid)
        store.groups(account.uid,groups)
        store.save(profile,Timeline(listOf(post),end=true),Group.ALL)
        val calls=mutableListOf<String>()
        val service=object:Weibo by api,LibraryApi {
            override suspend fun check(profile:String):String { calls+="check";return account.uid }
            override suspend fun feed(account:Account,group:Group,before:String?)=error("菜单不应请求微博")
            override suspend fun groups(profile:String):List<Group> {calls+="directory";return groups}
            override suspend fun memberships(account:Account,uid:String)=error("禁止编辑成员")
            override suspend fun library(account:Account,query:LibraryQuery):JSONObject {
                calls+=query.groupId
                return JSONObject("""{"ok":1,"data":{"cards":[{"user":{"id":"115","screen_name":"组内示例成员"}}],"total":1}}""")
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model:HomeModel
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,service,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                fun captureMenu(name:String) {
                    if(InstrumentationRegistry.getArguments().getString("renderGroups")!="true") return
                    SystemClock.sleep(250)
                    val shot=automation.takeScreenshot()
                    val small=Bitmap.createScaledBitmap(shot,shot.width/2,shot.height/2,true)
                    try {
                        File(inst.targetContext.cacheDir,"example-$name.png").outputStream().use {
                            small.compress(Bitmap.CompressFormat.PNG,100,it)
                        }
                    } finally { small.recycle();shot.recycle() }
                }
                fun absent(label:String) {
                    if(android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
                    assertNull(label,find(automation.rootInActiveWindow,label,true))
                }
                fun back() {
                    inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    SystemClock.sleep(520)
                }
                tap("全部微博")
                val grid=bounds("默认分组")
                assertTrue(grid.top<bounds("我的分组").top)
                assertTrue(bounds("更改布局").left<bounds("分组管理").left)
                assertEquals(bounds("同学").centerY(),bounds("同事").centerY())
                bounds("图片",true)
                captureMenu("grid")
                tap("更改布局")
                assertFalse(store.menu(account.uid).grid)
                absent("默认分组")
                assertTrue(bounds("同学").centerY()<bounds("同事").centerY())
                captureMenu("list")
                back()
                tap("全部微博")
                absent("默认分组")
                tap("更改布局")
                bounds("默认分组")
                assertTrue(store.menu(account.uid).grid)
                back()
                tap("分组列表")
                absent("图片")
                absent("视频")
                bounds("同学")
                captureMenu("fab")
                tap("分组管理")
                bounds("新建分组")
                bounds("25人")
                captureMenu("manage")
                tap("原创微博")
                assertFalse(store.menu(account.uid).visible(GroupShortcut.ORIGINAL))
                assertTrue(store.menu("other").visible(GroupShortcut.ORIGINAL))
                assertTrue(calls.toString(),calls.isEmpty())
                tap("未分组")
                bounds("组内示例成员")
                back()
                tap("同事")
                bounds("组内示例成员")
                back()
                assertEquals(listOf("0","62"),calls)
                fun reorder() {
                    val handle=bounds("拖动排序 同学")
                    val dy=bounds("拖动排序 同事").exactCenterY()-handle.exactCenterY()
                    val t=SystemClock.uptimeMillis()
                    fun gesture(action:Int,f:Float) {
                        val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,
                            handle.exactCenterX(),handle.exactCenterY()+dy*f,0)
                        inst.sendPointerSync(event)
                        event.recycle()
                        SystemClock.sleep(24)
                    }
                    gesture(MotionEvent.ACTION_DOWN,0f)
                    for(i in 1..12) gesture(MotionEvent.ACTION_MOVE,i/12f)
                    gesture(MotionEvent.ACTION_UP,1f)
                    SystemClock.sleep(450)
                    assertTrue(bounds("同学").top>bounds("同事").top)
                    assertEquals(groups,store.arranged(account.uid))
                }
                reorder()
                back()
                bounds("是否更新分组顺序？")
                tap("不保存")
                bounds("正文摘要")
                assertEquals(groups,store.arranged(account.uid))
                tap("全部微博")
                absent("原创微博")
                tap("分组管理")
                reorder()
                tap("返回")
                bounds("是否更新分组顺序？")
                tap("确定")
                bounds("正文摘要")
                assertEquals(groups.reversed(),store.arranged(account.uid))
                tap("分组列表")
                assertTrue(bounds("同事").top<bounds("同学").top)
                absent("原创微博")
                back()
                assertEquals(listOf("0","62"),calls)
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun flatTimelineSeparatesOnlyAdjacentPosts() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        store.save(profile,Timeline(listOf(post,post.copy(id="998",html="第二条微博")),end=true),Group.ALL)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model:HomeModel
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    model.settings.change(model.settings.config.with(Option.CARDS,false).with(Option.DIVIDERS,false))
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                val top=bounds("全部微博").centerY()+(30*inst.targetContext.resources.displayMetrics.density).toInt()
                val first=bounds("正文摘要")
                val second=bounds("第二条微博")
                fun colors():List<Int> {
                    val shot=automation.takeScreenshot()
                    val image=shot.copy(Bitmap.Config.ARGB_8888,false)
                    try {
                        val x=(3*inst.targetContext.resources.displayMetrics.density).toInt()
                        return (top until second.centerY()).map { image.getPixel(x,it) }
                    } finally { image.recycle();shot.recycle() }
                }
                val flat=colors()
                val bg=flat[first.centerY()-top]
                val lines=flat.indices.filter { flat[it]!=bg }
                assertTrue(lines.isNotEmpty())
                assertTrue("分隔线区域 ${lines.first()+top}..${lines.last()+top}，正文 $first $second",lines.all { it+top in first.bottom until second.top })
                assertTrue(lines.size<=kotlin.math.ceil(inst.targetContext.resources.displayMetrics.density).toInt())
                scenario.onActivity { model.settings.change(model.settings.config.with(Option.CARDS,true)) }
                SystemClock.sleep(550)
                assertEquals(1,colors().distinct().size)
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun cachedGroupNearFooterWaitsForScrollingBeforePreload() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        val target=Group.parse(org.json.JSONArray("""[{"gid":83,"name":"读到末尾"}]""")).single()
        val saved=(1..30).map { post.copy(id=it.toString(),html="第${it}行"+"<br>测试内容".repeat(17)) }
        val anchor=Anchor("29",47)
        store.saveAccounts(listOf(account),account.uid)
        store.groups(account.uid,listOf(target))
        store.save(profile,Timeline(saved,"31"),target)
        store.anchor(account.uid,target,anchor)
        val calls=mutableListOf<Pair<Group,String?>>()
        val traffic=object:Weibo by api {
            override suspend fun groups(profile:String)=listOf(target)
            override suspend fun feed(account:Account,group:Group,before:String?):Page {
                calls+=group to before
                return Page(listOf(post),null)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,traffic,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                scenario.onActivity {
                    assertTrue(model.settings.config[Option.PRELOAD])
                    model.choose(target)
                }
                val original=bounds("第29行")
                SystemClock.sleep(450)
                scenario.onActivity {
                    assertEquals(anchor,model.anchor(account.uid,target))
                    assertEquals(listOf(Group.ALL to null),calls)
                    model.choose(Group.ALL)
                }
                bounds("正文摘要")
                scenario.onActivity { model.choose(target) }
                assertEquals(original,bounds("第29行"))
                SystemClock.sleep(450)
                scenario.onActivity {
                    assertEquals(anchor,model.anchor(account.uid,target))
                    assertEquals(listOf(Group.ALL to null),calls)
                }
                val screen=inst.targetContext.resources.displayMetrics
                val t=SystemClock.uptimeMillis()
                fun drag(action:Int,f:Float) {
                    val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,screen.widthPixels*.48f,
                        screen.heightPixels*(.68f-.15f*f),0)
                    inst.sendPointerSync(e)
                    e.recycle()
                    SystemClock.sleep(18)
                }
                drag(MotionEvent.ACTION_DOWN,0f)
                for(i in 1..12) drag(MotionEvent.ACTION_MOVE,i/12f)
                drag(MotionEvent.ACTION_UP,1f)
                SystemClock.sleep(500)
                scenario.onActivity { assertEquals(listOf(Group.ALL to null,target to "31"),calls) }
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun toolbarSwitchesWithContentAndRestoresGroupAnchor() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        val groups=Group.parse(org.json.JSONArray("""[{"gid":81,"name":"延迟分组"},{"gid":82,"name":"很长的分组名用于验证右侧的下拉标记始终可见"}]"""))
        store.saveAccounts(listOf(account),account.uid)
        store.groups(account.uid,groups)
        val saved=(1..32).map { post.copy(id=it.toString(),html="缓存行${it}号") }
        store.save(profile,Timeline(saved,end=true),groups[1])
        store.anchor(account.uid,groups[1],Anchor("11",0))
        val serverPage=CompletableDeferred<Page>()
        val requests=mutableListOf<Pair<Group,String?>>()
        val traffic=object : Weibo by api {
            override suspend fun groups(profile: String)=groups
            override suspend fun feed(account: Account,group: Group,before: String?): Page {
                requests+=group to before
                return when (group) {
                    groups[0] -> serverPage.await()
                    groups[1] -> error("有阅读位置时不得覆盖缓存")
                    else -> Page(listOf(post),null)
                }
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            val frames=mutableListOf<Pair<Group,String?>>()
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,traffic,store,api,api)
                    activity.setContent {
                        val frame=model.group to model.timeline.posts.firstOrNull()?.id
                        androidx.compose.runtime.SideEffect { if(frames.lastOrNull()!=frame) frames+=frame }
                        ReaderTheme(model.settings) { ShareApp(model) }
                    }
                }
                bounds("正文摘要")
                val menu=bounds("打开侧栏")
                val search=bounds("搜索",exact=true)
                assertEquals(bounds("时间线",exact=true).centerY(),search.centerY())
                val compose=bounds("发微博")
                val title=bounds("全部微博")
                val density=inst.targetContext.resources.displayMetrics.density
                fun assertFlatToolbar() {
                    val shot=automation.takeScreenshot()
                    val pixels=shot.copy(Bitmap.Config.ARGB_8888,false)
                    try {
                        val background=pixels.getPixel((4*density).toInt(),title.centerY())
                        // With the night palette the status area, toolbar and list gap must meet
                        // without a shadow, loading stripe or sliver of the previous card.
                        for (edge in listOf(-28,28)) {
                            val start=(title.centerY()+(edge-2)*density).toInt()
                            val end=(title.centerY()+(edge+3)*density).toInt()
                            for (y in start..end) for (x in 12 until pixels.width-12 step 16)
                                assertEquals("顶栏边缘 ($x,$y)",background,pixels.getPixel(x,y))
                        }
                    } finally {
                        pixels.recycle()
                        shot.recycle()
                    }
                }
                scenario.onActivity { assertEquals(Group.ALL to "999",frames.last()) }
                assertTrue("分组按钮不应占满顶栏",title.right<compose.left-64*density)
                val blank=(title.right+compose.left)/2f
                tapAt(blank,title.exactCenterY(),1)
                assertNull(find(automation.rootInActiveWindow,"默认分组"))
                scenario.onActivity { assertEquals(listOf(Group.ALL to null),requests) }
                tapAt(blank,title.exactCenterY(),2)
                assertNull(find(automation.rootInActiveWindow,"默认分组"))
                scenario.onActivity { assertEquals(List(2){Group.ALL to null},requests) }
                tapAt(title.exactCenterX(),title.exactCenterY(),2)
                scenario.onActivity { assertEquals(List(3){Group.ALL to null},requests) }
                assertNull(find(automation.rootInActiveWindow,"默认分组"))
                tap("全部微博")
                SystemClock.sleep(450)
                tap(groups[0].title)
                SystemClock.sleep(240)
                bounds("正文摘要")
                assertEquals(title,bounds("全部微博"))
                scenario.onActivity { assertEquals(groups[0],model.switchingTo) }
                assertFlatToolbar()
                serverPage.complete(Page(listOf(post.copy(id="56",html="新分组已经到达")),null))
                bounds("新分组已经到达")
                val custom=bounds(groups[0].title)
                assertEquals(title.centerY(),custom.centerY())
                tapAt((custom.right+compose.left)/2f,custom.exactCenterY(),2)
                assertNull(find(automation.rootInActiveWindow,"默认分组"))
                scenario.onActivity {
                    assertEquals(groups[0],model.group)
                    assertEquals(List(3){ Group.ALL to null }+List(2){ groups[0] to null },requests)
                }
                tap("分组列表")
                SystemClock.sleep(350)
                tap(groups[1].title)
                bounds("缓存行11号")
                assertEquals(menu,bounds("打开侧栏"))
                assertEquals(search,bounds("搜索"))
                assertEquals(compose,bounds("发微博"))
                val longTitle=bounds(groups[1].title)
                assertEquals(title.centerY(),longTitle.centerY())
                assertTrue(longTitle.right<compose.left)
                assertFlatToolbar()
                scenario.onActivity {
                    assertNull(model.issue)
                    assertEquals(Anchor("11",0),store.anchor(account.uid,groups[1]))
                    assertEquals(listOf(Group.ALL to "999",groups[0] to "56",groups[1] to "1"),frames.dropWhile { it.second==null })
                }
            } finally {
                serverPage.cancel()
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun profileWaitsForPinnedPageAndSwipesWithOneSharedHeader() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val waiting=CompletableDeferred<ProfilePage>()
        val slow=object : ProfileApi by api {
            override suspend fun profilePosts(account: Account,container: String,page: Int,since: String)=waiting.await()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,slow)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                tap("测试作者")
                bounds("主页选项")
                SystemClock.sleep(500)
                if (android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
                assertNull(find(automation.rootInActiveWindow,"正文摘要"))
                assertNull(find(automation.rootInActiveWindow,"个人页介绍"))
                assertNull(find(automation.rootInActiveWindow,"暂无匹配内容"))
                val pinned=post.copy(id="50",html="首屏置顶")
                val rest=(1..15).map { post.copy(id=it.toString(),html="普通微博第${it}条") }
                waiting.complete(ProfilePage(listOf(pinned)+rest,"",false))
                bounds("个人页介绍")
                assertTrue(bounds("首屏置顶").top<bounds("普通微博第1条").top)
                val tab=bounds("微博(16)")
                val metrics=inst.targetContext.resources.displayMetrics
                val width=metrics.widthPixels.toFloat()
                val height=metrics.heightPixels.toFloat()
                val line=(tab.exactCenterY()+23*metrics.density).toInt()
                fun underline(): Pair<Int,Int> {
                    val shot=automation.takeScreenshot()
                    val copy=shot.copy(Bitmap.Config.ARGB_8888,false)
                    val colors=copy.getPixel((width*.26f).toInt(),line) to copy.getPixel((width*.51f).toInt(),line)
                    copy.recycle()
                    shot.recycle()
                    return colors
                }
                fun drag(x: Float,y: Float,dx: Float,dy: Float,held: ()->Unit={}) {
                    val start=SystemClock.uptimeMillis()
                    fun event(action: Int,fraction: Float) {
                        val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                            (x+dx*fraction)*width,(y+dy*fraction)*height,0)
                        inst.sendPointerSync(e)
                        e.recycle()
                        SystemClock.sleep(16)
                    }
                    event(MotionEvent.ACTION_DOWN,0f)
                    for(i in 1..16) event(MotionEvent.ACTION_MOVE,i/16f)
                    SystemClock.sleep(120)
                    try { held() } finally { event(MotionEvent.ACTION_UP,1f) }
                    SystemClock.sleep(650)
                }
                val (selected,base)=underline()
                assertNotEquals("Indicator should start under posts",selected,base)
                drag(.84f,.74f,-.63f,0f) {
                    assertEquals("Underline should move before release",base to selected,underline())
                    assertEquals(tab.top,bounds("微博(16)").top)
                }
                bounds("暂无匹配内容")
                scenario.onActivity { assertEquals(ProfileTab.ALBUM,model.profile!!.tab) }
                tap("微博(16)")
                bounds("首屏置顶")
                drag(.55f,.82f,0f,-.57f)
                val collapsed=bounds("微博(16)").top
                assertTrue("Tabs should pin above the posts",collapsed<tab.top)
                var anchor=0 to 0
                scenario.onActivity {
                    val m=model.profile!!
                    assertEquals(m.header.maxValue,m.header.value)
                    val list=m.lists.getValue(ProfileTab.POSTS)
                    anchor=list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
                    assertTrue(list.canScrollBackward)
                }
                tap("视频")
                bounds("暂无匹配内容")
                assertEquals(collapsed,bounds("微博(16)").top)
                tap("精选")
                bounds("按已加载微博")
                tap("关于")
                bounds("昵称")
                tap("微博(16)")
                SystemClock.sleep(350)
                scenario.onActivity {
                    val list=model.profile!!.lists.getValue(ProfileTab.POSTS)
                    assertEquals(anchor,list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
                }
                assertEquals(collapsed,bounds("微博(16)").top)
                tap("微博(16)")
                bounds("首屏置顶")
                assertEquals(tab.top,bounds("微博(16)").top)
            } finally {
                scenario.onActivity { model.closePost() }
                waiting.cancel()
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun settingsCategoriesKeepRelatedOptionsAndRestoreTheirState() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val name=store.namespace+"-reader"
        val initial=Preferences(mode="系统",shape="方形")
            .with(Option.BOLD,false).with(Option.INDENT,true)
            .with(Option.AVATARS,false).with(Option.HIDE_HOT_SEARCH,true)
            .with(Option.FAB_LEFT,true).with(Option.SHOW_MEDIA,false)
            .with("feedQuality","原图").with("detailQuality","缩略图").with("commentQuality","原图")
        val rules=listOf(Rule(Kind.USER,"测试甲"),Rule(Kind.WORD,"测试乙",false),Rule(Kind.SOURCE,"测试丙"))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var home:HomeModel
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,api,store,api,api)
                    home.settings.change(initial)
                    home.settings.updateRules(rules)
                    home.settingsPage=SettingsPage.MAIN
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                fun back() {
                    inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    SystemClock.sleep(510)
                }
                fun absent(vararg labels:String) {
                    if(android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
                    labels.forEach { assertNull(it,find(automation.rootInActiveWindow,it,true)) }
                }
                fun snapshot(name:String) {
                    if(InstrumentationRegistry.getArguments().getString("renderSettings")!="true") return
                    SystemClock.sleep(350)
                    val shot=automation.takeScreenshot()
                    val small=Bitmap.createScaledBitmap(shot,shot.width/2,shot.height/2,true)
                    try {
                        File(inst.targetContext.cacheDir,"settings-$name.png").outputStream().use {
                            small.compress(Bitmap.CompressFormat.PNG,100,it)
                        }
                    } finally { small.recycle();shot.recycle() }
                }
                bounds("外观与布局")
                bounds("缓存管理")
                absent("基本设置","流量控制","阅读习惯","关于")
                snapshot("index")
                tap("主题风格")
                bounds("跟随系统")
                tap("夜间蓝")
                scenario.onActivity { assertEquals(initial.copy(night="夜间蓝"),home.settings.config) }
                tap("主题模式")
                tap("定时",exact=true)
                bounds("切换到夜间")
                bounds("切换到日间")
                snapshot("theme")
                back()
                tap("微博样式")
                bounds("卡片式布局")
                absent("头像形状","昵称加粗","正文缩进","更多样式","使用卡片风格的分割线")
                bounds("昵称使用主题色")
                tap("显示头像")
                bounds("方形")
                snapshot("style")
                tap("昵称使用主题色")
                scenario.onActivity { assertTrue(home.settings.config[Option.THEMED_NAMES]) }
                back()
                tap("首页与导航")
                bounds("左侧")
                absent("卡片式布局","正文缩进")
                tap("悬浮按钮位置")
                tap("右侧")
                tap("底栏项目及排序")
                bounds("恢复默认")
                back()
                back()
                tap("图片与视频")
                tap("保存与下载")
                bounds("图片保存目录")
                bounds("视频保存目录")
                bounds("同时下载任务数")
                tap("防止重复保存视频")
                scenario.onActivity { assertFalse(home.settings.config[Option.UNIQUE_VIDEOS]) }
                tap("防止重复保存视频")
                back()
                bounds("自动播放下一段视频")
                tap("图片加载质量")
                bounds("缩略图")
                absent("时间线")
                back()
                tap("时间线显示图片和视频")
                tap("显示评论图片")
                tap("图片加载质量")
                bounds("时间线")
                bounds("原图")
                absent("评论")
                back()
                back()
                tap("消息提醒")
                bounds("系统通知")
                absent("后台检查周期","静音通知","免打扰时段")
                tap("未读消息提醒")
                absent("系统通知","提醒类型")
                tap("未读消息提醒")
                bounds("提醒类型")
                back()
                tap("内容过滤")
                absent("热门搜索")
                tap("启用内容过滤")
                absent("屏蔽用户","过滤范围")
                tap("启用内容过滤")
                for((label,selected) in listOf("屏蔽用户","屏蔽关键词","屏蔽微博来源").zip(rules)) {
                    tap(label)
                    bounds(selected.value)
                    absent(*rules.filterNot { it==selected }.map { it.value }.toTypedArray())
                    back()
                }
                back()
                tap("搜索与历史")
                tap("显示热门搜索")
                tap("清空浏览和访问记录")
                tap("取消")
                back()
                tap("内容过滤")
                bounds("热门搜索",true)
                back()
                tap("操作与发布")
                bounds("长按点赞")
                bounds("启用快转")
                back()
                tap("缓存管理")
                bounds("清除图片缓存")
                bounds("清除视频缓存")
                tap("清除时间线缓存")
                tap("取消")
                back()
                val saved=PreferenceStore(inst.targetContext,name)
                saved.select(account.uid)
                assertEquals(rules,saved.rules)
                assertEquals(initial.copy(night="夜间蓝",mode="定时")
                    .with(Option.UNIQUE_VIDEOS,true)
                    .with(Option.AVATARS,true).with(Option.THEMED_NAMES,true).with(Option.FAB_LEFT,false)
                    .with(Option.SHOW_MEDIA,true).with(Option.SHOW_COMMENT_PHOTO,false)
                    .with(Option.UNREAD,true).with(Option.FILTER,true).with(Option.HIDE_HOT_SEARCH,false),saved.config)
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
            inst.targetContext.getSharedPreferences(name,android.content.Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    @Test fun profileAndReaderSettings() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                tap("测试作者")
                bounds("个人页介绍")
                scenario.onActivity { assertNotNull(model.profile?.origin) }
                tap("关于")
                bounds("昵称")
                tap("微博(16)")
                tap("作者动态")
                bounds("微博正文")
                tap("返回")
                bounds("个人页介绍")
                tap("返回")
                tap("打开侧栏")
                SystemClock.sleep(750)
                tap("设置")
                scenario.onActivity { assertEquals(SettingsPage.MAIN,model.settingsPage) }
                tap("微博样式")
                SystemClock.sleep(500)
                tap("卡片式布局")
                tap("返回")
                SystemClock.sleep(400)
                tap("主题风格")
                SystemClock.sleep(550)
                tap("今夜白")
                scenario.onActivity {
                    val reopened=PreferenceStore(inst.targetContext,store.namespace+"-reader")
                    assertFalse(reopened.config[Option.CARDS])
                    assertEquals("今夜白",reopened.config.day)
                    assertEquals("日间",reopened.config.mode)
                }
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun startupPublishesOnlyTheSettledFeedWithVisibleImages() = checkFirstFrame(cached=false)
    @Test fun cachedStartupWaitsForLocalAvatarAndPhotoAtSavedOffset() = checkFirstFrame(cached=true)

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    private fun checkFirstFrame(cached:Boolean) {
        val context=inst.targetContext
        val store=LocalStore(context,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val requested=CompletableDeferred<Unit>()
        val response=CompletableDeferred<Page>()
        val calls=mutableListOf<String>()
        val server=object:Weibo by api {
            override suspend fun check(profile:String):String {calls+="check";return account.uid}
            override suspend fun groups(profile:String):List<Group> {calls+="groups";return emptyList()}
            override suspend fun feed(account:Account,group:Group,before:String?):Page {
                calls+="feed"
                requested.complete(Unit)
                return response.await()
            }
        }
        // Exercise the same horizontal pager as a signed-in cold launch.
        val messages=object:MessageApi {
            override suspend fun unread(account:Account):Unread {calls+="unread";return Unread()}
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int):InboxPage {
                calls+="inbox"
                return InboxPage(emptyList(),false)
            }
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=error("禁止打开会话")
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("禁止发送")
            override fun close() {}
        }
        val original=context.imageLoader
        val avatar=File(context.cacheDir,"$profile-face.png")
        val media=File(context.cacheDir,"$profile-media.png")
        val bad=File(context.cacheDir,"$profile-missing.jpg")
        fun source(file:File)=if(cached) "https://test.sinaimg.cn/${file.name}" else file.absolutePath
        val gates=listOf(avatar,media).associate {source(it) to CompletableDeferred<Unit>()}
        val starts=java.util.concurrent.CopyOnWriteArrayList<String>()
        val sources=java.util.concurrent.ConcurrentHashMap<String,coil3.decode.DataSource>()
        val remoteOriginal=CompletableDeferred<Unit>()
        val loader=original.newBuilder().components {
            add(FeedImageCache)
            add(object:coil3.intercept.Interceptor {
                override suspend fun intercept(chain:coil3.intercept.Interceptor.Chain):coil3.request.ImageResult {
                    val data=chain.request.data.toString()
                    starts.add(data)
                    gates[data]?.await()
                    if(!cached) return chain.proceed()
                    if(data==source(bad) && chain.request.networkCachePolicy.readEnabled) remoteOriginal.complete(Unit)
                    // Only fixture bytes in Coil's actual disk cache are available to this test.
                    val local=chain.request.newBuilder().networkCachePolicy(coil3.request.CachePolicy.DISABLED).build()
                    val result=chain.withRequest(local).proceed()
                    if(result is coil3.request.SuccessResult) sources[data]=result.dataSource
                    return result
                }
            })
        }.build()
        fun write(file:File,color:Int) {
            val b=Bitmap.createBitmap(220,220,Bitmap.Config.ARGB_8888)
            b.eraseColor(color)
            file.outputStream().use {b.compress(Bitmap.CompressFormat.PNG,100,it)}
            b.recycle()
            if(cached) {
                val disk=requireNotNull(loader.diskCache)
                val editor=requireNotNull(disk.openEditor(source(file)))
                disk.fileSystem.write(editor.metadata) {}
                disk.fileSystem.write(editor.data) { write(file.readBytes()) }
                editor.commit()
            }
        }
        fun screenshot():Bitmap {
            val shot=automation.takeScreenshot()
            return try {shot.copy(Bitmap.Config.ARGB_8888,false)} finally {shot.recycle()}
        }
        fun expectCover() {
            if(android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
            assertNull(find(automation.rootInActiveWindow,"最新首屏"))
            val shot=screenshot()
            try {
                // Stay away from the system bars and progress indicator.
                for(x in listOf(shot.width/4,shot.width*3/4)) for(y in 2..8)
                    assertEquals("unexpected exposed pixel at $x,$y",0xff212121.toInt(),shot.getPixel(x,shot.height*y/10))
            } finally {shot.recycle()}
        }
        fun waitFor(condition:()->Boolean) {
            val limit=SystemClock.uptimeMillis()+6500
            while(!condition()) {
                if(SystemClock.uptimeMillis()>limit) fail("首屏准备超时")
                SystemClock.sleep(30)
            }
        }
        val authorId="979991"
        val first=post.copy(id="1001",authorId=authorId,author="首屏作者",avatar=source(avatar),
            html="最新首屏",longText=false,media=listOf(Attachment("first",source(media),source(bad))))
        val position=Anchor(first.id,if(cached) 24 else 0)
        val rows=if(cached) listOf(post.copy(id="1000",html="上方的旧帖"),first)+
            (1..8).map { post.copy(id=it.toString(),html="下方的微博$it") }
            else listOf(first,post.copy(html="已更新的第二条",longText=false))
        try {
            write(avatar,android.graphics.Color.CYAN)
            write(media,android.graphics.Color.MAGENTA)
            if(cached) {
                store.save(profile,Timeline(rows,end=true))
                store.anchor(account.uid,Group.ALL,position)
            }
            coil3.SingletonImageLoader.setUnsafe(loader)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var home:HomeModel
                val records=mutableListOf<List<String>>()
                val firstFrame=CompletableDeferred<Bitmap>()
                var armed=false
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,server,store,api,api,messages)
                    home.settings.change(home.settings.config.with("feedQuality","原图"))
                    activity.setContent {
                        val rows=home.timeline.posts.map {it.html}
                        val shown=home.firstFeed.presented
                        androidx.compose.runtime.SideEffect {
                            if(records.lastOrNull()!=rows) records.add(rows)
                            if(shown && !armed && android.os.Build.VERSION.SDK_INT>=29) {
                                armed=true
                                val view=activity.window.decorView
                                view.viewTreeObserver.registerFrameCommitCallback {
                                    val copy=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
                                    android.view.PixelCopy.request(activity.window,copy,{ result ->
                                        if(result==android.view.PixelCopy.SUCCESS) firstFrame.complete(copy)
                                        else firstFrame.completeExceptionally(AssertionError("首帧截取失败 $result"))
                                    },view.handler)
                                }
                            }
                        }
                        ReaderTheme(home.settings) { ShareApp(home) }
                    }
                }
                if(!cached) {
                    waitFor { requested.isCompleted }
                    SystemClock.sleep(380)
                    expectCover()
                    scenario.onActivity {assertTrue(home.timeline.posts.isEmpty())}
                    response.complete(Page(rows,null))
                }
                waitFor {starts.containsAll(gates.keys)}
                assertTrue(starts.contains(source(bad)))
                expectCover()
                gates.getValue(source(avatar)).complete(Unit)
                if(cached) waitFor { sources.containsKey(source(avatar)) }
                SystemClock.sleep(240)
                expectCover()
                scenario.onActivity {assertFalse(home.firstFeed.presented)}
                gates.getValue(source(media)).complete(Unit)
                val title=bounds("首屏作者")
                val pic=bounds("第 1 张配图")
                val avatarX=title.left-(26*context.resources.displayMetrics.density).toInt()
                val text=bounds("最新首屏")
                fun checkFrame(frame:Bitmap) {
                    try {
                        assertEquals(android.graphics.Color.CYAN,frame.getPixel(avatarX,title.centerY()))
                        assertEquals(android.graphics.Color.MAGENTA,frame.getPixel(pic.centerX(),pic.centerY()))
                    } finally {frame.recycle()}
                }
                if(android.os.Build.VERSION.SDK_INT>=29) checkFrame(kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeout(3500) { firstFrame.await() }
                })
                repeat(2) {
                    checkFrame(screenshot())
                    assertEquals(text,bounds("最新首屏"))
                    SystemClock.sleep(170)
                }
                scenario.onActivity {
                    assertTrue(home.firstFeed.presented)
                    assertEquals(position,store.anchor(account.uid,Group.ALL))
                    assertEquals(listOf(rows.map {it.html}),records.filter {it.isNotEmpty()})
                    if(cached) {
                        assertTrue(calls.toString(),calls.isEmpty())
                        assertFalse(remoteOriginal.isCompleted)
                        gates.keys.forEach { url ->
                            assertEquals(coil3.decode.DataSource.DISK,sources[url])
                            assertEquals("揭开首屏后重复请求 $url",1,starts.count {it==url})
                        }
                    }
                }
            }
        } finally {
            response.cancel()
            gates.values.forEach {it.cancel()}
            coil3.SingletonImageLoader.setUnsafe(original)
            if(cached) gates.keys.forEach { loader.diskCache?.remove(it) }
            avatarKeys.remove(authorId)
            avatar.delete()
            media.delete()
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test fun offscreenImagesDoNotBlockAndSlowVisibleImagesHaveADeadline() {
        val context=inst.targetContext
        val store=LocalStore(context,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val original=context.imageLoader
        val delayed=File(context.cacheDir,"$profile-delayed.png").absolutePath
        val started=CompletableDeferred<Unit>()
        val wait=CompletableDeferred<Unit>()
        val loader=original.newBuilder().components {
            add(object:coil3.intercept.Interceptor {
                override suspend fun intercept(chain:coil3.intercept.Interceptor.Chain):coil3.request.ImageResult {
                    if(chain.request.data.toString()==delayed) {
                        started.complete(Unit)
                        wait.await()
                    }
                    return chain.proceed()
                }
            })
        }.build()
        // A long quote is laid out in the same lazy item. Its picture is
        // requested but is physically below the viewport.
        val image=Attachment("slow",delayed,delayed)
        val quote=post.copy(id="1000",html="引用行<br>".repeat(18),media=listOf(image),longText=false)
        val tall=post.copy(html="超长首条<br>"+"占位文字<br>".repeat(18),repost=quote,longText=false)
        var source=tall
        val mock=object:Weibo by api {
            override suspend fun feed(account:Account,group:Group,before:String?)=Page(listOf(source),null)
        }
        try {
            coil3.SingletonImageLoader.setUnsafe(loader)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model:HomeModel
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,mock,store,api,api)
                    model.settings.change(model.settings.config.copy(font=23))
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(6000) { started.await() } }
                val t=SystemClock.uptimeMillis()
                bounds("超长首条")
                assertTrue("屏幕外的图片不该拖慢首屏",SystemClock.uptimeMillis()-t<2700L)
                store.clearCache(profile)
                scenario.onActivity {
                    assertTrue(model.firstFeed.presented)
                    source=post.copy(html="慢图超时仍能阅读",media=listOf(image),longText=false)
                    model.select(account)
                    assertFalse(model.firstFeed.presented)
                }
                val limit=SystemClock.uptimeMillis()+7500
                var visible=false
                while(!visible && SystemClock.uptimeMillis()<limit) {
                    scenario.onActivity {visible=model.firstFeed.presented}
                    if(!visible) SystemClock.sleep(100)
                }
                assertTrue("慢图不应一直阻塞",visible)
                assertFalse(wait.isCompleted)
                bounds("慢图超时仍能阅读")
                wait.complete(Unit)
                bounds("加载失败")
                scenario.onActivity {assertTrue(model.firstFeed.presented)}
            }
        } finally {
            wait.cancel()
            coil3.SingletonImageLoader.setUnsafe(original)
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @OptIn(coil3.annotation.DelicateCoilApi::class)
    @Test fun avatarKeepsThumbnailDuringDelayedRefreshAndNeverBorrowsAnotherUsersImage() {
        val context=inst.targetContext
        val original=context.imageLoader
        val thumb=File(context.cacheDir,"$profile-thumb.png")
        val hd=File(context.cacheDir,"$profile-hd.png")
        val other=File(context.cacheDir,"$profile-other.png")
        val gates=listOf(thumb,hd,other).associate { it.absolutePath to CompletableDeferred<Unit>() }
        val loader=original.newBuilder().components {
            add(object : coil3.intercept.Interceptor {
                override suspend fun intercept(chain: coil3.intercept.Interceptor.Chain): coil3.request.ImageResult {
                    gates[chain.request.data.toString()]?.await()
                    return chain.proceed()
                }
            })
        }.build()
        val site=MotionSite()
        val face=androidx.compose.runtime.mutableStateOf(thumb.absolutePath)
        val user=androidx.compose.runtime.mutableStateOf("97001")
        val slot=androidx.compose.runtime.mutableIntStateOf(0)
        fun save(file: File,color: Int) {
            val bitmap=Bitmap.createBitmap(240,240,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
        try {
            save(thumb,android.graphics.Color.CYAN)
            save(hd,android.graphics.Color.MAGENTA)
            coil3.SingletonImageLoader.setUnsafe(loader)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        Box(Modifier.fillMaxSize(),contentAlignment=androidx.compose.ui.Alignment.Center) {
                            androidx.compose.runtime.key(slot.intValue) {
                                Avatar(face.value,"同名",Modifier.size(100.dp).track(site),user.value)
                            }
                        }
                    }
                }
                fun sample(): Int {
                    SystemClock.sleep(250)
                    lateinit var box: androidx.compose.ui.geometry.Rect
                    scenario.onActivity { box=requireNotNull(site.frame()) }
                    val snapshot=automation.takeScreenshot()
                    val copy=snapshot.copy(Bitmap.Config.ARGB_8888,false)
                    val pixel=copy.getPixel(box.center.x.toInt(),box.center.y.toInt())
                    copy.recycle()
                    snapshot.recycle()
                    return pixel
                }
                fun noInitial() {
                    if (android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
                    assertNull(find(automation.rootInActiveWindow,"同"))
                }
                fun waitFor(color: Int) {
                    repeat(12) { if(sample()==color) return }
                    fail("头像未更新")
                }
                inst.waitForIdleSync()
                val empty=sample()
                noInitial()
                gates.getValue(thumb.absolutePath).complete(Unit)
                waitFor(android.graphics.Color.CYAN)
                scenario.onActivity { face.value=hd.absolutePath }
                assertEquals(android.graphics.Color.CYAN,sample())
                noInitial()
                // Recreating a card or opening the profile makes a fresh composable.
                scenario.onActivity { slot.intValue++ }
                assertEquals(android.graphics.Color.CYAN,sample())
                gates.getValue(hd.absolutePath).complete(Unit)
                waitFor(android.graphics.Color.MAGENTA)
                scenario.onActivity { user.value="97002"; face.value=other.absolutePath }
                assertEquals(empty,sample())
                noInitial()
                gates.getValue(other.absolutePath).complete(Unit)
                bounds("同")
            }
        } finally {
            coil3.SingletonImageLoader.setUnsafe(original)
            gates.values.forEach { it.cancel() }
            avatarKeys.remove("97001")
            avatarKeys.remove("97002")
            thumb.delete()
            hd.delete()
        }
    }

    @Test fun onlyMovingAvatarRemainsDuringTransition() {
        val site=MotionSite()
        val hidden=androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    androidx.compose.runtime.CompositionLocalProvider(LocalHiddenAvatar provides hidden.value) {
                        Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=androidx.compose.ui.Alignment.Center) {
                            Avatar("","测试头像",Modifier.size(120.dp).track(site))
                        }
                    }
                }
            }
            bounds("测")
            lateinit var box: androidx.compose.ui.geometry.Rect
            scenario.onActivity { box=requireNotNull(site.frame()) }
            fun color(): Int {
                SystemClock.sleep(450)
                val snapshot=automation.takeScreenshot()
                val copy=snapshot.copy(Bitmap.Config.ARGB_8888,false)
                val result=copy.getPixel(box.center.x.toInt(),(box.center.y-box.height/4).toInt())
                copy.recycle()
                snapshot.recycle()
                return result
            }
            val normal=color()
            assertNotEquals(android.graphics.Color.BLACK,normal)
            scenario.onActivity { hidden.value=box }
            assertEquals(android.graphics.Color.BLACK,color())
            scenario.onActivity { hidden.value=null }
            assertEquals(normal,color())
        }
    }

    @Test fun delayedSearchStartsAtTopAndPaginationKeepsPosition() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val reader=object:Weibo by api,SearchApi by api {
            override fun close() {}
            override suspend fun results(account:Account,request:SearchRequest):SearchPage {
                delay(650)
                val first=request.cursor.page==1
                val range=if(request.term=="短列表") 1..1 else if(first) 1..20 else 21..30
                return SearchPage(range.map { FoundPost(post.copy(id=(8000+it).toString(),
                    html="${request.term}结果第${it}条")) },if(first) SearchCursor(2) else null)
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var search:SearchModel
                scenario.onActivity { activity ->
                    val model=HomeModel(activity.application,reader,store,api,api)
                    model.search("初次")
                    search=model.current as SearchModel
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                fun checkFirst(term:String) {
                    bounds("${term}结果第1条")
                    scenario.onActivity {
                        assertEquals(0,search.current.list.firstVisibleItemIndex)
                        assertEquals(0,search.current.list.firstVisibleItemScrollOffset)
                    }
                }
                checkFirst("初次")
                val field=bounds("初次",exact=true)
                val selected=bounds("综合",exact=true)
                val inactive=bounds("实时",exact=true)
                val shot=automation.takeScreenshot()
                try {
                    val density=inst.targetContext.resources.displayMetrics.density
                    fun dp(value:Int)=(value*density).toInt()
                    val toolbar=0xff212121.toInt()
                    val highlight=0xfffafafa.toInt()
                    assertEquals(toolbar,shot.getPixel(dp(3),field.centerY()))
                    assertEquals(0xff181818.toInt(),shot.getPixel(shot.width/2,field.centerY()))
                    // No shadow between the bottom of the field and the tabs.
                    assertEquals(toolbar,shot.getPixel(shot.width/2,field.centerY()+dp(25)))
                    val indicatorY=selected.centerY()+dp(23)
                    assertEquals(highlight,shot.getPixel(dp(3),indicatorY))
                    assertEquals(highlight,shot.getPixel(dp(69),indicatorY))
                    assertEquals(toolbar,shot.getPixel(inactive.centerX(),indicatorY))
                    fun containsColor(box:Rect,color:Int)=(box.top until box.bottom).any { y ->
                        (box.left until box.right).any { x -> shot.getPixel(x,y)==color }
                    }
                    assertTrue(containsColor(selected,highlight))
                    assertTrue(containsColor(inactive,0xff777777.toInt()))
                } finally { shot.recycle() }
                scenario.onActivity { search.current.list.requestScrollToItem(5,24) }
                bounds("初次结果第6条")
                scenario.onActivity { search.load(true) }
                val deadline=SystemClock.uptimeMillis()+5000
                while(search.current.loading && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(30)
                bounds("初次结果第6条")
                scenario.onActivity {
                    assertEquals(30,search.current.rows.size)
                    assertEquals(5,search.current.list.firstVisibleItemIndex)
                    assertEquals(24,search.current.list.firstVisibleItemScrollOffset)
                    search.submit("再次")
                }
                checkFirst("再次")
                scenario.onActivity { search.submit("短列表") }
                checkFirst("短列表")
            }
        } finally { store.discard(account);store.saveAccounts(emptyList(),"") }
    }

    @Test fun searchHistoryRankingResultsAndFilters() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val saved=SearchStore(inst.targetContext,store.namespace,account.uid)
        val other=SearchStore(inst.targetContext,store.namespace,"999999")
        saved.saveHistory(listOf("最近的词","再上个词","较早的词"))
        assertTrue(other.history().isEmpty())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                tap("搜索")
                bounds("展开全部搜索历史")
                assertNull(find(automation.rootInActiveWindow,"较早的词"))
                tap("展开全部搜索历史")
                bounds("较早的词")
                tap("删除第 2 条搜索记录")
                assertEquals(listOf("最近的词","较早的词"),saved.history())
                tap("实时热搜")
                bounds("热搜榜",exact=true)
                bounds("测试热词1",exact=true)
                scenario.onActivity {
                    val info=(model.current as SearchModel).hotLists.first().layoutInfo
                    val available=info.viewportEndOffset-info.viewportStartOffset
                    val density=inst.targetContext.resources.displayMetrics.density
                    val expected=minOf(14,(available/(44*density)).toInt())
                    val visible=info.visibleItemsInfo.count { row ->
                        row.offset>=info.viewportStartOffset && row.offset+row.size<=info.viewportEndOffset
                    }
                    assertTrue("热搜榜完整显示 $visible 行，预期至少 $expected 行",visible>=expected)
                }
                tap("上升热点")
                tap("新上榜")
                bounds("第一条综合结果")
                tap("加载更多")
                bounds("翻页的内容")
                tap("筛选结果")
                SystemClock.sleep(450)
                tap("转发",40)
                tap("确定")
                bounds("清除筛选")
                tap("清除筛选")
                bounds("第一条综合结果")
                tap("实时")
                bounds("第一条实时结果")
                tap("用户")
                bounds("用户结果简介")
                tap("用户结果简介")
                bounds("个人页介绍")
                tap("返回")
                bounds("用户结果简介")
                tap("返回")
                bounds("新上榜")
                tap("返回")
                bounds("搜索用户和微博")
                assertEquals("新上榜",saved.history().first())
                tap("搜索用户和微博")
                inst.sendStringSync("Android")
                bounds("Android联想")
                scenario.onActivity { assertEquals("Android",(model.current as SearchModel).input) }
                tap("提交搜索")
                bounds("第一条综合结果")
                tap("第一条综合结果")
                bounds("微博正文")
                tap("返回")
                bounds("第一条综合结果")
                tap("返回")
                bounds("展开全部搜索历史")
                tap("展开全部搜索历史")
                tap("清除全部搜索历史")
                tap("取消")
                assertFalse(saved.history().isEmpty())
                scenario.onActivity { (model.current as SearchModel).clearHistory() }
                assertTrue(saved.history().isEmpty())
                assertEquals("测试热词1",saved.cached().boards.first().words.first().word)
                assertTrue(other.cached().boards.isEmpty())
            } finally {
                scenario.onActivity { model.closePost() }
                saved.clear()
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun chatHistoryLocatesOlderResultsAndGroupDirectoryUsesServerUsers() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val cursors=mutableListOf<String>()
        val mock=object: MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=InboxPage(emptyList(),false)
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String):ChatPage {
                check(peer.id=="29")
                if(since.isNotEmpty()) return ChatPage("",emptyList())
                cursors+=before
                val rows=when(before) {
                    "" -> (40 downTo 21).map {ChatLine("$it","91","测试作者","","最新群消息$it",it.toLong())}
                    "21" -> listOf(ChatLine("21","91","测试作者","","最新群消息21",21),
                        ChatLine("20","91","测试作者","","下一页群消息",20))
                    "20" -> listOf(ChatLine("19","77","路人","","最早匹配的消息",19))
                    else -> emptyList()
                }
                return ChatPage("测试群聊",rows,listOf(ChatParticipant("58","安静的成员")),"36")
            }
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("禁止发送私信")
            override fun close() {}
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {scenario ->
                lateinit var model:HomeModel
                lateinit var chat:ChatModel
                scenario.onActivity {activity ->
                    model=HomeModel(activity.application,api,store,api,api,mock)
                    model.chat(ChatPeer("29","测试群聊",group=true))
                    chat=model.current as ChatModel
                    chat.text="未发送草稿"
                    activity.setContent {ReaderTheme(model.settings) { ShareApp(model) }}
                }
                bounds("上次读到这里")
                tap("查找聊天记录")
                bounds("搜索更早的消息")
                scenario.onActivity { (model.current as ChatBrowser).edit("最早匹配") }
                tap("搜索更早的消息")
                tap("最早匹配的消息")
                bounds("下一页群消息")
                scenario.onActivity {
                    assertSame(chat,model.current)
                    assertEquals("19",chat.selectedLine)
                    assertEquals("未发送草稿",chat.text)
                    assertEquals(listOf("","21","20"),cursors)
                }
                tap("会话选项")
                tap("群成员")
                bounds("安静的成员")
                tap("提及安静的成员")
                bounds("未发送草稿 @安静的成员")
                scenario.onActivity {assertSame(chat,model.current)}
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun articleContentsNavigateAndRestoreAnchorWithFont() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val f=Feature("文章","测试长文章","","","","<h2>第一段</h2>"+
            (1..30).joinToString("") {"<p>正文内容 $it</p>"}+"<h2>最后的章节</h2><blockquote>引用区域</blockquote>")
        val service=object:Weibo by api {
            override suspend fun feed(account:Account,group:Group,before:String?)=Page(listOf(post.copy(feature=f)),null)
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {scenario ->
                lateinit var model:HomeModel
                scenario.onActivity {a ->
                    model=HomeModel(a.application,service,store,api)
                    a.setContent {ReaderTheme(model.settings) {ShareApp(model)}}
                }
                tap("测试长文章")
                bounds("正文内容 1",exact=true)
                tap("阅读字号")
                tap("放大字号")
                tap("文章目录")
                tap("最后的章节")
                bounds("引用区域")
                scenario.onActivity {
                    val reader=model.current as FeaturePage
                    assertNotNull(reader.origin)
                    assertTrue(reader.font>0)
                    assertTrue(reader.list.firstVisibleItemIndex>0)
                }
                tap("返回")
                bounds("正文摘要")
            }
        } finally { store.discard(account);store.saveAccounts(emptyList(),"") }
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @Test fun articleModeOnlyUsesRenderedArticleOnTheCurrentPublicPage() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun capture(body:String,change:Boolean=false):Feature? {
                val done=java.util.concurrent.CountDownLatch(1)
                val base="https://weibo.com/ttarticle/p/show?id=2309401234567890"
                var result:Feature?=null
                lateinit var article:android.webkit.WebView
                scenario.onActivity {a ->
                    article=android.webkit.WebView(a)
                    a.setContentView(article)
                    article.settings.blockNetworkLoads=true
                    article.settings.javaScriptEnabled=true
                    article.webViewClient=object:android.webkit.WebViewClient() {
                        override fun onPageFinished(view:android.webkit.WebView,url:String) {
                            captureArticle(view,if(change) base+"1" else base) { result=it;done.countDown() }
                        }
                    }
                    article.loadDataWithBaseURL(base,"<!doctype html><html><title>模拟原文</title><body>"+body+"</body></html>","text/html","UTF-8",base)
                }
                assertTrue(done.await(10,java.util.concurrent.TimeUnit.SECONDS))
                scenario.onActivity { it.setContentView(android.widget.FrameLayout(it));article.destroy() }
                return result
            }
            val clean="<header>站点导航</header><article><h2>章节</h2><p>测试内容</p><p hidden>隐藏文本</p></article><aside>相关推荐</aside>"
            val parsed=articleContent(requireNotNull(capture(clean)).body)
            assertEquals(listOf("章节","测试内容"),parsed.parts.map {it.text})
            assertNull(capture(clean,change=true))
            assertNull(capture(clean+"<div role='dialog' aria-modal='true'>登录后可继续</div>"))
            assertNull(capture("<article style='height:1px;overflow:hidden'>不可访问的内容</article>"))
        }
    }

    @Test fun stagedFeedAndPhotoSelection() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val initial=Timeline((0..14).map { post.copy(id=(999-it).toString(),html="旧微博$it") },"984")
        store.save(profile,initial)
        store.anchor(account.uid,Group.ALL,Anchor("995",12))
        val fresh=post.copy(id="1000",html="新增内容")
        store.stage(account,Group.ALL,initial,Page(listOf(fresh)+initial.posts.take(2),"998"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("有 1 条新微博")
                bounds("旧微博4")
                tap("有 1 条新微博")
                bounds("新增内容")
                bounds("旧微博0")
                if(android.os.Build.VERSION.SDK_INT>=33) automation.clearCache()
                assertNull(find(automation.rootInActiveWindow,"回到上次阅读"))
                assertNull(find(automation.rootInActiveWindow,"有 1 条新微博"))
                var saved=listOf<String>()
                scenario.onActivity { activity ->
                    val urls=listOf("one","two","three")
                    activity.setContent { ReaderTheme(model.settings) {
                        SelectPhotos(urls,urls,{}, {saved=it})
                    } }
                }
                tap("第2张图片")
                tap("保存（2）")
                scenario.onActivity { assertEquals(listOf("one","three"),saved) }
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun chatLinksAndRecallRequireExplicitAction() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        var recalls=0
        val mine=ChatLine("51234",account.uid,account.name,"","模拟撤回",1)
        val mock=object:MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=InboxPage(emptyList(),false)
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=
                ChatPage("测试群",listOf(mine,ChatLine("1234","91","作者","","https://m.weibo.cn/detail/999",2),
                    ChatLine("1233","91","作者","","看看这条",1,shares=listOf(
                        ChatShare("@测试作者 的微博","群分享摘要","https://m.weibo.cn/detail/999","")))))
            override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("禁止发送")
            override suspend fun recall(account:Account,peer:ChatPeer,line:ChatLine) {
                assertTrue(peer.group)
                assertEquals(mine,line)
                recalls++
            }
            override fun close() {}
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api,mock)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                scenario.onActivity { model.chat(ChatPeer("89123","测试群",group=true)) }
                bounds("模拟撤回")
                SystemClock.sleep(500)
                bounds("群分享摘要")
                tap("@测试作者 的微博")
                bounds("完整正文")
                tap("返回",exact=true)
                bounds("模拟撤回")
                SystemClock.sleep(500)
                tap("https://m.weibo.cn/detail/999")
                bounds("完整正文")
                tap("返回",exact=true)
                bounds("模拟撤回")
                SystemClock.sleep(500)
                tap("模拟撤回",750)
                tap("撤回",exact=true)
                tap("取消",exact=true)
                scenario.onActivity { assertEquals(0,recalls) }
                tap("模拟撤回",750)
                tap("撤回",exact=true)
                tap("确认",exact=true)
                bounds("你撤回了一条消息")
                scenario.onActivity { assertEquals(1,recalls) }
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun groupPhotosAndMentionStayInTheConversation() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val files=List(2) { File.createTempFile("chat-picture",".png",inst.targetContext.cacheDir) }
        try {
            files.forEachIndexed { index,file ->
                val bitmap=Bitmap.createBitmap(80,100,Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(if(index==0) android.graphics.Color.RED else android.graphics.Color.GREEN)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
            }
            val mock=object:MessageApi {
                override suspend fun unread(account:Account)=Unread()
                override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=InboxPage(emptyList(),false)
                override suspend fun members(account:Account,peer:ChatPeer)=listOf(ChatParticipant("171","名册成员"))
                override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=
                    ChatPage("图片群",listOf(ChatLine("1234","91","作者","","图片配文",2,files[0].path,files[0].path,
                        listOf(ChatPicture(files[1].path,files[1].path)))))
                override suspend fun send(account:Account,peer:ChatPeer,text:String)=error("禁止发送")
                override fun close() {}
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val model=HomeModel(activity.application,api,store,api,api,mock)
                    model.chat(ChatPeer("89123","图片群",group=true))
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("图片配文")
                tap("消息图片 2")
                bounds("2/2")
                SystemClock.sleep(500)
                val shot=automation.takeScreenshot()
                assertEquals(android.graphics.Color.GREEN,shot.getPixel(shot.width/2,shot.height/2))
                shot.recycle()
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                SystemClock.sleep(500)
                tap("提及群成员")
                tap("提及名册成员")
                bounds("@名册成员")
                bounds("图片配文")
            }
        } finally {
            files.forEach { it.delete() }
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun signInAllowsScreenshots() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val model=HomeModel(activity.application,api,store,api,api)
                activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
            }
            tap("添加账号")
            val button=bounds("完成",true)
            SystemClock.sleep(500)
            fun checkWindow() {
                scenario.onActivity {
                    assertEquals(0,it.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            checkWindow()
            // Check the toolbar only. Never persist a screenshot or enter credentials.
            val shot=automation.takeScreenshot()
            try {
                val background=shot.getPixel(button.left,button.centerY())
                assertTrue((button.top until button.bottom).any { y ->
                    (button.left until button.right).any { x -> shot.getPixel(x,y)!=background }
                })
            } finally { shot.recycle() }
            tap("返回",exact=true)
            bounds("添加账号")
            checkWindow()
        }
    }

    @Test fun releaseDialogAndChatExtrasUseOnlyLocalFixtures() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        var sends=0
        val mock=object:MessageApi {
            override suspend fun unread(account:Account)=Unread()
            override suspend fun inbox(account:Account,kind:InboxKind,page:Int)=InboxPage.parse(
                JSONObject("""{"ok":1,"data":[{"user":{"id":91,"screen_name":"测试作者"},"text":"订阅样例","is_subscription":1}]}"""),kind,page)
            override suspend fun chat(account:Account,peer:ChatPeer,before:String,since:String)=ChatPage("模拟私信",listOf(
                ChatLine("90","91","测试作者","","「测试作者：引用源」\n引用正文",90),
                ChatLine("87","91","测试作者","","引用源",87)))
            override suspend fun send(account:Account,peer:ChatPeer,text:String) {assertEquals("模拟发送",text);sends++}
            override fun close() {}
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,api,store,api,api,mock)
                    home.settings.change(home.settings.config.with(Option.ENTER_SEND,true))
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                bounds("正文摘要")
                tap("消息",exact=true)
                tap("订阅消息")
                tap("订阅样例",750)
                tap("移回普通私信")
                tap("全部会话")
                tap("订阅样例")
                tap("「测试作者：引用源」")
                scenario.onActivity { assertEquals("87",(home.current as ChatModel).selectedLine) }
                tap("聊天表情")
                bounds("微博表情")
                tap("显示键盘")
                scenario.onActivity { (home.current as ChatModel).text="模拟发送" }
                tap("模拟发送")
                inst.waitForIdleSync()
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
                bounds("发私信",exact=true)
                scenario.onActivity { activity ->
                    assertEquals(1,sends)
                    activity.setContent { ReaderTheme(home.settings) {
                        UpdateDialog(query={ AppRelease("99.0.0","测试版本说明",1,5,"") }) {}
                    } }
                }
                bounds("发现新版本 99.0.0")
                bounds("测试版本说明")
                bounds("下载更新")
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun nativeInboxAndChat() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val requests=mutableListOf<InboxKind>()
        var sent=0
        var photoCalls=0
        val mock=object: MessageApi {
            override suspend fun groupNotifications(account:Account,before:String)=parseGroupNotifications(
                JSONObject(if(before.isEmpty()) """{"result":true,"messages":[{"id":"84","gid":"27","type":499,
                    "msg":{"title":"通知测试群","content1":"已加入测试群"}}]}"""
                    else """{"result":true,"messages":[{"id":"83","gid":"27","type":421,"from_uid":91,
                    "from_user":{"screen_name":"小明"},"msg":"喜欢摄影","status":2}]}"""))
            override suspend fun groupsForChat(account:Account)=joinedGroups(
                JSONObject("""{"join_groups":[{"id":"5120000000000001","name":"独立模拟群"}]}"""))
            override suspend fun sendPhoto(account:Account,peer:ChatPeer,photo:android.net.Uri,caption:String) {
                assertEquals("91",peer.id)
                assertEquals("带图",caption)
                photoCalls++
                if(photoCalls==1) error("模拟发送失败")
            }
            override suspend fun unread(account: Account)=Unread(mapOf(InboxKind.MENTION to 1,InboxKind.COMMENTS to 2,
                InboxKind.LIKES to 3,InboxKind.CHATS to 1))
            override suspend fun inbox(account: Account,kind: InboxKind,page: Int): InboxPage {
                requests+=kind
                val row=when(kind) {
                    InboxKind.CHATS -> """{"scheme":"/message/chat?uid=91","user":$author,"text":"会话摘要","unread":1}"""
                    InboxKind.MENTION -> """{"id":901,"user":$author,"text":"提到我的内容"}"""
                    else -> """{"id":201,"user":$author,"text":"互动内容","status":{"id":999,"user":$author,"text":"被引用的微博"}}"""
                }
                return InboxPage.parse(JSONObject("""{"ok":1,"data":{"data":[$row],"maxPage":1}}"""),kind,page)
            }
            override suspend fun chat(account: Account,peer: ChatPeer,before: String,since: String): ChatPage {
                return ChatPage("测试会话",listOf(ChatLine("41","91","测试作者","","第一条私信",1)))
            }
            override suspend fun send(account: Account,peer: ChatPeer,text: String) { sent++ }
            override fun close() {}
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api,mock)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                scenario.onActivity { assertTrue(requests.isEmpty()) }
                tap("消息")
                val summary=bounds("会话摘要")
                val category=bounds("@我的微博和评论")
                val second=bounds("收到的评论")
                val density=inst.targetContext.resources.displayMetrics.density
                assertEquals(68f*density,(second.centerY()-category.centerY()).toFloat(),2f)
                assertTrue(summary.height()<category.height())
                scenario.onActivity { assertEquals(listOf(InboxKind.CHATS),requests) }
                tap("消息选项")
                tap("群聊列表")
                bounds("独立模拟群")
                tap("群通知")
                bounds("已加入测试群")
                tap("查看更早的群通知")
                bounds("入群理由：喜欢摄影")
                bounds("已同意")
                tap("返回",exact=true)
                bounds("独立模拟群")
                tap("全部会话")
                tap("消息选项")
                tap("清除本地未读提示")
                tap("消息选项")
                tap("核对微博未读")
                bounds("按微博未读数恢复本机提示")
                scenario.onActivity {
                    assertEquals(0,model.messages!!.unread.total)
                    assertEquals(7,model.messages!!.server.total)
                    assertEquals(listOf(InboxKind.CHATS),requests)
                }
                tap("按微博未读数恢复本机提示")
                scenario.onActivity {
                    assertEquals(7,model.messages!!.unread.total)
                    assertEquals(listOf(InboxKind.CHATS,InboxKind.CHATS),requests)
                }
                tap("返回")
                tap("@我的微博和评论")
                bounds("提到我的内容")
                tap("@我的评论")
                bounds("互动内容")
                tap("收到的评论")
                SystemClock.sleep(600)
                tap("收到的赞")
                bounds("赞了你的微博")
                scenario.onActivity { assertTrue(requests.containsAll(InboxKind.tabs)) }
                val target=bounds("赞了你的微博")
                tap("赞了你的微博")
                bounds("完整正文")
                scenario.onActivity {
                    val frame=requireNotNull(model.detail?.origin).visible
                    assertTrue(frame.top<=target.centerY() && frame.bottom>=target.centerY())
                }
                tap("返回")
                bounds("赞了你的微博")
                tap("返回")
                tap("会话摘要")
                bounds("第一条私信")
                SystemClock.sleep(450)
                tap("第一条私信",750)
                bounds("复制",exact=true)
                tap("引用回复")
                bounds("引用将作为文字发送")
                tap("取消引用")
                scenario.onActivity { activity ->
                    assertNull((model.current as ChatModel).reply)
                    activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        .hideSoftInputFromWindow(activity.window.decorView.windowToken,0)
                }
                SystemClock.sleep(400)
                scenario.onActivity {
                    val chat=model.current as ChatModel
                    assertNotNull(chat.origin)
                    assertEquals(0,model.messages!!.chats.rows.single().unread)
                    assertEquals(0,model.messages!!.unread.total)
                    chat.text="仅向隔离测试接口发送"
                }
                tap("发送私信")
                scenario.onActivity {
                    assertEquals(1,sent)
                    val chat=model.current as ChatModel
                    chat.text="带图"
                    chat.photo=android.net.Uri.parse("content://test.local/one")
                    assertEquals(0,photoCalls)
                }
                bounds("待发送图片")
                tap("发送私信")
                scenario.onActivity {
                    val chat=model.current as ChatModel
                    assertNotNull(chat.photo)
                    assertNotNull(chat.sendError)
                    assertEquals("带图",chat.text)
                }
                tap("发送私信")
                scenario.onActivity {
                    val chat=model.current as ChatModel
                    assertNull(chat.photo)
                    assertEquals("",chat.text)
                    assertEquals(2,photoCalls)
                    assertEquals(1,sent)
                }
                tap("返回")
                tap("消息选项")
                tap("消息设置")
                bounds("未读消息提醒")
                bounds("系统通知")
                tap("返回")
                tap("时间线")
                bounds("正文摘要")
            } finally {
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun gridCapsCellsAndOpensMediaBeyondNine() {
        val image=File(inst.targetContext.cacheDir,"$profile-grid.png")
        try {
            val bitmap=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.CYAN)
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val cells=(1..12).map { Attachment("image$it",image.absolutePath,image.absolutePath) }+
                    Attachment("video","","",video=true)
                var selected=-1
                var preview: Preview?=null
                scenario.onActivity { activity ->
                    activity.setContent {
                        val opened=androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Preview?>(null) }
                        Column {
                            MediaPanel(post.copy(media=cells),true,{preview=it;opened.value=it},{ _,index -> selected=index })
                        }
                        opened.value?.let { Gallery(it) { opened.value=null } }
                    }
                }
                bounds("+4")
                assertNull(find(automation.rootInActiveWindow,"第 10 张配图"))
                tap("+4")
                tap("播放全部视频")
                scenario.onActivity { assertEquals(0,selected) }
                tap("+4")
                tap("查看全部图片")
                bounds("9/12")
                scenario.onActivity {
                    assertEquals(9,preview?.frames?.size)
                    assertEquals(8,preview?.index)
                    assertEquals(preview?.frames?.get(8),preview?.overflow)
                }
                fun swipe(dx:Float,dy:Float) {
                    val area=bounds("第 ${if(dx==0f) 10 else 9} 张图片")
                    val start=SystemClock.uptimeMillis()
                    for(i in 0..14) {
                        val action=when(i) {0 -> MotionEvent.ACTION_DOWN;14 -> MotionEvent.ACTION_UP;else -> MotionEvent.ACTION_MOVE}
                        val fraction=i/14f-.5f
                        val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                            area.exactCenterX()+area.width()*dx*fraction,area.exactCenterY()+area.height()*dy*fraction,0)
                        inst.sendPointerSync(e)
                        e.recycle()
                        SystemClock.sleep(22)
                    }
                    SystemClock.sleep(450)
                }
                swipe(-.63f,0f)
                bounds("10/12")
                swipe(0f,.06f)
                bounds("10/12")
                swipe(0f,.32f)
                bounds("+4")
            }
        } finally { image.delete() }
    }

    @Test fun mixedGridSeparatesPhotoAndVideoIndices() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val media = listOf(Attachment("a","","",video=true),Attachment("b","one","full-one"),
                Attachment("c","","",video=true),Attachment("d","two","full-two"))
            var picked = -1
            var photo: Preview? = null
            scenario.onActivity { activity ->
                assertEquals(80L*1024*1024,activity.imageLoader.diskCache!!.maxSize)
                activity.setContent {
                    Column {
                        MediaPanel(post.copy(media=media),true,{photo=it},{ _,index -> picked=index })
                    }
                }
            }
            tap("播放视频 2/2")
            scenario.onActivity { assertEquals(1,picked) }
            tap("第 2 张配图")
            scenario.onActivity {
                assertEquals(1,photo?.index)
                assertEquals(listOf("full-one","full-two"),photo?.photos)
            }
        }
    }

    @Test fun nativeComposerInsertsFacesUsersTopicsAndRestoresDraft() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val sent=mutableListOf<Submission>()
        val mock=object:DetailApi by api {
            override suspend fun submit(account:Account,action:Submission) { sent+=action }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,mock,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                tap("发微博")
                bounds("存草稿")
                SystemClock.sleep(800)
                scenario.onActivity { assertNull(model.page);assertFalse(model.editor!!.ready) }
                tap("表情",exact=true)
                tap("[doge]",exact=true)
                scenario.onActivity { assertEquals("[doge]",model.editor?.text) }
                tap("退格")
                scenario.onActivity { assertEquals("",model.editor?.text) }
                tap("[doge]",exact=true)
                tap("@用户")
                tap("测试作者",exact=true)
                scenario.onActivity { assertEquals("[doge]@测试作者 ",model.editor?.text) }
                SystemClock.sleep(650)
                tap("话题",exact=true)
                tap("#测试热词1#",exact=true)
                val composed="[doge]@测试作者 #测试热词1#"
                scenario.onActivity { assertEquals(composed,model.editor?.text) }
                SystemClock.sleep(650)
                tap("公开",exact=true)
                bounds("谁可以看")
                SystemClock.sleep(450)
                tap("仅自己可见")
                scenario.onActivity { assertEquals("visibility selection",Audience.PRIVATE,model.editor?.audience) }
                tap("存草稿")
                bounds("正文摘要")
                tap("发微博")
                bounds("存草稿")
                SystemClock.sleep(800)
                scenario.onActivity { assertEquals("restored visibility",Audience.PRIVATE,model.editor?.audience) }
                bounds("仅自己可见")
                scenario.onActivity {
                    assertEquals(composed,model.editor?.text)
                    assertTrue(sent.isEmpty())
                }
                tap("发送",exact=true)
                bounds("正文摘要")
                scenario.onActivity {
                    assertNull(model.editor)
                    assertEquals("1",sent.single().fields["visible"])
                    assertEquals(composed,sent.single().fields["content"])
                }
                tap("发微博")
                bounds("存草稿")
                SystemClock.sleep(800)
                scenario.onActivity { assertEquals("",model.editor?.text) }
                tap("取消")
                bounds("正文摘要")
            } finally {
                scenario.onActivity { model.publishStore(account.uid).clear();model.editor?.cancel() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun editingAtCursorMultiMentionAndDraftIsolation() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                tap("发微博")
                bounds("存草稿")
                SystemClock.sleep(700)
                scenario.onActivity { activity ->
                    val view=activity.currentFocus as PublishText
                    view.insert("甲乙")
                    view.setSelection(1)
                    // A typed marker launches the selector and is consumed once on return.
                    view.text.insert(1,"@")
                    view.setSelection(2)
                }
                tap("多选")
                tap("测试作者",exact=true)
                tap("完成 (1)",exact=true)
                SystemClock.sleep(600)
                scenario.onActivity { activity ->
                    val m=model.editor!!
                    assertEquals("甲@测试作者 乙",m.text)
                    val view=activity.currentFocus as PublishText
                    view.setSelection(1,7)
                    view.insert("[微笑]")
                    assertEquals("甲[微笑]乙",m.text)
                    view.erase()
                    assertEquals("甲乙",m.text)
                    for(symbol in listOf("🎉","👩‍💻","👍🏽","🇨🇳")) {
                        view.insert(symbol)
                        view.erase()
                        assertEquals("甲乙",m.text)
                    }
                    assertTrue(model.publishStore(account.uid).save(m))
                    val other=PublishModel(account.copy(uid="910002"),null,null,"",api,
                        kotlinx.coroutines.MainScope()) {}
                    model.publishStore(other.account.uid).restore(other)
                    assertEquals("",other.text)
                    other.close()
                }
                tap("取消")
                tap("放弃")
                bounds("正文摘要")
                tap("发微博")
                bounds("存草稿")
                scenario.onActivity { assertEquals("",model.editor?.text) }
            } finally {
                scenario.onActivity { model.publishStore(account.uid).clear();model.editor?.cancel() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun nativePicturesReturnFromSelectorAndRetryWithoutPartialPost() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val sent=mutableListOf<Submission>()
        val uploads=mutableListOf<android.net.Uri>()
        val dir=File(inst.targetContext.cacheDir,"post-images").apply { mkdirs() }
        val files=List(2) { i ->
            File(dir,"test-$profile-$i.png").also { file ->
                val bitmap=Bitmap.createBitmap(80+i,42,Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(if(i==0) android.graphics.Color.RED else android.graphics.Color.BLUE)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
            }
        }
        val images=files.map { androidx.core.content.FileProvider.getUriForFile(inst.targetContext,
            inst.targetContext.packageName+".postimages",it) }
        val mock=object:DetailApi by api {
            override suspend fun upload(account:Account,uri:android.net.Uri):String {
                val photo=selectedImage(inst.targetContext.contentResolver,uri)
                assertEquals("image/jpeg",photo.mime)
                assertArrayEquals(photo.data,android.util.Base64.decode(photo.chunks().joinToString(""),android.util.Base64.DEFAULT))
                uploads+=uri
                if(uploads.size==2) error("模拟第二张失败")
                return "pic"+images.indexOf(uri)
            }
            override suspend fun submit(account:Account,action:Submission) { sent+=action }
        }
        val clip=android.content.ClipData.newRawUri("测试图片",images.first()).apply {
            addItem(android.content.ClipData.Item(images.last()))
        }
        val response=android.content.Intent().apply { clipData=clip }
        val result=android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,response)
        val monitor=inst.addMonitor(android.content.IntentFilter("android.provider.action.PICK_IMAGES").apply {
            addDataType("image/*")
        },result,true)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model:HomeModel
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,mock,api)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                tap("发微博")
                SystemClock.sleep(800)
                tap("图片",exact=true)
                bounds("预览第 2 张")
                assertEquals(1,monitor.hits)
                tap("预览第 2 张")
                tap("移到第一张")
                bounds("预览第 1 张")
                scenario.onActivity {
                    assertEquals(images.reversed(),model.editor?.photos)
                    assertTrue(uploads.isEmpty())
                }
                tap("发送",exact=true)
                bounds("图片上传失败")
                scenario.onActivity {
                    assertTrue(sent.isEmpty())
                    assertEquals(images.reversed(),model.editor?.photos)
                }
                tap("发送",exact=true)
                bounds("正文摘要")
                scenario.onActivity {
                    assertEquals(3,uploads.size)
                    assertEquals("pic1,pic0",sent.single().fields["picId"])
                    assertEquals("分享图片",sent.single().fields["content"])
                }
            }
        } finally {
            inst.removeMonitor(monitor)
            files.forEach { it.delete() }
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun sharedVideoCannotFallThroughToTextAndPreservesOwnership() {
        val video=android.net.Uri.parse("content://example.provider/clip")
        val input=android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type="video/mp4"
            putExtra(android.content.Intent.EXTRA_STREAM,video)
            putExtra(android.content.Intent.EXTRA_TEXT,"带视频的草稿")
        }
        assertEquals(video,SharedInput.parse(input)?.video)
        input.putExtra(android.content.Intent.EXTRA_STREAM,android.net.Uri.parse("content://dev.sharerr.postimages/draft_videos/1.mp4"))
        assertNull(SharedInput.parse(input))
        kotlinx.coroutines.runBlocking {
            val m=PublishModel(account,null,null,"",api,this) {}
            try {
                m.text="带视频的草稿"
                m.attachVideo(video)
                assertFalse(m.ready)
                m.addImages(listOf(android.net.Uri.parse("content://example.provider/photo")))
                assertTrue(m.photos.isEmpty())
                m.send()
                assertFalse(m.pending)
                m.removeVideo()
                assertTrue(m.ready)
            } finally {m.close()}
        }
    }
    @Test fun visibilityOnlyUpdatesWhenConfirmedAndPreservesPictures() {
        val original=post.copy(authorId=account.uid,canEdit=true,editableText="正文",pictureIds=listOf("p001"),
            video=false,repost=null,visibleCode=0,longText=false)
        var remote=original
        var saves=0
        val service=object:DetailApi by api {
            override suspend fun show(account:Account,id:String)=remote
            override suspend fun submit(account:Account,action:Submission) {
                assertEquals(original.id,action.fields["editId"])
                assertEquals("p001",action.fields["pids"])
                assertEquals("1",action.fields["visible"])
                if(++saves>1) remote=remote.copy(visibleCode=1)
            }
        }
        kotlinx.coroutines.runBlocking {
            val model=DetailModel(original,Section.COMMENT,account,service,this) {}
            try {
                kotlinx.coroutines.yield()
                model.changeAudience(Audience.PRIVATE)
                kotlinx.coroutines.yield()
                assertEquals(0,model.post.visibleCode)
                assertTrue(model.notice.orEmpty().contains("未确认"))
                model.changeAudience(Audience.PRIVATE)
                kotlinx.coroutines.yield()
                assertEquals(1,model.post.visibleCode)
                assertEquals(2,saves)
                model.changeAudience(Audience.PRIVATE)
                kotlinx.coroutines.yield()
                assertEquals(2,saves)
            } finally {model.close()}
        }
    }
    @Test fun scheduledDraftClaimsOnceAndNeverSendsAfterProfileReplacement() {
        val store=PublishStore(inst.targetContext,"test-$profile",account.uid)
        val deliveries=mutableListOf<String>()
        var fail=false
        val service=object:DetailApi by api {
            override suspend fun submit(account:Account,action:Submission) {
                deliveries+=account.uid
                if(fail) error("mock network lost")
            }
        }
        kotlinx.coroutines.runBlocking {
            val time=System.currentTimeMillis()-600L
            val m=PublishModel(account,null,null,"",service,this) {}
            m.text="测试文本"
            m.audience=Audience.PRIVATE
            try {
                assertTrue(store.save(m,time))
                Delivery.execute(store,m.key,time,service,account.copy(profile="other")) { true }
                Delivery.execute(store,m.key,time,service,account) { false }
                assertTrue(deliveries.isEmpty())
                repeat(2) { Delivery.execute(store,m.key,time,service,account) { true } }
                assertEquals(listOf(account.uid),deliveries)
                assertTrue(store.drafts().isEmpty())
                assertTrue(store.save(m,time))
                fail=true
                repeat(2) {runCatching {Delivery.execute(store,m.key,time,service,account) {true}}}
                assertEquals(2,deliveries.size)
                assertEquals(-1L,store.drafts().single().scheduled)
                assertEquals(Audience.PRIVATE,store.drafts().single().audience)
            } finally {m.close();store.clear()}
        }
    }

    @Test fun localGroupAndMessageSettingsStayAccountScoped() {
        val c=inst.targetContext
        val name="test-$profile"
        val db=LocalStore(c,name)
        val options=ConversationSettings(c,name,account.uid)
        val peer=ChatPeer("56","同名")
        val row=InboxItem.parse(JSONObject("""{"user":{"id":"56","screen_name":"同名"},"time":888}"""),InboxKind.CHATS)!!
        val group=Group.local("local-"+UUID.randomUUID(),"同事",mapOf("56" to "用户"))
        try {
            db.saveGroup(account.uid,group)
            assertTrue(db.arranged("others").isEmpty())
            assertEquals(group,db.arranged(account.uid).single())
            db.saveGroup(account.uid,group.withTitle("同学"))
            assertEquals("同学",db.arranged(account.uid).single().title)
            db.saveGroup(account.uid,group,true)
            assertTrue(db.arranged(account.uid).isEmpty())
            options.pin(peer.key)
            options.hide(peer.key,row.actor.created)
            assertTrue(options.removed(row))
            val updated=row.copy(actor=row.actor.copy(created=row.actor.created+50))
            assertFalse(options.removed(updated))
            options.block(peer.key)
            assertTrue(options.removed(updated))
            assertFalse(ConversationSettings(c,name,"111").removed(updated))
            assertTrue(ConversationSettings(c,name,account.uid).pinned.contains(peer.key))
            options.restore(peer.key)
            assertFalse(options.removed(row))
            val counts=Unread(mapOf(InboxKind.COMMENTS to 4,InboxKind.LIKES to 3))
            options.rememberSeen(counts,counts)
            val next=Unread(mapOf(InboxKind.COMMENTS to 6,InboxKind.LIKES to 3))
            val worker=ConversationSettings(c,name,account.uid)
            assertEquals(2,next.after(worker.offsets(next)).total)
            assertEquals(9,next.after(ConversationSettings(c,name,"111").offsets(next)).total)
            val lower=Unread(mapOf(InboxKind.COMMENTS to 5,InboxKind.LIKES to 3))
            assertEquals(5,lower.after(options.offsets(lower)).total)
            assertEquals(6,next.after(worker.offsets(next)).total)
        } finally {db.discard(account);options.clear()}
    }

    @Test fun multipleAccountsRetryOnlyUndeliveredTargets() {
        val second=account.copy(uid="920002",profile="second")
        val deliveries=mutableListOf<String>()
        val service=object:DetailApi by api {
            override suspend fun submit(account:Account,action:Submission) {
                deliveries+=account.uid
                assertEquals("1",action.fields["visible"])
                if(deliveries.size==2) error("模拟第二个账号失败")
            }
        }
        kotlinx.coroutines.runBlocking {
            var done=false
            val m=PublishModel(account,null,null,"",service,this) {done=it}
            m.text="测试文本"
            m.audience=Audience.PRIVATE
            m.destinations=listOf(account,second)
            try {
                m.send()
                kotlinx.coroutines.yield()
                assertFalse(done)
                assertEquals(listOf(second),m.destinations)
                m.send()
                kotlinx.coroutines.yield()
                assertTrue(done)
                assertEquals(listOf(account.uid,second.uid,second.uid),deliveries)
            } finally { m.close() }
        }
    }

    @Test fun sharedTextCreatesANewDraftAndDoesNotOverwriteOldPrivateText() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val event=android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type="text/plain";putExtra(android.content.Intent.EXTRA_TEXT,"外部分享文字")
        }
        val shared=SharedInput.parse(event)!!
        val invalid=android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type="image/png"
            putExtra(android.content.Intent.EXTRA_STREAM,android.net.Uri.parse("file:///data/private"))
        }
        assertNull(SharedInput.parse(invalid))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var home:HomeModel
            try {
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,api,store,api,api)
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                bounds("正文摘要")
                scenario.onActivity {
                    home.writePost()
                    val original=home.editor!!
                    original.text="原来的文字"
                    original.audience=Audience.PRIVATE
                    assertTrue(home.publishStore(account.uid).save(original))
                    original.cancel()
                    home.incoming=shared
                }
                bounds("外部分享文字")
                scenario.onActivity { assertEquals(Audience.PUBLIC,home.editor!!.audience) }
                tap("存草稿")
                bounds("正文摘要")
                scenario.onActivity {
                    assertEquals(2,home.publishStore(account.uid).drafts().size)
                    home.drafts()
                }
                bounds("外部分享文字")
                tap("原来的文字")
                bounds("仅自己可见")
                tap("取消")
                tap("放弃")
                bounds("外部分享文字")
                scenario.onActivity {
                    assertEquals("外部分享文字",home.publishStore(account.uid).drafts().single().text)
                    assertTrue(home.publishStore("910002").drafts().isEmpty())
                }
            } finally {
                scenario.onActivity { home.publishStore(account.uid).clear();home.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun libraryHistoryAndInteractionStateReturnToTheirSources() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val writes=mutableListOf<Submission>()
        val calls=mutableListOf<Section>()
        val peopleWithPost=object:ProfileApi by api {
            override suspend fun profilePosts(account:Account,container:String,page:Int,since:String)=
                ProfilePage(listOf(post.copy(html="作者动态")), "",false)
        }
        val mock=object:DetailApi by api,LibraryApi {
            override suspend fun submit(account:Account,action:Submission) { writes.add(action) }
            override suspend fun thread(account:Account,query:ThreadQuery):ThreadPage {
                calls+=query.section
                return api.thread(account,query)
            }
            override suspend fun library(account:Account,query:LibraryQuery):JSONObject {
                return JSONObject("""{"ok":1,"data":{"cards":[{"mblog":{"id":999,"text":"原生收藏示例","user":$author}}],"maxPage":1}}""")
            }
            override suspend fun memberships(account:Account,uid:String)=error("不涉及关系操作")
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,mock,peopleWithPost)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("正文摘要")
                tap("打开侧栏")
                SystemClock.sleep(700)
                tap("收藏",exact=true)
                scenario.onActivity { assertEquals("drawer opened native favorites",Shelf.FAVORITES,(model.current as? LibraryModel)?.kind) }
                bounds("我收藏的微博")
                bounds("原生收藏示例")
                scenario.onActivity {
                    assertNull(model.page)
                    val shelf=model.current as LibraryModel
                    model.favorite((shelf.rows.single() as FoundPost).post)
                    assertEquals("/api/statuses/destroyfav",writes.single().path)
                    model.closePost()
                    model.showPerson("91","测试作者")
                }
                bounds("作者动态")
                scenario.onActivity {
                    val existing=model.profile!!.posts.first()
                    model.showPost(existing)
                }
                bounds("完整正文")
                SystemClock.sleep(600)
                scenario.onActivity {
                    val dm=model.detail!!
                    dm.heart()
                    assertTrue(model.timeline.posts.single().liked)
                    dm.select(Section.REPOST)
                    dm.select(Section.COMMENT)
                    calls.clear()
                    dm.compose(Draft(Section.COMMENT))
                    dm.editor!!.apply { text="模拟评论"; dual=true;send() }
                    assertTrue(calls.containsAll(listOf(Section.REPOST,Section.COMMENT)))
                    assertEquals("1",writes.last().fields["dualPost"])
                    assertEquals(3,writes.size)
                }
                SystemClock.sleep(650)
                scenario.onActivity {
                    model.closePost()
                    assertTrue(model.profile!!.posts.single().liked)
                    assertEquals(1,model.profile!!.posts.single().likes)
                    model.closePost()
                    model.library(Shelf.HISTORY)
                }
                bounds("浏览历史")
                bounds("完整正文")
                scenario.onActivity {
                    val history=model.current as LibraryModel
                    assertTrue(history.rows.any { it.key=="p-999" })
                    model.closePost()
                    model.library(Shelf.VISITORS)
                }
                bounds("经常访问")
                bounds("测试作者")
                kotlinx.coroutines.runBlocking {
                    assertTrue(model.history.results("910002",false,"").isEmpty())
                    assertEquals(1,model.history.results(account.uid,false,"完整").size)
                    model.history.clear(account.uid).await()
                    assertTrue(model.history.results(account.uid,false,"").isEmpty())
                }
            } finally {
                scenario.onActivity { model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun detailEditorsDeliverOnlyChosenTargetsAndOptions() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val sent=mutableListOf<Submission>()
        val mock=object:DetailApi by api {
            override suspend fun submit(account:Account,action:Submission) {
                assertEquals("910001",account.uid)
                sent+=action
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model:HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,mock,api)
                    model.showPost(post)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                fun send(kind:PublishKind,path:String,both:Boolean,reply:String?=null) {
                    bounds("存草稿")
                    bounds(kind.title,true)
                    SystemClock.sleep(750)
                    val before=sent.size
                    val body="测试"+kind.title+"[微笑]"
                    scenario.onActivity { activity ->
                        val m=model.detail!!.editor!!
                        assertEquals(kind,m.kind)
                        assertFalse(m.dual)
                        (activity.currentFocus as PublishText).insert(body)
                    }
                    if(both) tap(if(kind==PublishKind.REPOST) "同时评论" else "同时转发",exact=true)
                    scenario.onActivity { assertEquals(before,sent.size) }
                    tap("发送",exact=true)
                    SystemClock.sleep(550)
                    scenario.onActivity {
                        assertNull(model.detail!!.editor)
                        assertEquals(before+1,sent.size)
                        val result=sent.last()
                        assertEquals(path,result.path)
                        assertEquals("999",result.fields["mid"])
                        assertEquals(reply,result.fields["cid"])
                        assertEquals(body,result.fields["content"])
                        assertEquals(if(both) "1" else null,result.fields["dualPost"])
                    }
                }
                bounds("完整正文")
                bounds("根评内容")
                tap("转发微博")
                send(PublishKind.REPOST,"/api/statuses/repost",true)
                tap("说点什么")
                send(PublishKind.COMMENT,"/api/comments/create",true)
                tap("根评内容")
                tap("回复",exact=true)
                send(PublishKind.REPLY,"/api/comments/reply",false,"81")
                tap("选中的回复")
                bounds("查看原微博")
                tap("选中的回复")
                tap("回复",exact=true)
                send(PublishKind.REPLY,"/api/comments/reply",false,"90")
                bounds("查看原微博")
                assertEquals(4,sent.size)
            } finally {
                scenario.onActivity { model.publishStore(account.uid).clear();model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun expandLongCommentAndReplyInPlace() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        var requests=0
        val reader=object:DetailApi by api {
            override suspend fun thread(account:Account,query:ThreadQuery):ThreadPage {
                if(query.section==Section.COMMENT) return ThreadPage.parse(JSONObject("""{"ok":1,"data":{"data":[
                    {"id":"123","user":$author,"text":"长评开头…<a href='/detail/999?cid=123'>全文</a>",
                    "text_raw":"长评开头和后半段","comments":[{"id":"456","user":$author,"text":"回复开头…全文"}]}]}}"""),query)
                check(query.section==Section.CHILD && query.id=="456")
                requests++
                val id=if(requests==1) "789" else "456"
                return ThreadPage.parse(JSONObject("""{"ok":1,"rootComment":{"id":"$id","user":$author,
                    "text":"回复开头和完整后半段"},"data":[]}"""),query)
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var model:HomeModel
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,reader,api)
                    model.showPost(post)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                bounds("长评开头")
                tap("全文",exact=true)
                bounds("长评开头和后半段")
                scenario.onActivity { assertEquals(0,requests) }
                tap("全文",exact=true)
                bounds("在网页查看")
                tap("重试全文")
                bounds("回复开头和完整后半段")
                scenario.onActivity {
                    assertEquals(2,requests)
                    assertNull(model.detail!!.floor)
                }
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun commentTapShowsOrderedActionsAndEditorsOpenOnlyAfterChoice() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    model.showPost(post)
                    activity.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                fun checkMenu() {
                    val items=listOf("回复","转发","复制","投诉").map { bounds(it,true) }
                    val line=inst.targetContext.resources.displayMetrics.density*48
                    for((first,next) in items.zipWithNext()) {
                        assertEquals(first.left,next.left)
                        assertEquals(line,next.exactCenterY()-first.exactCenterY(),3f)
                    }
                    assertNull(find(automation.rootInActiveWindow,"删除",true))
                    assertNull(find(automation.rootInActiveWindow,"发送",true))
                    scenario.onActivity { assertNull(model.detail!!.draft) }
                }
                fun editor(section: Section,id: String,initial: String="") {
                    bounds("发送",true)
                    scenario.onActivity {
                        val detail=model.detail!!
                        assertEquals(section,detail.draft?.section)
                        assertEquals(id,detail.draft?.target?.id)
                        assertNotNull(detail.editor?.origin)
                        assertEquals(initial,detail.text)
                    }
                    tap("取消")
                    // Await the actual underlying layer rather than assuming a fixed number of animation frames.
                    bounds(if(model.detail?.floor==null) "微博正文" else "查看原微博")
                    scenario.onActivity { assertNull(model.detail!!.draft) }
                }
                tap("根评内容")
                checkMenu()
                tap("回复",exact=true)
                editor(Section.CHILD,"81")
                tap("根评内容")
                tap("转发",exact=true)
                editor(Section.REPOST,"81","@测试作者:根评内容")
                tap("根评内容")
                tap("复制",exact=true)
                bounds("复制内容",true)
                bounds("复制 @测试作者",true)
                tap("自由复制",exact=true)
                bounds("根评内容",true)
                tap("返回")
                bounds("微博正文")
                tap("根评内容",holdMs=660)
                bounds("查看个人主页")
                tap("查看回复")
                bounds("查看原微博")
                tap("根评内容")
                checkMenu()
                tap("转发",exact=true)
                editor(Section.REPOST,"81","@测试作者:根评内容")
                tap("选中的回复")
                checkMenu()
                tap("转发",exact=true)
                editor(Section.REPOST,"90","@测试作者:选中的回复//@测试作者:根评内容")
                tap("选中的回复")
                tap("回复",exact=true)
                editor(Section.CHILD,"90")
            } finally {
                scenario.onActivity { model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun commentOwnershipAndReportStayInSelectionUntilConfirmed() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: HomeModel
            val mine=JSONObject(root).entry(Section.COMMENT)!!.copy(uid=account.uid)
            val selection=mutableStateOf<Entry?>(mine)
            var copied:String?=null
            try {
                scenario.onActivity { activity ->
                    model=HomeModel(activity.application,api,store,api,api)
                    model.showPost(post)
                    // Render the chooser alone. A report can build a URL but never load a website.
                    activity.setContent {
                        ReaderTheme(model.settings) {
                            selection.value?.let { row ->
                                CommentMenu(model,model.detail!!,row,null,null,{copied=it}) { selection.value=null }
                            }
                        }
                    }
                }
                tap("删除",exact=true)
                bounds("前往微博")
                tap("取消")
                scenario.onActivity {
                    assertNull(model.page)
                    assertNull(selection.value)
                    selection.value=mine
                }
                tap("复制",exact=true)
                tap("复制内容",exact=true)
                scenario.onActivity { assertEquals("根评内容",copied);selection.value=mine }
                tap("复制",exact=true)
                tap("复制 @测试作者",exact=true)
                scenario.onActivity {
                    assertEquals("测试作者",copied)
                    model.reportComment("81&other=1")
                    assertNull(model.page)
                    selection.value=mine
                }
                tap("投诉",exact=true)
                scenario.onActivity {
                    assertEquals("https://service.account.weibo.com/reportspamobile?rid=81&type=2&from=40000",model.page?.url)
                    assertEquals(profile,model.page?.profile)
                    assertNull(model.detail?.draft)
                    assertFalse(model.detail!!.pending)
                }
            } finally {
                scenario.onActivity { selection.value=null;model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun quoteSpansTheCardAndOpensFromEitherEdge() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val quote=post.copy(id="991",html="引用的短句",longText=false)
        val parent=post.copy(html="上层微博正文",longText=false,repost=quote)
        val timeline=object:Weibo by api {
            override suspend fun feed(account:Account,group:Group,before:String?)=Page(listOf(parent),null)
        }
        val reader=object:DetailApi by api {
            override suspend fun show(account:Account,id:String)=if(id==quote.id) quote.copy(html="原帖详情") else parent
        }
        val screen=inst.targetContext.resources.displayMetrics
        val dp=screen.density
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var home:HomeModel
                scenario.onActivity { activity ->
                    home=HomeModel(activity.application,timeline,store,reader)
                    activity.setContent { ReaderTheme(home.settings) { ShareApp(home) } }
                }
                fun checkQuote(inset:Float,right:Boolean) {
                    bounds("引用的短句")
                    SystemClock.sleep(500)
                    val label=bounds("引用的短句")
                    assertEquals("引用内容左侧留白",inset+16*dp,label.left.toFloat(),2f)
                    val x=if(right) screen.widthPixels-inset-4*dp else inset+4*dp
                    val start=SystemClock.uptimeMillis()
                    for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                        val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,x,label.exactCenterY(),0)
                        inst.sendPointerSync(event)
                        event.recycle()
                        SystemClock.sleep(45)
                    }
                    bounds("原帖详情")
                    scenario.onActivity {
                        val detail=requireNotNull(home.detail)
                        assertEquals(quote.id,detail.post.id)
                        val frame=requireNotNull(detail.origin).bounds
                        assertEquals(inset,frame.left,1f)
                        assertEquals(screen.widthPixels-inset,frame.right,1f)
                    }
                    SystemClock.sleep(450)
                    tap("返回")
                    assertEquals(label,bounds("引用的短句"))
                }
                checkQuote(12*dp,false)
                scenario.onActivity {
                    home.settings.change(home.settings.config.with(Option.CARDS,false).with(Option.INDENT,true))
                }
                checkQuote(0f,true)
                assertEquals("旧版缩进开关不再改变正文位置",11*dp,bounds("上层微博正文").left.toFloat(),2f)
                tap("上层微博正文")
                bounds("微博正文")
                checkQuote(0f,false)
                scenario.onActivity { home.closePost() }
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun nestedQuotesAndRepostsCaptureDistinctOriginsAndRestoreTheParent() {
        val store=LocalStore(inst.targetContext,"test-$profile")
        store.saveAccounts(listOf(account),account.uid)
        val quoted=post.copy(id="991",html="引用里的原文",longText=false)
        val original=post.copy(repost=quoted,longText=false,html="上层微博正文")
        val reader=object:DetailApi by api {
            override suspend fun show(account:Account,id:String)=when(id) {
                "991" -> quoted
                "712" -> post.copy(id=id,html="转发详情",longText=false)
                else -> original
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {scenario ->
                lateinit var model:HomeModel
                scenario.onActivity { a ->
                    model=HomeModel(a.application,api,store,reader)
                    model.showPost(original)
                    a.setContent { ReaderTheme(model.settings) { ShareApp(model) } }
                }
                fun openAndReturn(label:String,body:String,id:String) {
                    lateinit var parent:DetailModel
                    scenario.onActivity {parent=requireNotNull(model.detail)}
                    val touched=bounds(label)
                    tap(label)
                    bounds(body)
                    scenario.onActivity {
                        assertEquals(id,model.detail?.post?.id)
                        val origin=requireNotNull(model.detail?.origin)
                        assertTrue(origin.visible.top<=touched.centerY() && origin.visible.bottom>=touched.centerY())
                    }
                    tap("返回")
                    // The quote text occurs in both layers. Only the original
                    // author's body proves the child no longer owns the screen.
                    bounds("上层微博正文",true)
                    bounds(label)
                    scenario.onActivity {
                        assertSame(parent,model.detail)
                        assertEquals(original.id,model.detail?.post?.id)
                    }
                }
                bounds("引用里的原文")
                openAndReturn("引用里的原文","引用里的原文","991")
                tap("转发 (1)")
                openAndReturn("单条转发","转发详情","712")
                scenario.onActivity { assertEquals(Section.REPOST,model.detail!!.selected) }
            }
        } finally {
            store.discard(account)
            store.saveAccounts(emptyList(),"")
        }
    }

    @Test fun pinnedTabsFloorAndPagination() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val store = LocalStore(inst.targetContext,"test-$profile")
            store.saveAccounts(listOf(account),account.uid)
            lateinit var model: HomeModel
            try {
                scenario.onActivity {
                    model = HomeModel(it.application,api,store,api)
                    model.showPost(post)
                    it.setContent { androidx.compose.material3.Surface(color=Back) { ShareApp(model) } }
                }
                bounds("完整正文")
                bounds("根评内容")
                tap("选中的回复")
                bounds("查看原微博")
                bounds("共1条回复")
                tap("返回")
                bounds("按热度")
                tap("按热度")
                bounds("按时间")
                val initial = bounds("转发 (1)").top
                scenario.onActivity { model.detail!!.current.list.requestScrollToItem(8) }
                inst.waitForIdleSync()
                for (i in 0..24) {
                    if (bounds("转发 (1)").top < initial) break
                    SystemClock.sleep(100)
                }
                val pinned = bounds("转发 (1)").top
                assertTrue("tabs must be pinned",pinned < initial)
                tap("转发 (1)")
                bounds("单条转发")
                scenario.onActivity {
                    assertEquals(Section.REPOST,model.detail!!.selected)
                }
                assertEquals(pinned,bounds("转发 (1)").top)
                tap("赞 (0)")
                bounds("暂无赞")
                assertEquals(pinned,bounds("赞 (0)").top)
                tap("评论 (21)")
                scenario.onActivity { model.detail!!.current.list.requestScrollToItem(21) }
                bounds("最后一条")
                scenario.onActivity { assertEquals(21,model.detail!!.current.entries.size) }
                tap("说点什么")
                bounds("发评论")
                tap("取消")
                bounds("微博正文")
            } finally {
                scenario.onActivity { model.closePost() }
                store.discard(account)
                store.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun longPhotoStartsAtTopAndScrolls() {
        val file=File.createTempFile("long-photo",".png",inst.targetContext.cacheDir)
        try {
            val bitmap=Bitmap.createBitmap(300,2400,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.BLUE)
            val canvas=android.graphics.Canvas(bitmap)
            val paint=android.graphics.Paint()
            paint.color=android.graphics.Color.RED
            canvas.drawRect(0f,0f,300f,200f,paint)
            paint.color=android.graphics.Color.GREEN
            canvas.drawRect(120f,0f,180f,2400f,paint)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent { Gallery(Preview(List(2){file.absolutePath},0)) { activity.finish() } }
                }
                bounds("1/2")
                val box=bounds("第 1 张图片")
                fun color(x:Float,y:Float,expected:Int) {
                    val shot=automation.takeScreenshot()
                    val actual=shot.getPixel(box.left+(box.width()*x).toInt(),box.top+(box.height()*y).toInt())
                    shot.recycle()
                    assertEquals("pixel at $x,$y",expected,actual)
                }
                SystemClock.sleep(500)
                color(.04f,.12f,android.graphics.Color.RED)
                color(.96f,.12f,android.graphics.Color.RED)
                color(.34f,.5f,android.graphics.Color.BLUE)
                // Spread two fingertips about the center. The green stripe doubles in width.
                val t=SystemClock.uptimeMillis()
                val props=Array(2){ index -> MotionEvent.PointerProperties().apply {
                    id=index
                    toolType=MotionEvent.TOOL_TYPE_FINGER
                } }
                for(i in 0..14) {
                    val action=when(i) {
                        0 -> MotionEvent.ACTION_DOWN
                        1 -> MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        13 -> MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        14 -> MotionEvent.ACTION_UP
                        else -> MotionEvent.ACTION_MOVE
                    }
                    val radius=box.width()*(.1f+.01f*(i-1).coerceIn(0,11))
                    val coords=Array(2){ index -> MotionEvent.PointerCoords().apply {
                        x=box.exactCenterX()+if(index==0) -radius else radius
                        y=box.exactCenterY()
                        pressure=1f
                        size=1f
                    } }
                    val event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,if(i==0 || i==14) 1 else 2,
                        props,coords,0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                    inst.sendPointerSync(event)
                    event.recycle()
                    SystemClock.sleep(16)
                }
                SystemClock.sleep(200)
                color(.34f,.5f,android.graphics.Color.GREEN)
                tapAt(box.exactCenterX(),box.exactCenterY(),2)
                color(.34f,.5f,android.graphics.Color.BLUE)
                fun swipe(horizontal:Boolean) {
                    // Synchronous injection itself can take 40+ ms on the emulator.
                    // Model a consistent 60 Hz swipe for the velocity tracker.
                    val start=SystemClock.uptimeMillis()
                    for(i in 0..16) {
                        val action=when(i) {0 -> MotionEvent.ACTION_DOWN;16 -> MotionEvent.ACTION_UP;else -> MotionEvent.ACTION_MOVE}
                        val fraction=.85f-.7f*i/16f
                        val event=MotionEvent.obtain(start,start+16L*i,action,
                            if(horizontal) box.left+box.width()*fraction else box.exactCenterX(),
                            if(horizontal) box.exactCenterY() else box.exactCenterY()+box.width()*(.25f-.5f*i/16f),0)
                        inst.sendPointerSync(event)
                        event.recycle()
                        SystemClock.sleep(16)
                    }
                }
                // The finger travels half a screen width. Only inertia can move the
                // bottom of the red band (2/3 screen width) above this sample.
                swipe(false)
                SystemClock.sleep(450)
                color(.04f,.1f*box.width()/box.height(),android.graphics.Color.BLUE)
                swipe(true)
                bounds("2/2")
            }
        } finally { file.delete() }
    }

    @Test fun swipeAndClosePreview() {
        val context=inst.targetContext
        val disk=requireNotNull(context.imageLoader.diskCache)
        val files=listOf("first","second").map { File(context.cacheDir,"$profile-$it.jpg") }
        val captures=java.util.concurrent.LinkedBlockingQueue<android.content.Intent>()
        val monitor=object:android.app.Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? {
                if(intent.action!=android.content.Intent.ACTION_CHOOSER) return null
                captures.offer(intent)
                return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED,null)
            }
        }
        inst.addMonitor(monitor)
        try {
            files.forEachIndexed { i,image ->
                val bitmap=Bitmap.createBitmap(48,64,Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(if(i==0) android.graphics.Color.CYAN else android.graphics.Color.rgb(41,102,119))
                image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
                // A file-backed preview avoids the network. Populate its disk snapshot
                // too, including a deliberately misleading .jpg suffix.
                val editor=requireNotNull(disk.openEditor(image.absolutePath))
                disk.fileSystem.write(editor.metadata) {}
                disk.fileSystem.write(editor.data) { write(image.readBytes()) }
                editor.commit()
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent { Gallery(Preview(files.map {it.absolutePath},0)) { activity.finish() } }
                }
                bounds("1/2")
                val box = bounds("第 1 张图片")
                val t = SystemClock.uptimeMillis()
                for (i in 0..16) {
                    val action = when(i) {0 -> MotionEvent.ACTION_DOWN; 16 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE}
                    val event = MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,
                        box.left+box.width()*(.85f-.7f*i/16f),box.exactCenterY(),0)
                    inst.sendPointerSync(event)
                    event.recycle()
                    SystemClock.sleep(16)
                }
                bounds("2/2")
                SystemClock.sleep(400)
                tap("第 2 张图片",800)
                val share=bounds("分享图片",true)
                val save=bounds("保存原图",true)
                val reload=bounds("重新加载原图",true)
                assertNull(find(automation.rootInActiveWindow,"放大查看"))
                assertEquals(share.left,save.left)
                assertEquals(save.left,reload.left)
                assertEquals(48*context.resources.displayMetrics.density,(save.centerY()-share.centerY()).toFloat(),2f)
                assertEquals((save.centerY()-share.centerY()).toFloat(),(reload.centerY()-save.centerY()).toFloat(),1f)
                if(InstrumentationRegistry.getArguments().getString("renderGallery")=="true") {
                    val shot=automation.takeScreenshot()
                    val small=Bitmap.createScaledBitmap(shot,shot.width/2,shot.height/2,true)
                    try {
                        File(context.cacheDir,"gallery-menu.png").outputStream().use {
                            small.compress(Bitmap.CompressFormat.PNG,100,it)
                        }
                    } finally { small.recycle();shot.recycle() }
                }
                tap("分享图片",exact=true)
                val chooser=requireNotNull(captures.poll(5,java.util.concurrent.TimeUnit.SECONDS))
                val action=requireNotNull(androidx.core.content.IntentCompat.getParcelableExtra(
                    chooser,android.content.Intent.EXTRA_INTENT,android.content.Intent::class.java))
                assertEquals(android.content.Intent.ACTION_SEND,action.action)
                assertEquals("image/png",action.type)
                assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,action.flags and
                    (android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                val uri=requireNotNull(action.clipData?.getItemAt(0)?.uri)
                assertEquals(uri,androidx.core.content.IntentCompat.getParcelableExtra(
                    action,android.content.Intent.EXTRA_STREAM,android.net.Uri::class.java))
                assertEquals("content",uri.scheme)
                assertEquals(context.packageName+".postimages",uri.authority)
                try {
                    disk.remove(files[1].absolutePath)
                    val sent=context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    assertArrayEquals(files[1].readBytes(),sent)
                } finally { context.contentResolver.delete(uri,null,null) }
                bounds("2/2")
                // Double tap still zooms. The long-press menu does not vary with the scale.
                tapAt(box.exactCenterX(),box.exactCenterY(),2)
                tap("第 2 张图片",800)
                bounds("分享图片",true)
                assertNull(find(automation.rootInActiveWindow,"恢复大小"))
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                bounds("2/2")
                inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                inst.waitForIdleSync()
                assertTrue(captures.isEmpty())
            }
        } finally {
            inst.removeMonitor(monitor)
            files.forEach { disk.remove(it.absolutePath);it.delete() }
        }
    }
}
