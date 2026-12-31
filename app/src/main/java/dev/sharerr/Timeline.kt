package dev.sharerr

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Account(val uid: String, val name: String, val avatar: String, val profile: String) {
    internal fun sameSession(other:Account?)=uid==other?.uid && profile==other.profile
}
data class Post(
    val id: String, val authorId: String, val author: String, val avatar: String,
    val verified: Boolean, val mutual: Boolean, val time: Long, val source: String, val html: String,
    val pics: List<String>, val video: Boolean, val repost: Post?,
    val shares: Int, val comments: Int, val likes: Int,
    val fullPics: List<String> = pics, val longText: Boolean = false, val liked: Boolean = false,
    val region: String = "", val media: List<Attachment> = emptyList(),val favorited:Boolean=false,
    val canEdit:Boolean=false,val editableText:String="",val pictureIds:List<String> = emptyList(),val feature:Feature?=null,val visibleCode:Int=-1,
    val identity:Identity=Identity.fallback(verified),val place:PostPlace?=null
)
// Only mirror interaction state. Each list keeps its own text, media URLs and layout.
internal fun Post.synced(other:Post):Post=when(other.id) {
    id -> (if(other.canEdit && other.editableText.isNotBlank() && editableText!=other.editableText)
        copy(html=other.html,editableText=other.editableText,longText=other.longText) else this).copy(visibleCode=other.visibleCode.takeIf {it>=0} ?: visibleCode,liked=other.liked,favorited=other.favorited,likes=other.likes,shares=other.shares,comments=other.comments)
    repost?.id -> copy(repost=repost.synced(other))
    else -> this
}
@ConsistentCopyVisibility
data class Group private constructor(val name: String, val title: String, val gid: String? = null,
    val members:Map<String,String>?=null,val memberCount:Int?=null,val locked:Boolean=false) {
    val local get()=members!=null
    internal fun members(next:Map<String,String>)=copy(members=next)
    companion object {
        internal fun local(name:String,title:String,members:Map<String,String> = emptyMap()):Group {
            require(name.matches(Regex("local-[0-9a-f-]{36}")) && title.isNotBlank())
            return Group(name,title,members=members)
        }
        val ALL = Group("ALL","全部微博")
        val ORIGINAL = Group("ORIGINAL","原创微博")
        val MUTUAL = Group("MUTUAL","相互关注")
        val PHOTO = Group("PHOTO","图片")
        val VIDEO = Group("VIDEO","视频")
        val entries = listOf(ALL, ORIGINAL, MUTUAL, PHOTO, VIDEO)
        fun parse(list: JSONArray): List<Group> = (0 until list.length()).mapNotNull { i ->
            val item = list.optJSONObject(i) ?: return@mapNotNull null
            val id = item.value("gid").ifEmpty { item.value("idstr") }.ifEmpty { item.value("id") }
            val label = item.value("name").trim()
            if (id.matches(digits) && label.isNotEmpty()) Group("g$id",label,id,
                memberCount=item.optInt("member_count",-1).takeIf { it>=0 },
                locked=item.optInt("visible",0)==-1) else null
        }.distinctBy { it.name }
    }
    internal fun withTitle(label:String)=copy(title=label)
    fun path(before: String?): String {
        if (before != null) require(before.matches(digits))
        val base = if (gid == null) "/feed/friends" else "/feed/group?gid=$gid"
        return if (before == null) base else base + (if (gid == null) "?" else "&") + "max_id=$before"
    }
    fun accepts(post: Post) = when (this) {
        ALL -> true
        ORIGINAL -> post.repost == null
        MUTUAL -> post.mutual
        PHOTO -> post.pics.isNotEmpty() || !post.repost?.pics.isNullOrEmpty()
        VIDEO -> post.video || post.repost?.video == true
        else -> members?.containsKey(post.authorId) ?: true
    }
}
data class Anchor(val id: String = "", val offset: Int = 0)
class RemoteIssue(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { EXPIRED, WEB, NETWORK, FORMAT }
}
fun invalidResponse(): Nothing = throw RemoteIssue(RemoteIssue.Kind.FORMAT, "微博返回的数据格式有变化")
fun expired(): Nothing = throw RemoteIssue(RemoteIssue.Kind.EXPIRED, "微博登录已失效，请重新登录")

