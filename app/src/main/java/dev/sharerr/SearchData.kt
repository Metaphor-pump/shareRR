package dev.sharerr

import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

enum class SearchKind(val label: String,val code: Int) {
    ALL("综合",1), LIVE("实时",61), USERS("用户",3), IMAGES("图片",63),
    VIDEO("视频",64), FOLLOWING("关注",62), POPULAR("热门",60), TOPICS("话题",38)
}

private fun encoded(value: String)=URLEncoder.encode(value,"UTF-8").replace("+","%20")
internal fun searchTerm(value: String)=value.trim().replace(Regex("[\r\n\t]+")," ").take(120).trim()
private fun String.cleanLabel()=replace(Regex("<[^>]*>"),"").replace("&amp;","&").trim()
internal fun suggestionPath(word: String)="/api/search/suggest?keyword="+encoded(searchTerm(word))
internal const val HOT_CONTAINER="106003type=25&t=3&disable_hot=1&filter_type=realtimehot"
internal fun hotPath(compact: Boolean=false)="/api/container/getIndex?containerid="+encoded(if(compact) "106003type=1" else HOT_CONTAINER)
internal fun hotWeb()="p/index?containerid="+encoded(HOT_CONTAINER)

data class SearchCursor(val page: Int=1,val since: String="") {
    init { require(page>0 && since.length<=512) }
}

data class SearchRequest(val term: String,val kind: SearchKind,val cursor: SearchCursor=SearchCursor(),val refinement:SearchFacet?=null) {
    init { require(term.isNotBlank() && term.length<=120) }
    private fun params(): String {
        // The container itself has a query part. Keep a literal '&' in a search term out of its fields.
        val word=term.replace("%","%25").replace("&","%26").replace("+","%2B")
        val base="100103type=${kind.code}&q=$word"
        val container=base+(refinement?.parameters ?: if(kind==SearchKind.ALL) "" else "&t=")
        return "containerid="+encoded(container)+"&page_type=searchall"
    }
    fun path()="/api/container/getIndex?"+params()+
        (if(cursor.page>1) "&page=${cursor.page}" else "")+
        (if(cursor.since.isNotEmpty()) "&since_id="+encoded(cursor.since) else "")
    fun web()="search?"+params()
}

private fun JSONObject.searchBody(): JSONObject {
    if(has("ok") && !flag("ok")) {
        if (has("login") && !flag("login")) expired()
        if(listOf("没有找到","未找到","暂无结果","暂无内容","没有更多","未搜到","没有相关","抱歉，未能找到")
            .any(value("msg")::contains)) return JSONObject().put("cards",JSONArray())
        requireSuccess()
    }
    return optJSONObject("data") ?: invalidResponse()
}

private fun JSONArray?.objects(): List<JSONObject> = if(this==null) emptyList()
    else (0 until length()).mapNotNull { optJSONObject(it) }

sealed interface SearchHit { val key: String }
data class FoundPost(val post: Post): SearchHit { override val key get()="p-${post.id}" }
data class FoundUser(val id: String,val name: String,val avatar: String,val bio: String,val followers: String,
                     val verified: Boolean,val following: Boolean,val badgeType: Int=-1,
                     val identity:Identity=Identity.fallback(verified)): SearchHit {
    override val key get()="u-$id"
    companion object {
        fun parse(item: JSONObject): FoundUser? {
            val u=item.optJSONObject("user") ?: item
            val id=u.value("idstr").ifEmpty { u.value("id") }
            val name=u.value("screen_name").cleanLabel()
            if(!id.matches(digits) || id=="0" || name.isBlank()) return null
            return FoundUser(id,name,safeImage(u.value("profile_image_url").ifEmpty {u.value("avatar_large")}),
                u.value("description").ifBlank { item.value("desc1") }.ifBlank { u.value("verified_reason") },
                u.value("followers_count_str").ifEmpty { u.value("followers_count") },
                u.flag("verified"),u.flag("following"),u.optInt("verified_type",-1),u.identity())
        }
    }
}
data class FoundTopic(val title: String,val image: String,val detail: String,val summary: String,val container:String=""): SearchHit {
    override val key get()="t-$title"
}

internal fun topicContainer(item:JSONObject):String {
    val explicit=item.value("containerid")
    val link=item.value("scheme")
    val value=explicit.ifBlank {
        Regex("""(?:[?&]containerid=|/p/|/pages/)([0-9a-zA-Z_-]+)(?:[?&#/]|$)""")
            .find(link)?.groupValues?.get(1).orEmpty()
    }
    return value.takeIf { it.startsWith("100808") && validContainer.matches(it) }.orEmpty()
}

