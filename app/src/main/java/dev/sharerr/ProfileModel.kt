package dev.sharerr

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

interface Destination { fun close() }
interface ProfileApi {
    suspend fun person(account: Account, uid: String): Person
    suspend fun profilePosts(account: Account,container: String,page: Int,since: String): ProfilePage
    fun close()
}

data class Person(
    val uid: String,val name: String,val face: String="",val cover: String="",val bio: String="",
    val verified: String="",val gender: String="",val followers: String="",val followingCount: String="",
    val count: String="",val following: Boolean=false,val mutual: Boolean=false,val container: String="107603$uid",
    val sections:Map<ProfileTab,String> = emptyMap(),val likesContainer:String="",val identity:Identity=Identity.fallback(verified.isNotEmpty())
) {
    companion object {
        fun parse(response: JSONObject, uid: String): Person {
            val data = response.requireSuccess().optJSONObject("data") ?: invalidResponse()
            val u = data.optJSONObject("userInfo") ?: invalidResponse()
            if (u.value("id") != uid) invalidResponse()
            val tabs=data.optJSONObject("tabsInfo")?.optJSONArray("tabs") ?: JSONArray()
            val container = (0 until tabs.length()).mapNotNull { tabs.optJSONObject(it) }
                .firstOrNull { it.value("tab_type")=="weibo" || it.value("title")=="微博" }
                ?.value("containerid")?.takeIf { validContainer.matches(it) } ?: "107603$uid"
            var likesContainer=""
            val sections=buildMap {
                for(i in 0 until tabs.length()) {
                    val t=tabs.optJSONObject(i) ?: continue
                    if((t.value("title") in listOf("赞","点赞","赞过的微博") || t.value("tab_type") in listOf("likes","liked")) &&
                        validContainer.matches(t.value("containerid"))) likesContainer=t.value("containerid")
                    val key=when {
                        t.value("title")=="相册" || t.value("tab_type") in setOf("album","photo","pic") -> ProfileTab.ALBUM
                        t.value("title")=="精选" || t.value("tab_type") in setOf("hot","popular") -> ProfileTab.POPULAR
                        t.value("title")=="视频" || t.value("tab_type")=="video" -> ProfileTab.VIDEO
                        else -> continue
                    }
                    val source=t.value("containerid")
                    if(validContainer.matches(source)) put(key,source)
                }
            }
            fun image(vararg fields: String) = fields.asSequence().map { safeImage(u.value(it)) }
                .firstOrNull(String::isNotEmpty).orEmpty()
            return Person(uid,u.value("screen_name").ifBlank { uid },
                image("avatar_hd","avatar_large","profile_image_url"),image("cover_image_phone","cover_image"),
                u.value("description"),u.value("verified_reason"),when (u.value("gender")) { "m"->"男";"f"->"女";else->"" },
                u.value("followers_count_str").ifBlank { u.value("followers_count") },u.value("follow_count"),
                u.value("statuses_count"),u.flag("following"),u.flag("follow_me"),container,sections,likesContainer,u.identity())
        }
    }
}
internal val validContainer = Regex("[0-9A-Za-z_-]{1,120}")
internal fun profilePath(container: String,page: Int,since: String): String {
    require(container.matches(validContainer) && page>0)
    require(since.isEmpty() || since.matches(validContainer))
    return "/api/container/getIndex?containerid=$container" +
        if (since.isBlank()) "&page=$page" else "&since_id=$since"
}