internal val digits = Regex("[0-9]{1,32}")
internal fun JSONObject.value(key: String): String = if (isNull(key)) "" else optString(key, "")
fun JSONObject.userId(): String {
    val d = optJSONObject("data") ?: invalidResponse()
    if (!d.has("login")) invalidResponse()
    if (!d.flag("login")) expired()
    return d.value("uid").takeIf { it.matches(digits) && it != "0" } ?: invalidResponse()
}
internal fun JSONObject.flag(key: String) = optBoolean(key) || optInt(key) == 1
internal fun safeImage(raw: String): String {
    val link = when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("http://") -> "https:" + raw.removePrefix("http:")
        else -> raw
    }
    return runCatching {
        val uri = URI(link)
        val host = uri.host?.lowercase() ?: return ""
        if (uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
            listOf(".sinaimg.cn", ".sinaimg.com", ".weibo.cn", ".weibo.com").any(host::endsWith)) link else ""
    }.getOrDefault("")
}

private val timeFormat = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss xx yyyy", Locale.US)
internal fun JSONObject.createdMillis() = runCatching {
    ZonedDateTime.parse(value("created_at"), timeFormat).toInstant().toEpochMilli()
}.getOrDefault(0L)

internal fun JSONObject.asPost(depth: Int = 0): Post? {
    val id = value("idstr").ifBlank { value("id") }.ifBlank { value("mid") }
    if (!id.matches(digits)) return null
    val user = optJSONObject("user") ?: JSONObject()
    val media = attachments()
    val photos = media.filterNot { it.video }
    val date = createdMillis()
    val body = value("text").ifBlank { value("text_raw") }
    val nested = if (depth == 0) optJSONObject("retweeted_status")?.asPost(1) else null
    val video = media.any { it.video }
    val pagePlace=optJSONObject("page_info")?.pagePlace()
    return Post(id, user.value("id").takeIf { it.matches(digits) }.orEmpty(), user.value("screen_name").ifBlank { "微博用户" },
        safeImage(user.value("profile_image_url").ifBlank { user.value("avatar_large") }),
        user.flag("verified"), user.flag("follow_me"), date,
        value("source"), body, photos.map { it.small }, video, nested, optInt("reposts_count"),
        optInt("comments_count"), optInt("attitudes_count"),
        photos.map { it.large }, flag("isLongText") || flag("is_long_text"), flag("attitudes_status") || flag("liked"),
        value("region_name"),media,flag("favorited"),flag("can_edit"),value("raw_text").ifBlank { value("text_raw") },
        optJSONArray("pic_ids")?.let { array -> List(array.length()) { array.optString(it) } }.orEmpty(),if(pagePlace==null) postFeature() else null,
        optJSONObject("visible")?.optInt("type",-1) ?: optInt("visible",-1),user.identity(),postPlace(pagePlace))
}

data class Page(val posts: List<Post>, val next: String?) {
    companion object {
        fun parse(json: JSONObject): Page {
            val data = json.optJSONObject("data") ?: json
            if (json.has("ok") && !json.flag("ok")) {
                if (json.has("login") && !json.flag("login")) expired()
                throw RemoteIssue(RemoteIssue.Kind.WEB, "微博暂未返回关注列表，请打开网页版检查登录或验证提示")
            }
            val items = data.optJSONArray("statuses") ?: invalidResponse()
            val posts = (0 until items.length()).mapNotNull { items.optJSONObject(it)?.asPost() }.distinctBy(Post::id)
            if (items.length() > 0 && posts.isEmpty()) invalidResponse()
            val next = when (val cursor = data.value("max_id")) {
                "0", "-1" -> null
                else -> cursor.takeIf { it.matches(digits) } ?: posts.lastOrNull()?.id
            }
            return Page(posts, next)
        }
    }
}

data class Timeline(val posts: List<Post> = emptyList(), val next: String? = null, val end: Boolean = false) {
    fun merge(page: Page, older: Boolean): Timeline {
        if (older) {
            val joined = (posts + page.posts).distinctBy(Post::id)
            return Timeline(joined, page.next, page.next == null || page.posts.isEmpty() || next == page.next || joined.size == posts.size)
        }
        if (posts.isEmpty()) return Timeline(page.posts, page.next, page.next == null || page.posts.isEmpty())
        if (page.posts.isEmpty()) return this
        // Keep the older cursor while prepending new posts. A full, detached first page starts a new range.
        val attached = page.posts.any { fresh -> posts.any { it.id == fresh.id } }
        if (!attached) return Timeline(page.posts, page.next, page.next == null)
        return copy(posts = (page.posts + posts).distinctBy(Post::id))
    }
}

interface Weibo {
    suspend fun check(profile: String): String
    suspend fun account(profile: String, uid: String): Account
    suspend fun groups(profile: String): List<Group>
    suspend fun feed(account: Account, group: Group, before: String?): Page
    fun close()
}
