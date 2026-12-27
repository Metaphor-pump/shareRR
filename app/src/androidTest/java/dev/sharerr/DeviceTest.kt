package dev.sharerr

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val store = LocalStore(app,"test-accounts")
    private val profile = "rr_" + UUID.randomUUID()
    private val other = "rr_" + UUID.randomUUID()

    @Test fun guestIsNotLoggedIn() = runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            Assume.assumeTrue(BrowserProfiles.multiple)
            val client = WeiboWeb(app)
            try {
                client.check(profile)
                fail("Unexpected signed-in state")
            } catch (e: RemoteIssue) {
                assertEquals(RemoteIssue.Kind.EXPIRED, e.kind)
            } finally {
                client.close()
                BrowserProfiles.forget(profile)
            }
        }
    }

    @Test fun localRulesAndCacheIsolation() {
        val prefs=PreferenceStore(app,"test-$profile")
        val rule=Rule(Kind.SOURCE,"示例设备")
        prefs.select("910001")
        prefs.updateRules(listOf(rule,rule))
        prefs.select("910002")
        assertTrue(prefs.rules.isEmpty())
        val reopened=PreferenceStore(app,"test-$profile")
        reopened.select("910001")
        assertEquals(listOf(rule),reopened.rules)
        val timeline=Timeline().merge(Page.parse(JSONObject("""{"data":{"statuses":[{"id":"101"}]}}""")),false)
        val group=Group.parse(org.json.JSONArray("""[{"gid":678,"name":"测试分组"}]""")).single()
        val user=Account("910001","甲","",profile)
        val second=Account("910002","乙","",other)
        val isolated=LocalStore(app,"test-$profile")
        try {
            isolated.saveAccounts(listOf(user,second),user.uid)
            isolated.groups(user.uid,listOf(group))
            isolated.group(user.uid,group)
            isolated.anchor(user.uid,group,Anchor("101",74))
            isolated.save(profile,timeline)
            isolated.save(profile,timeline,group)
            isolated.save(other,timeline)
            assertTrue(isolated.bytes(profile)>0)
            isolated.clearCache(profile)
            assertEquals(0L,isolated.bytes(profile))
            assertEquals(timeline,isolated.load(other))
            assertEquals(2,isolated.accounts().size)
            assertEquals(Anchor("101",74),isolated.anchor(user.uid,group))
            assertEquals(group,isolated.group(user.uid))
            assertEquals(listOf(rule),reopened.rules)
            reopened.forget(user.uid)
            assertTrue(reopened.rules.isEmpty())
        } finally {
            isolated.discard(user)
            isolated.discard(second)
            isolated.saveAccounts(emptyList(),"")
        }
    }

    @Test fun cacheSurvivesAndAccountsDoNotMix() {
        val p = Page.parse(JSONObject("""{"data":{"statuses":[{"id":"68","text":"一条微博"}]}}"""))
        val value = Timeline().merge(p,false)
        val a = Account("99900000000001","测试","",profile)
        store.save(profile,value)
        store.anchor(a.uid,Group.ALL,Anchor("68",47))
        val reopened = LocalStore(app,"test-accounts")
        assertEquals(value,reopened.load(profile))
        assertEquals(Anchor("68",47),reopened.anchor(a.uid,Group.ALL))
        assertEquals(Anchor(),reopened.anchor(a.uid,Group.ORIGINAL))
        assertTrue(reopened.load(other).posts.isEmpty())
        val group = Group.parse(org.json.JSONArray("""[{"gid":456,"name":"自定义"}]""")).single()
        store.groups(a.uid,listOf(group))
        store.group(a.uid,group)
        assertEquals(group,reopened.group(a.uid))
        assertTrue(reopened.load(profile,group).posts.isEmpty())
        store.save(profile,value,group)
        assertEquals(value,reopened.load(profile,group))
        store.discard(a)
        assertTrue(reopened.load(profile,group).posts.isEmpty())
        assertEquals(Group.ALL,reopened.group(a.uid))
        assertTrue(reopened.load(profile).posts.isEmpty())
    }

    @Test fun openingResolvesRemovedGroupBeforePublishingAndKeepsSavedOffset()=runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val a=Account("50","测试","",profile)
            val cache=LocalStore(app,"test-$profile")
            val gone=Group.parse(org.json.JSONArray("""[{"gid":"128","name":"已撤销的分组"}]""")).single()
            val rows=Page.parse(JSONObject("""{"data":{"statuses":[{"id":"81"},{"id":"82"},{"id":"83"}]}}""")).posts
            cache.saveAccounts(listOf(a),a.uid)
            cache.groups(a.uid,listOf(gone))
            cache.group(a.uid,gone)
            // The saved group has no local page, so its removal can be checked online.
            cache.save(profile,Timeline(rows.drop(1)),Group.ALL)
            cache.anchor(a.uid,Group.ALL,Anchor("83",39))
            val pending=CompletableDeferred<Unit>()
            val started=CompletableDeferred<Unit>()
            val server=object:Weibo {
                override suspend fun check(profile:String)=a.uid
                override suspend fun account(profile:String,uid:String)=a
                override suspend fun groups(profile:String):List<Group> {
                    started.complete(Unit)
                    pending.await()
                    return emptyList()
                }
                override suspend fun feed(account:Account,group:Group,before:String?):Page =
                    throw AssertionError("已删除的分组和有阅读位置的缓存都不应发起刷新")
                override fun close() {}
            }
            try {
                val model=HomeModel(app,server,cache)
                withTimeout(5000) {started.await()}
                assertTrue(model.loading)
                assertTrue(model.timeline.posts.isEmpty())
                pending.complete(Unit)
                withTimeout(5000) {while(model.loading) delay(10)}
                assertEquals(Group.ALL,model.group)
                assertEquals(Group.ALL,cache.group(a.uid))
                assertEquals(rows.drop(1),model.timeline.posts)
                assertEquals(Anchor("83",39),cache.anchor(a.uid,Group.ALL))
                assertNull(model.issue)
            } finally {
                pending.cancel()
                cache.discard(a)
                cache.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun cachedOpeningAtTopIsOfflineUntilManualRefresh()=runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val a=Account("50","测试","",profile)
            val cache=LocalStore(app,"test-$profile")
            val row=Page.parse(JSONObject("""{"data":{"statuses":[{"id":"50","text":"离线缓存"}]}}""")).posts.single()
            val old=Timeline(listOf(row),"49",false)
            cache.saveAccounts(listOf(a),a.uid)
            cache.save(profile,old)
            cache.anchor(a.uid,Group.ALL,Anchor(row.id,0))
            var calls=0
            var checks=0
            val server=object:Weibo {
                override suspend fun check(profile:String):String { checks++;return a.uid }
                override suspend fun account(profile:String,uid:String)=a
                override suspend fun groups(profile:String):List<Group> = throw AssertionError("缓存启动不应同步分组")
                override suspend fun feed(account:Account,group:Group,before:String?):Page {
                    calls++
                    if(calls==1) throw RemoteIssue(RemoteIssue.Kind.NETWORK,"模拟断网")
                    return Page(listOf(row.copy(html="手动刷新成功")),null)
                }
                override fun close() {}
            }
            try {
                val model=HomeModel(app,server,cache)
                suspend fun ready()=withTimeout(5000) {while(model.loading) delay(10)}
                ready()
                assertEquals(old,model.timeline)
                assertNull(model.issue)
                assertFalse(model.firstFeed.presented)
                assertFalse(model.verified)
                assertEquals(0,checks)
                assertEquals(0,calls)
                assertEquals(Anchor(row.id,0),model.anchor(a.uid,Group.ALL))
                model.firstFeed.present()
                model.refresh()
                ready()
                assertEquals(RemoteIssue.Kind.NETWORK,model.issue?.kind)
                assertEquals(1,checks)
                assertEquals(old,cache.load(profile))
                model.select(a)
                ready()
                assertEquals(old,model.timeline)
                assertEquals(1,checks)
                assertEquals(1,calls)
                assertNull(model.issue)
                val opening=model.firstFeed
                assertFalse(opening.presented)
                opening.present()
                model.refresh()
                ready()
                assertEquals(2,checks)
                assertTrue(model.firstFeed.presented)
                assertSame(opening,model.firstFeed)
                assertEquals("手动刷新成功",model.timeline.posts.single().html)
                assertEquals(2,calls)
            } finally {
                cache.discard(a)
                cache.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun emptyCachedGroupOpensOfflineAndRefreshChecksIdentity()=runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val a=Account("101","甲","",profile)
            val cache=LocalStore(app,"test-$profile")
            val group=Group.parse(org.json.JSONArray("""[{"gid":11,"name":"空组"}]""")).single()
            var checks=0
            val server=object:Weibo {
                override suspend fun check(profile:String):String { checks++;return "102" }
                override suspend fun account(profile:String,uid:String)=a
                override suspend fun groups(profile:String):List<Group> = throw AssertionError("不应同步分组")
                override suspend fun feed(account:Account,group:Group,before:String?):Page =
                    throw AssertionError("不应获取其他账号的内容")
                override fun close() {}
            }
            try {
                cache.saveAccounts(listOf(a),a.uid)
                cache.groups(a.uid,listOf(group))
                cache.group(a.uid,group)
                cache.save(profile,Timeline(end=true),group)
                val model=HomeModel(app,server,cache)
                suspend fun ready()=withTimeout(5000) {while(model.loading) delay(10)}
                ready()
                assertEquals(0,checks)
                assertEquals(group,model.group)
                assertTrue(model.timeline.end)
                assertFalse(model.firstFeed.presented)
                assertNull(model.issue)
                model.refresh()
                ready()
                assertEquals(1,checks)
                assertEquals(RemoteIssue.Kind.EXPIRED,model.issue?.kind)
                assertEquals(Timeline(end=true),cache.load(profile,group))
            } finally {
                cache.discard(a)
                cache.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun groupSwitchUsesDiskThenMemoryAndOnlyFetchesMissingPages()=runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val a=Account("101","甲","",profile)
            val b=Account("102","乙","",other)
            val cache=LocalStore(app,"test-$profile")
            val groups=Group.parse(org.json.JSONArray("""[{"gid":11,"name":"顶部"},{"gid":12,"name":"空组"},{"gid":13,"name":"新组"}]"""))
            val (top,empty,fresh)=groups
            val row=JSONObject("""{"id":"56","text":"磁盘缓存"}""").asPost()!!
            val checks=mutableListOf<String>()
            val calls=mutableListOf<Pair<Group,String?>>()
            val server=object:Weibo {
                override suspend fun check(profile:String):String {
                    checks+=profile
                    return if(profile==a.profile) a.uid else b.uid
                }
                override suspend fun account(profile:String,uid:String)=if(uid==a.uid) a else b
                override suspend fun groups(profile:String)=groups
                override suspend fun feed(account:Account,group:Group,before:String?):Page {
                    calls+=group to before
                    val id=before ?: account.uid
                    return Page(listOf(row.copy(id=id,html="联网"+calls.size)),if(before==null) "88" else null)
                }
                override fun close() {}
            }
            try {
                cache.saveAccounts(listOf(a,b),a.uid)
                cache.save(profile,Timeline(listOf(row),"55"),top)
                cache.anchor(a.uid,top,Anchor(row.id,0))
                cache.save(profile,Timeline(end=true),empty)
                val model=HomeModel(app,server,cache)
                suspend fun ready() {
                    withTimeout(5000) { while(model.loading) delay(5) }
                    assertNull(model.issue)
                }
                ready()
                assertEquals(listOf(Group.ALL to null),calls)
                calls.clear()
                model.choose(top)
                ready()
                assertEquals(row,model.timeline.posts.single())
                assertEquals(Anchor(row.id,0),model.anchor(a.uid,top))
                model.choose(empty)
                ready()
                assertEquals(empty,model.group)
                assertTrue(model.timeline.end)
                model.reflect(row.copy(liked=true))
                model.choose(top)
                assertFalse(model.loading)
                assertEquals(top,model.group)
                assertTrue(model.timeline.posts.single().liked)
                model.choose(Group.ORIGINAL)
                assertEquals(Group.ORIGINAL,model.group)
                assertEquals(a.uid,model.timeline.posts.single().id)
                model.choose(Group.ALL)
                model.choose(empty)
                assertEquals(empty,model.group)
                assertTrue(calls.isEmpty())
                assertEquals(listOf(profile),checks)

                model.choose(fresh)
                ready()
                assertEquals(listOf(fresh to null),calls)
                model.refresh()
                ready()
                model.refresh(true)
                ready()
                model.choose(top)
                model.choose(fresh)
                assertFalse(model.loading)
                assertEquals(listOf("联网2","联网3"),model.timeline.posts.map { it.html })
                assertEquals(listOf(fresh to null,fresh to null,fresh to "88"),calls)
                assertEquals(listOf(profile),checks)

                model.select(b)
                ready()
                model.choose(top)
                ready()
                assertEquals(b.uid,model.timeline.posts.single().id)
                assertEquals(listOf(profile,other),checks)
                assertEquals(listOf(Group.ALL to null,top to null),calls.takeLast(2))
                model.cacheSize(CacheKind.FEED,true)
                model.choose(Group.ALL)
                ready()
                model.cacheSize(CacheKind.FEED,true)
                model.choose(Group.ORIGINAL)
                ready()
                assertEquals(listOf(Group.ALL to null,Group.ORIGINAL to null),calls.takeLast(2))
            } finally {
                cache.discard(a)
                cache.discard(b)
                cache.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun coldGroupSwitchPreservesFeedAndRejectsLatePages()=runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val a=Account("50","测试","",profile)
            val cache=LocalStore(app,"test-$profile")
            val custom=Group.parse(org.json.JSONArray("""[{"gid":21,"name":"甲"},{"gid":22,"name":"乙"},{"gid":23,"name":"丙"}]"""))
            val first=Page.parse(JSONObject("""{"data":{"statuses":[{"id":"50"},{"id":"51"}]}}"""))
            val second=Page.parse(JSONObject("""{"data":{"statuses":[{"id":"50","text":"第二组的内容"}]}}"""))
            val started=CompletableDeferred<Unit>()
            val slow=CompletableDeferred<Page>()
            var fail=true
            val server=object : Weibo {
                override suspend fun check(profile: String)=a.uid
                override suspend fun account(profile: String,uid: String)=a
                override suspend fun groups(profile: String)=custom
                override fun close() {}
                override suspend fun feed(account: Account,group: Group,before: String?): Page =
                    when(group) {
                        custom[0] -> {
                            started.complete(Unit)
                            withContext(NonCancellable) { slow.await() }
                        }
                        custom[1] -> second
                        custom[2] -> if(fail) error("模拟网络失败") else Page(emptyList(),null)
                        else -> first
                    }
            }
            try {
                cache.saveAccounts(listOf(a),a.uid)
                val model=HomeModel(app,server,cache)
                suspend fun ready() { withTimeout(5000) { while(model.loading) delay(15) } }
                ready()
                model.choose(custom[0])
                withTimeout(5000) { started.await() }
                assertEquals(custom[0],model.switchingTo)
                assertEquals(Group.ALL,model.group)
                assertEquals(first.posts,model.timeline.posts)
                assertEquals(Group.ALL,cache.group(a.uid))
                model.choose(custom[1])
                ready()
                slow.complete(first)
                delay(100)
                assertEquals(custom[1],model.group)
                assertEquals(second.posts,model.timeline.posts)
                assertEquals(custom[1],cache.group(a.uid))
                assertTrue(cache.load(a.profile,custom[0]).posts.isEmpty())
                model.choose(custom[2])
                ready()
                assertEquals(custom[1],model.group)
                assertEquals(second.posts,model.timeline.posts)
                assertEquals(custom[2],model.failedGroup)
                assertNull(model.switchingTo)
                fail=false
                model.retryFeed()
                ready()
                assertEquals(custom[2],model.group)
                assertTrue(model.timeline.posts.isEmpty())
                assertTrue(model.timeline.end)
                assertNull(model.failedGroup)
                assertNull(model.issue)
            } finally {
                slow.complete(first)
                cache.discard(a)
                cache.saveAccounts(emptyList(),"")
            }
        }
    }

    @Test fun lateResponseCannotReplaceNewAccount() = runBlocking<Unit> {
        withContext(Dispatchers.Main) {
            val a = Account("101","甲","",profile)
            val b = Account("102","乙","",other)
            val waiting = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val network = object: Weibo {
                override suspend fun check(profile: String) = if (profile == a.profile) a.uid else b.uid
                override suspend fun account(profile: String, uid: String) = if (uid == a.uid) a else b
                override suspend fun groups(profile: String) = emptyList<Group>()
                override suspend fun feed(account: Account,group: Group,before: String?): Page {
                    if (account == a) {
                        waiting.complete(Unit)
                        withContext(NonCancellable) { release.await() }
                    }
                    return Page.parse(JSONObject("""{"data":{"statuses":[{"id":"${account.uid}"}]}}"""))
                }
                override fun close() {}
            }
            try {
                store.saveAccounts(listOf(a,b),a.uid)
                val model = HomeModel(app,network,store)
                withTimeout(5000) { waiting.await() }
                model.select(b)
                withTimeout(5000) { while (model.loading) delay(20) }
                release.complete(Unit)
                delay(100)
                assertEquals(b.uid,model.timeline.posts.single().id)
                assertEquals(b.uid,store.active)
                assertTrue(store.load(a.profile).posts.isEmpty())
                assertEquals(b.uid,store.load(b.profile).posts.single().id)
            } finally {
                release.complete(Unit)
                store.saveAccounts(emptyList(),"")
                store.discard(a)
                store.discard(b)
                if (BrowserProfiles.multiple) {
                    BrowserProfiles.forget(profile)
                    BrowserProfiles.forget(other)
                }
            }
        }
    }
}