data class ProfilePage(val posts: List<Post>,val since: String,val more: Boolean,val images:List<Attachment> = emptyList()) {
    companion object {
        fun parse(json: JSONObject): ProfilePage {
            if (json.has("ok") && !json.flag("ok") && listOf("暂无微博","暂无内容","暂无数据","没有更多").any(json.value("msg")::contains))
                return ProfilePage(emptyList(),"",false)
            val data=json.requireSuccess().optJSONObject("data") ?: invalidResponse()
            val cards=data.optJSONArray("cards") ?: invalidResponse()
            val entries=mutableListOf<Post>()
            val images=mutableListOf<Attachment>()
            fun visit(items: JSONArray,depth: Int) {
                for(i in 0 until items.length()) {
                    val item=items.optJSONObject(i) ?: continue
                    item.optJSONObject("mblog")?.asPost()?.let { entries+=it }
                    if(!item.has("mblog")) {
                        val pics=item.optJSONArray("pics") ?: item.optJSONArray("photos")
                        if(pics!=null) for(j in 0 until pics.length()) {
                            val pic=pics.optJSONObject(j) ?: continue
                            if(pic.has("pic_big") && !pic.has("large")) pic.put("large",pic.value("pic_big"))
                            pic.attachment(j)?.takeUnless { it.video }?.let { images+=it }
                        }
                    }
                    if (depth<2) item.optJSONArray("card_group")?.let { visit(it,depth+1) }
                }
            }
            visit(cards,0)
            val info=data.optJSONObject("cardlistInfo")
            val next=info?.value("since_id").orEmpty()
            return ProfilePage(entries.distinctBy { it.id },next.takeIf { it.matches(validContainer) }.orEmpty(),
                (entries.isNotEmpty() || images.isNotEmpty()) && next !in listOf("0","-1"),images.distinctBy {it.large})
        }
    }
}