private val filterPattern=Regex("""(?:&[a-zA-Z_]{1,24}=[a-zA-Z0-9_-]{0,48}){1,10}""")
data class SearchFacet(val label:String,val parameters:String) {
    init {
        require(parameters.matches(filterPattern))
        require(parameters.split('&').none { it.substringBefore('=').lowercase() in setOf("q","type","containerid","page","uid","since_id") })
    }
}
private fun facets(info:JSONObject?,query:SearchRequest):List<SearchFacet> {
    val result=mutableListOf<SearchFacet>()
    fun walk(node:Any?,depth:Int) {
        if(depth>6 || result.size>=32) return
        when(node) {
            is JSONObject -> {
                val label=listOf("name","title","label","text").map(node::value).firstOrNull { it.isNotBlank() }?.cleanLabel()
                val parts=node.value("containerid").split("&")
                if(label!=null && label.length<=32 && parts.first()=="100103type="+query.kind.code) {
                    val params=parts.drop(1).filterNot { it.startsWith("q=") || it=="t=" }.joinToString("") { "&$it" }
                    if(params.isNotEmpty()) runCatching { SearchFacet(label,params) }.getOrNull()?.let {result+=it}
                }
                node.keys().forEach { key -> walk(node.opt(key),depth+1) }
            }
            is JSONArray -> for(i in 0 until minOf(node.length(),40)) walk(node.opt(i),depth+1)
        }
    }
    walk(info?.optJSONArray("cardlist_head_cards"),0)
    walk(info?.opt("filters"),0)
    return result.distinctBy { it.parameters }
}

data class SearchPage(val rows: List<SearchHit>,val next: SearchCursor?,val channels: List<SearchKind> = emptyList(),val facets:List<SearchFacet> = emptyList()) {
    companion object {
        private val channel=Regex("^100103type=([0-9]+)(?:&|$)")
        fun parse(json: JSONObject,query: SearchRequest): SearchPage {
            val data=json.searchBody()
            val info=data.optJSONObject("cardlistInfo") ?: data.optJSONObject("pageInfo")
            val groups=data.optJSONArray("cards") ?: if (info?.optInt("total",-1)==0) JSONArray() else invalidResponse()
            val rows=mutableListOf<SearchHit>()
            fun visit(item: JSONObject,depth: Int) {
                if(depth>6) return
                val kind=query.kind
                if(kind!=SearchKind.USERS && kind!=SearchKind.TOPICS) {
                    item.optJSONObject("mblog")?.asPost()?.let { rows+=FoundPost(it) }
                }
                if(kind==SearchKind.ALL || kind==SearchKind.USERS) {
                    if(item.has("user")) FoundUser.parse(item)?.let { rows+=it }
                    item.optJSONArray("users").objects().mapNotNullTo(rows,FoundUser::parse)
                }
                if(kind==SearchKind.TOPICS || kind==SearchKind.ALL && item.optInt("card_type")==8) {
                    val title=item.value("title_sub").cleanLabel()
                    if(title.isNotBlank() && (kind==SearchKind.TOPICS || title.startsWith("#")))
                        rows+=FoundTopic(title,safeImage(item.value("pic")),item.value("desc1"),item.value("desc2"),topicContainer(item))
                }
                item.optJSONArray("card_group").objects().forEach { visit(it,depth+1) }
            }
            groups.objects().forEach {visit(it,0)}
            val channels=info?.optJSONArray("cardlist_head_cards").objects()
                .flatMap { it.optJSONArray("channel_list").objects() }.mapNotNull { c ->
                    val code=channel.find(c.value("containerid"))?.groupValues?.get(1)?.toIntOrNull()
                    SearchKind.entries.find { it.code==code }
                }.distinct()
            val page=info?.optInt("page",0) ?: 0
            val since=info?.value("since_id").orEmpty().takeIf {it.length<=512 && it !in listOf("0","-1")}.orEmpty()
            val prev=query.cursor
            val next=when {
                groups.length()==0 -> null
                page>prev.page -> SearchCursor(page,since)
                since.isNotBlank() && since!=prev.since -> SearchCursor(maxOf(page,1),since)
                else -> null
            }
            if(rows.isEmpty() && next==null && groups.length()>0 && groups.objects().none {
                it.optInt("card_type") in listOf(6,19,58) || it.value("desc").contains("没有")
            } && info?.optInt("total",-1)!=0) invalidResponse()
            return SearchPage(rows.distinctBy { it.key },next,channels,facets(info,query))
        }
    }
}

data class SearchHints(val words: List<String> = emptyList(),val users: List<FoundUser> = emptyList()) {
    companion object {
        fun parse(json: JSONObject): SearchHints {
            val data=json.searchBody()
            val words=data.optJSONArray("suggestion").objects().map { searchTerm(it.value("suggestion").cleanLabel()) }
                .filter(String::isNotEmpty).distinct().take(10)
            val users=data.optJSONArray("users").objects().mapNotNull(FoundUser::parse).distinctBy { it.id }.take(5)
            return SearchHints(words,users)
        }
    }
}

data class HotWord(val word: String,val heat: String="",val pinned: Boolean=false,val rank: Int=0,
                   val rankImage:String="",val icon:String="") {
    fun asJson()=JSONObject().put("word",word).put("heat",heat).put("pinned",pinned).put("rank",rank)
        .put("pic",rankImage).put("icon",icon)
}

