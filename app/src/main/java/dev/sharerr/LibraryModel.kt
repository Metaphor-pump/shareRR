package dev.sharerr

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

enum class Shelf(val label:String) {
    FAVORITES("我收藏的微博"),LIKES("我的点赞"),HISTORY("浏览历史"),VISITORS("经常访问"),
    FOLLOWS("关注列表"),FANS("粉丝列表"),HOT("热门微博"),CIRCLE("好友圈"),NEARBY("附近的微博"),
    TOPIC("话题主页"),SUPER("超话社区"),SPECIAL("特别关注"),UNREAD("未读微博"),USER_SEARCH("搜索微博"),EDITS("编辑记录"),PLACE("地点")
}
data class LibraryQuery(val kind:Shelf,val uid:String="",val title:String="",val page:Int=1,
                                  val cursor:String="",val coords:Pair<Double,Double>?=null,val topicId:String="",val keyword:String="",val groupId:String="",
                                  val place:PostPlace?=null) {
    fun path(account:Account):String {
        require(page>0 && (uid.isEmpty() || uid.matches(digits)))
        val self=account.uid==uid || uid.isBlank()
        fun container(id:String)="/api/container/getIndex?containerid="+URLEncoder.encode(id,"UTF-8")+"&openApp=0&page=$page"+
            if(cursor.isEmpty()) "" else "&since_id="+URLEncoder.encode(cursor,"UTF-8")
        fun feed(type:String)="/feed/"+type+(if(cursor.isBlank()) "" else "?max_id="+cursor.also { require(it.matches(digits)) })
        return when(kind) {
            Shelf.FAVORITES -> container("230259")
            Shelf.LIKES -> if(self) "/api/likes/byme?page=$page" else container(topicId.also { require(validContainer.matches(it)) })
            Shelf.FOLLOWS -> container(when {
                groupId.isNotEmpty() -> {
                    require(self && groupId.matches(digits))
                    "231093_-_selfgroupfollow_-_$groupId"
                }
                self -> "231093_-_selffollowed"
                else -> "231051_-_followers_-_$uid"
            })
            Shelf.FANS -> container(if(self) "231016_-_selffans" else "231051_-_fans_-_$uid")
            Shelf.HOT -> container("102803")
            Shelf.PLACE -> container(requireNotNull(place).container.also { require(it.matches(placeContainer)) })
            Shelf.NEARBY -> {
                val (lat,lon)=requireNotNull(coords)
                require(lat in -90.0..90.0 && lon in -180.0..180.0)
                container("102803_2222")+"&lat=$lat&lon=$lon"
            }
            Shelf.CIRCLE -> feed("circle")
            Shelf.UNREAD,Shelf.SPECIAL -> feed("friends")
            Shelf.TOPIC -> when {
                keyword.isNotBlank() -> SearchRequest(searchTerm("#"+title.trim('#')+"# "+keyword.takeUnless {it=="#"}.orEmpty()),SearchKind.ALL,SearchCursor(page,cursor)).path()
                topicId.startsWith("100808") && topicId.matches(validContainer) -> container(topicId)
                else -> "/api/container/getIndex?type=topic&value="+URLEncoder.encode(searchTerm(title).trim('#'),"UTF-8")+
                    "&page=$page"+if(cursor.isEmpty()) "" else "&since_id="+URLEncoder.encode(cursor,"UTF-8")
            }
            Shelf.SUPER -> container("100803_-_followsuper")
            Shelf.EDITS -> container("231440_-_"+uid)
            Shelf.USER_SEARCH -> container("107603$uid")
            Shelf.HISTORY,Shelf.VISITORS -> error("Local list")
        }
    }
}
interface LibraryApi {
    suspend fun library(account:Account,query:LibraryQuery):JSONObject
    suspend fun memberships(account:Account,uid:String):JSONObject
    suspend fun createGroup(account:Account,name:String):String? = error("Group creation unavailable")
}