enum class ProfileTab(val label: String) { ABOUT("关于"), POSTS("微博"), ALBUM("相册"), POPULAR("精选"), VIDEO("视频") }
class ProfileModel(
    val seed: Person, val account: Account, private val api: ProfileApi, owner: CoroutineScope,
    private val known: List<Post>, val origin: androidx.compose.ui.geometry.Rect?=null,
    private val localPin:suspend (List<Post>)->Post?={null},autoLoad:Boolean=true,private val visit:(Person)->Unit={}
): Destination {
    private val jobs=CoroutineScope(owner.coroutineContext + SupervisorJob(owner.coroutineContext.job))
    // The source timeline is not a profile page. It can be missing pinned posts,
    // so publish the profile and the ordered first page as a single snapshot.
    private data class Content(
        val person: Person, val loaded: Boolean, val posts: List<Post>,
        val more: Boolean=false, val page: Int=1, val since: String=""
    )
    private var content by mutableStateOf<Content?>(null)
    val person get()=content?.person ?: seed
    val loaded get()=content?.loaded == true
    val initialLoading get()=content==null
    val posts get()=content?.posts.orEmpty()
    val more get()=content?.more == true
    internal class Panel(val source:String,val dedicated:Boolean) {
        var rows by mutableStateOf(emptyList<Post>())
        var images by mutableStateOf(emptyList<Attachment>())
        var more by mutableStateOf(true)
        var loading by mutableStateOf(false)
        var refreshing by mutableStateOf(false)
        var error by mutableStateOf<String?>(null)
        var page=1
        var cursor=""
    }
    private val panels=mutableStateMapOf<ProfileTab,Panel>()
    internal fun panel(t:ProfileTab)=panels[t]
    internal fun loadPanel(t:ProfileTab,reset:Boolean=false) {
        if(t==ProfileTab.ABOUT || t==ProfileTab.POSTS) {fetch(reset);return}
        val container=person.sections[t]
        val src=container ?: person.container
        val state=panels[t]?.takeIf { it.source==src } ?: Panel(src,container!=null).also {panels[t]=it}
        if(state.loading || !reset && !state.more) return
        state.loading=true
        state.refreshing=reset && state.page>1
        state.error=null
        jobs.launch {
            try {
                var n=if(reset) 1 else state.page
                var since=if(reset) "" else state.cursor
                var rows=if(reset) emptyList() else state.rows
                var photos=if(reset) emptyList() else state.images
                // Skip sparse pages without an unbounded crawl on profiles with no photos.
                for(attempt in 0 until 3) {
                    val page=api.profilePosts(account,src,n,since)
                    ensureActive()
                    val new=page.posts.filter { p -> rows.none { it.id==p.id } && p.id !in deleted }
                    val added=page.images.filter { photo -> photos.none { it.large==photo.large } }
                    rows=rows+new
                    photos=photos+added
                    val more=page.more && (since.isEmpty() || since!=page.since) && (new.isNotEmpty() || added.isNotEmpty())
                    n++
                    since=page.since
                    val matched=when(t) {
                        ProfileTab.VIDEO -> new.any(Group.VIDEO::accepts)
                        ProfileTab.ALBUM -> added.isNotEmpty() || new.any { p -> p.media.any { !it.video } || p.repost?.media?.any { !it.video }==true }
                        else -> true
                    }
                    if(!more || matched || attempt==2) {
                        state.rows=rows.filterNot { it.id in deleted }.map(::mirror)
                        state.images=photos
                        state.more=more
                        state.page=n
                        state.cursor=since
                        break
                    }
                }
            } catch(cancel:CancellationException) {throw cancel}
              catch(_:Exception) {state.error=t.label+"加载失败"}
              finally {state.loading=false;state.refreshing=false}
        }
    }
    private val deleted=mutableSetOf<String>()
    internal var pinned by mutableStateOf<Post?>(null)
    private val updates=mutableMapOf<String,Post>()
    internal fun removePost(id:String) {
        if(pinned?.id==id) pinned=null
        deleted+=id
        panels.values.forEach { state -> state.rows=state.rows.filterNot {it.id==id} }
        content=content?.let { old -> old.copy(posts=old.posts.filterNot { it.id==id }) } }
    internal fun reflect(post:Post) {
        pinned=pinned?.synced(post)
        updates[post.id]=post
        panels.values.forEach { state -> state.rows=state.rows.map { it.synced(post) } }
        content=content?.let { it.copy(posts=it.posts.map { row -> row.synced(post) }) }
    }
    private fun mirror(row:Post):Post {
        val updated=updates[row.id]?.let(row::synced) ?: row
        return updates[row.repost?.id]?.let(updated::synced) ?: updated
    }
    var tab by mutableStateOf(ProfileTab.POSTS)
    var group by mutableStateOf(Group.ALL)
    val header=androidx.compose.foundation.ScrollState(0)
    val lists=ProfileTab.entries.associateWith { LazyListState() }
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var retryFromStart=false
    val refreshing get()=busy && !initialLoading && retryFromStart

    private var nextRefresh:((Person)->Unit)?=null
    internal fun afterWeb(fresh:(Person)->Unit) {
        nextRefresh=fresh
        fetch(true)
    }
    init { if(autoLoad) fetch(true) }
    fun fetch(reset: Boolean=false) {
        if (busy || (!reset && !more)) return
        val onFresh=if(reset) nextRefresh.also { nextRefresh=null } else null
        val current=content
        busy=true
        retryFromStart=reset
        jobs.launch {
            var author=person
            var hasInfo=loaded
            var warning: String?=null
            try {
                if (reset) {
                    try {
                        val fresh=api.person(account,seed.uid)
                        ensureActive()
                        if(fresh.uid!=seed.uid) invalidResponse()
                        author=if (fresh.face.isBlank()) fresh.copy(face=author.face) else fresh
                        hasInfo=true
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { warning="个人资料加载失败" }
                }
                ensureActive()
                val previous=current.takeUnless { reset }
                val n=previous?.page ?: 1
                val token=previous?.since.orEmpty()
                val data=api.profilePosts(account,author.container,n,token)
                ensureActive()
                val existing=previous?.posts.orEmpty()
                val merged=(existing+data.posts).distinctBy { it.id }.filterNot { it.id in deleted }
                val canLoadMore=data.more && merged.size>existing.size && (token.isEmpty() || token!=data.since)
                if(reset) pinned=try {localPin(merged)?.let(::mirror)}
                    catch(cancel:CancellationException){throw cancel}
                    catch(_:Exception){null}
                content=Content(author,hasInfo,merged.map(::mirror),canLoadMore,n+1,data.since)
                error=warning
                if(warning==null) onFresh?.invoke(author)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                ensureActive()
                // A failed refresh keeps the complete old page and its pagination cursor.
                if (current==null) content=Content(author,hasInfo,known.map(::mirror))
                error=(e as? RemoteIssue)?.message ?: "个人微博加载失败"
            } finally {
                if(current==null && isActive) visit(person)
                busy=false
                if(isActive && nextRefresh!=null) fetch(true)
            }
        }
    }
    internal fun setFollowed(next:Boolean) {
        content=content?.let { it.copy(person=it.person.copy(following=next)) }
    }
    fun retry() = fetch(retryFromStart)
    override fun close() { jobs.cancel() }
}
