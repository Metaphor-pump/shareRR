package dev.sharerr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProfileModelTest {
    private val account=Account("1","测试","","test")
    private val seed=Person("91","作者","thumb")
    private val local=JSONObject("""{"id":33,"text":"来自时间线"}""").asPost()!!
    private val first=ProfilePage.parse(JSONObject("""{"ok":1,"data":{
        "cards":[{"card_group":[{"mblog":{"id":10,"isTop":1,"text":"置顶"}}]},
            {"mblog":{"id":33,"text":"普通微博"}},{"mblog":{"id":10}}],
        "cardlistInfo":{"since_id":"123"}}}"""))

    private class Delayed : ProfileApi {
        var pageResult=CompletableDeferred<ProfilePage>()
        val requests=mutableListOf<Triple<String,Int,String>>()
        override suspend fun person(account: Account,uid: String)=
            Person(uid,"作者",bio="资料${requests.size}",container="server$uid")
        override suspend fun profilePosts(account: Account,container: String,page: Int,since: String): ProfilePage {
            requests+=Triple(container,page,since)
            return pageResult.await()
        }
        override fun close() {}
    }

    @Test fun publishOnceAndKeepLastCompletePageWhileRefreshing()=runBlocking<Unit> {
        val api=Delayed()
        val model=ProfileModel(seed,account,api,this,listOf(local))
        try {
            yield()
            assertEquals(Triple("server91",1,""),api.requests.single())
            assertTrue(model.initialLoading)
            assertEquals(seed,model.person)
            assertTrue(model.posts.isEmpty())
            api.pageResult.complete(first)
            yield()
            assertFalse(model.initialLoading)
            assertEquals("资料0",model.person.bio)
            assertEquals(seed.face,model.person.face)
            assertEquals(listOf("置顶","普通微博"),model.posts.map { it.html })
            api.pageResult=CompletableDeferred()
            model.fetch(true)
            yield()
            assertTrue(model.refreshing)
            assertEquals("资料0",model.person.bio)
            assertEquals(first.posts,model.posts)
            api.pageResult.completeExceptionally(IllegalStateException())
            yield()
            assertFalse(model.refreshing)
            assertNotNull(model.error)
            assertEquals("资料0",model.person.bio)
            assertEquals(first.posts,model.posts)
            api.pageResult=CompletableDeferred(first)
            model.retry()
            yield()
            assertEquals(Triple("server91",1,""),api.requests.last())
            assertNull(model.error)
            assertEquals("资料2",model.person.bio)
            api.pageResult=CompletableDeferred(ProfilePage(listOf(local,local.copy(id="35")),"0",false))
            model.fetch()
            yield()
            assertEquals(Triple("server91",2,"123"),api.requests.last())
            assertEquals(listOf("10","33","35"),model.posts.map { it.id })
            assertFalse(model.more)
        } finally { model.close() }
    }

    @Test fun useLocalPostsOnlyAfterFailureAndNeverForAValidEmptyProfile()=runBlocking<Unit> {
        val api=Delayed()
        val model=ProfileModel(seed,account,api,this,listOf(local))
        try {
            yield()
            assertTrue(model.posts.isEmpty())
            api.pageResult.completeExceptionally(IllegalStateException())
            yield()
            assertEquals(listOf(local),model.posts)
            assertNotNull(model.error)
            api.pageResult=CompletableDeferred(ProfilePage(emptyList(),"",false))
            model.retry()
            yield()
            assertTrue(model.posts.isEmpty())
            assertNull(model.error)
            assertFalse(model.initialLoading)
        } finally { model.close() }
    }
}