internal data class LibraryResult(val rows:List<SearchHit>,val hasNext:Boolean,val token:String,val description:String="",
    val title:String="",val background:String="",val topicId:String="") {
    companion object {
        fun parse(json:JSONObject,query:LibraryQuery):LibraryResult {
            if(json.has("ok") && !json.flag("ok") && listOf("暂无","没有更多","还没有").any(json.value("msg")::contains))
                return LibraryResult(emptyList(),false,"")
            val data=json.requireSuccess().optJSONObject("data") ?: json
            val header=data.optJSONObject("pageInfo") ?: data.optJSONObject("cardlistInfo")
            val items=data.optJSONArray("cards") ?: data.optJSONArray("statuses") ?: data.optJSONArray("users")
                ?: data.optJSONArray("list") ?: if(data.optInt("total",-1)==0 || header!=null && query.kind in setOf(Shelf.TOPIC,Shelf.PLACE)) JSONArray() else invalidResponse()
            val hits=mutableListOf<SearchHit>()
            val users=query.kind in listOf(Shelf.FANS,Shelf.FOLLOWS)
            fun walk(array:JSONArray?,depth:Int) {
                if(array==null || depth>6) return
                for(i in 0 until array.length()) {
                    val node=array.optJSONObject(i) ?: continue
                    val post=node.optJSONObject("mblog") ?: node.optJSONObject("status")
                        ?: node.takeIf { !users && it.has("user") && (it.has("text") || it.has("text_raw")) }
                    if(users) FoundUser.parse(node)?.let { hits+=it }
                    else if(post!=null) post.asPost()?.let {
                        hits+=FoundPost(if(query.kind==Shelf.FAVORITES) it.copy(favorited=true) else it)
                    } else if(query.kind==Shelf.SUPER || query.kind==Shelf.TOPIC) {
                        val name=node.value("title_sub").ifBlank { node.value("title") }.replace(Regex("<[^>]+>"),"")
                        if(name.isNotBlank() && (node.has("scheme") || name.startsWith('#')))
                            hits+=FoundTopic(name,safeImage(node.value("pic")),node.value("desc1"),node.value("desc2"),topicContainer(node))
                    }
                    walk(node.optJSONArray("card_group"),depth+1)
                    if(users) walk(node.optJSONArray("users"),depth+1)
                }
            }
            walk(items,0)
            val info=data.optJSONObject("cardlistInfo") ?: header
            val raw=info?.value("since_id").orEmpty().ifBlank { data.value("max_id") }
            val total=info?.optInt("total",-1) ?: data.optInt("total",-1)
            val pages=data.optInt("maxPage",0)
            val more=hits.isNotEmpty() && raw !in listOf("0","-1") &&
                (raw.isBlank() || raw!=query.cursor) && (pages<=0 || query.page<pages) &&
                !(query.page==1 && hits.size>=total && total>0)
            if(query.kind!=Shelf.PLACE && hits.isEmpty() && items.length()>0 && total!=0 && (0 until items.length()).none {
                items.optJSONObject(it)?.optInt("card_type") in listOf(6,58)
            }) invalidResponse()
            return LibraryResult(hits.distinctBy { it.key },more,raw.take(512),
                header?.value("desc").orEmpty().ifBlank {header?.value("description").orEmpty()},
                header?.value("title").orEmpty(),safeImage(header?.value("portrait").orEmpty()),
                header?.let(::topicContainer).orEmpty())
        }
    }
}