data class HotBoard(val rising: Boolean,val words: List<HotWord>) {
    companion object {
        private val number=Regex("search_([0-9]{1,3})[.@%]")
        fun parse(json: JSONObject): List<HotBoard> {
            val cards=json.searchBody().optJSONArray("cards").objects()
            val boards=mutableListOf<HotBoard>()
            for(card in cards) {
                val entries=card.optJSONArray("card_group").objects()
                val compact=entries.firstOrNull { it.optInt("card_type")==17 }?.optJSONArray("group").objects()
                val raw=compact.ifEmpty { entries.filter { it.optInt("card_type")==4 } }
                if(raw.isEmpty() || boards.isNotEmpty() && !card.value("title").contains("上升")) continue
                var rank=0
                val words=raw.mapNotNull {
                    val title=searchTerm(it.value("title_sub").ifBlank { it.value("desc") }.cleanLabel())
                    if(title.isBlank() || it.flag("is_ad") || it.value("pic").contains("search_ad")) return@mapNotNull null
                    val pic=it.value("pic")
                    val pinned=pic.contains("search_stick")
                    if(!pinned) rank=number.find(pic)?.groupValues?.get(1)?.toInt() ?: rank+1
                    HotWord(title,it.value("desc_extr").cleanLabel(),pinned,if(pinned) 0 else rank,
                        safeImage(pic),safeImage(it.value("icon")))
                }.distinctBy { it.word }.take(60)
                if(words.isNotEmpty()) boards+=HotBoard(card.value("title").contains("上升"),words)
            }
            if(boards.isEmpty()) invalidResponse()
            return boards.take(2)
        }
        fun restore(data: JSONArray): List<HotBoard> = data.objects().mapNotNull { group ->
            val words=group.optJSONArray("items").objects().map {
                HotWord(it.value("word"),it.value("heat"),it.optBoolean("pinned"),it.optInt("rank"),
                    safeImage(it.value("pic")),safeImage(it.value("icon")))
            }.filter { it.word.isNotBlank() }
            if(words.isEmpty()) null else HotBoard(group.optBoolean("rising"),words)
        }
    }
}

enum class ContentChoice(val label: String) { ANY("全部"), ORIGINAL("原创"), FORWARDED("转发"), PHOTO("含图片"), VIDEO("含视频") }
enum class SearchAge(val label: String,val days: Int) { ANY("不限",0), DAY("24 小时",1), WEEK("一周内",7), MONTH("一个月内",30) }
enum class AccountChoice(val label: String) { ANY("全部"), VERIFIED("已认证"), REGULAR("未认证") }
enum class SearchOrder(val label: String) { DEFAULT("默认"), NEWEST("最新"), HOT("热度") }
data class SearchFilter(val content: ContentChoice=ContentChoice.ANY,val age: SearchAge=SearchAge.ANY,
                        val accounts: AccountChoice=AccountChoice.ANY,val followedOnly: Boolean=false,
                        val order: SearchOrder=SearchOrder.DEFAULT) {
    private fun verified(b: Boolean)=when(accounts) {
        AccountChoice.ANY->true
        AccountChoice.VERIFIED->b
        AccountChoice.REGULAR->!b
    }
    fun apply(rows: List<SearchHit>,visibility: Visibility,now: Long=System.currentTimeMillis()): List<SearchHit> {
        val onlyPosts=age!=SearchAge.ANY || content!=ContentChoice.ANY || order!=SearchOrder.DEFAULT
        val visible=rows.filter { hit->
            when(hit) {
                is FoundPost -> {
                    val p=hit.post
                    verified(p.verified) && !visibility.hide(p) &&
                        (age==SearchAge.ANY || p.time in (now-age.days*86400000L)..now) &&
                        when(content) {
                            ContentChoice.ANY->true
                            ContentChoice.ORIGINAL->p.repost==null
                            ContentChoice.FORWARDED->p.repost!=null
                            ContentChoice.PHOTO->Group.PHOTO.accepts(p)
                            ContentChoice.VIDEO->Group.VIDEO.accepts(p)
                        }
                }
                is FoundUser -> !onlyPosts && verified(hit.verified) && (!followedOnly || hit.following) &&
                    !(visibility.prefs[Option.FILTER] && visibility.rules.any {
                        it.kind==Kind.USER && it.matches(hit.id,hit.name,"","")
                    })
                is FoundTopic -> !onlyPosts && accounts==AccountChoice.ANY
            }
        }
        return when(order) {
            SearchOrder.DEFAULT -> visible
            SearchOrder.NEWEST -> visible.sortedByDescending { (it as FoundPost).post.time }
            SearchOrder.HOT -> visible.sortedByDescending {
                val p=(it as FoundPost).post
                p.shares.toLong()+p.comments+p.likes
            }
        }
    }
}

interface SearchApi {
    suspend fun hot(account: Account): List<HotBoard>
    suspend fun suggest(account: Account,term: String): SearchHints
    suspend fun results(account: Account,request: SearchRequest): SearchPage
    fun close()
}