internal class LibraryModel(val base:LibraryQuery,val account:Account,private val history:BrowseHistory,
    private val api:LibraryApi?,owner:CoroutineScope,private val flags:ReadingFlags,autoLoad:Boolean=true):Destination {
    val kind=base.kind
    val title=base.title.ifBlank { kind.label }
    val list=LazyListState()
    val local=kind==Shelf.HISTORY || kind==Shelf.VISITORS
    var rows by mutableStateOf<List<SearchHit>>(emptyList())
        private set
    var input by mutableStateOf("")
    var scanPages by mutableIntStateOf(0)
        private set
    fun findOlder() {
        if(kind!=Shelf.USER_SEARCH || loading || input.isBlank()) return
        scanPages=4
        fetch()
    }
    var topicId by mutableStateOf(base.topicId)
    var description by mutableStateOf("")
    var portrait by mutableStateOf("")
    var keyword by mutableStateOf("")
        private set
    fun searchTopic() {
        if(kind!=Shelf.TOPIC) return
        keyword=searchTerm(input)
        list.requestScrollToItem(0)
        fetch(true)
    }
    val webTopic get()=if(topicId.isNotEmpty() && topicId.matches(validContainer)) "p/"+topicId
        else "k/"+URLEncoder.encode(title.trim('#'),"UTF-8").replace("+","%20")
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var more by mutableStateOf(true)
        private set
    var coords by mutableStateOf(base.coords)
    private var request=base
    private var job:Job?=null
    private val scope=CoroutineScope(owner.coroutineContext+SupervisorJob(owner.coroutineContext.job))
    val visible get()=rows.filter { hit ->
        when(hit) {
            is FoundPost -> (kind!=Shelf.SPECIAL || flags.special.contains(hit.post.authorId)) &&
                (kind!=Shelf.UNREAD || !flags.seen(hit.post.id)) &&
                (kind==Shelf.TOPIC || input.isBlank() || (plain(hit.post.html)+" "+hit.post.author+" "+plain(hit.post.repost?.html.orEmpty())).contains(input.trim(),true))
            is FoundUser -> hit.name.contains(input.trim(),true) || hit.id.contains(input.trim())
            is FoundTopic -> hit.title.contains(input.trim(),true)
        }
    }
    var started by mutableStateOf(false)
        private set
    init { if(autoLoad && (kind!=Shelf.NEARBY || coords!=null)) fetch(true) }
    fun fetch(reset:Boolean=false) {
        if(!reset && (loading || !more)) return
        started=true
        job?.cancel()
        if(reset) {scanPages=0;request=base.copy(coords=coords,keyword=keyword)}
        loading=true
        error=null
        job=scope.launch {
            try {
                val page=if(local) LibraryResult(history.results(account.uid,kind==Shelf.VISITORS,""),false,"")
                    else {
                        suspend fun read(q:LibraryQuery):LibraryResult {
                            val response=api?.library(account,q) ?: invalidResponse()
                            return withContext(Dispatchers.Default) { LibraryResult.parse(response,q) }
                        }
                        try {read(request)}
                        catch(cancel:CancellationException) {throw cancel}
                        catch(e:Exception) {
                            if(kind!=Shelf.TOPIC || request.keyword.isNotBlank() || request.topicId.isNotBlank() ||
                                (e as? RemoteIssue)?.kind==RemoteIssue.Kind.EXPIRED) throw e
                            request=request.copy(keyword="#")
                            read(request)
                        }
                    }
                ensureActive()
                if((kind==Shelf.TOPIC || kind==Shelf.PLACE) && reset && keyword.isBlank()) {
                    description=page.description
                    portrait=page.background
                    if(page.topicId.isNotBlank()) topicId=page.topicId
                }
                val matched=if(scanPages>0) visible.size else 0
                val previous=if(reset) emptyList() else rows
                val fresh=(previous+page.rows).distinctBy { it.key }
                more=page.hasNext && fresh.size>previous.size
                rows=fresh
                request=request.copy(page=request.page+1,cursor=page.token)
                if(scanPages>0 && (!more || input.isBlank() || visible.size>matched)) scanPages=0
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { scanPages=0;error=(e as? RemoteIssue)?.message ?: "读取失败，请稍后重试" }
            finally { if(isActive) {
                loading=false
                if(scanPages>0 && --scanPages>0) scope.launch { delay(250);if(scanPages>0 && !loading) fetch() }
            } }
        }
    }
    fun removeHistory(item:SearchHit?=null) {
        if(!local) return
        scope.launch {
            val type=if(kind==Shelf.VISITORS) "user" else "post"
            runCatching { history.clear(account.uid,type,item?.key?.substringAfter('-')).await() }
                .onSuccess { fetch(true) }.onFailure { error="清理失败，请重试" }
        }
    }
    fun update(post:Post,deleted:Boolean=false) {
        rows=rows.mapNotNull { hit ->
            if(hit !is FoundPost) hit
            else if(hit.post.id==post.id && (deleted || (kind==Shelf.FAVORITES && !post.favorited))) null
            else FoundPost(hit.post.synced(post))
        }
    }
    fun follow(uid:String,value:Boolean) {
        rows=rows.mapNotNull { if(it !is FoundUser || it.id!=uid) it
            else if(kind==Shelf.FOLLOWS && !value && base.uid in listOf("",account.uid)) null
            else it.copy(following=value) }
    }
    override fun close() { scope.cancel() }
}
