package dev.sharerr

import org.json.JSONArray
import org.json.JSONObject

enum class Section(val title: String) { REPOST("转发"), COMMENT("评论"), LIKE("赞"), CHILD("回复") }

data class Entry(
    val id: String,
    val uid: String,
    val name: String,
    val avatar: String,
    val text: String,
    val created: Long,
    val source: String,
    val likes: Int,
    val liked: Boolean,
    val verified: Boolean,
    val replies: List<Entry> = emptyList(),
    val replyCount: Int = 0,
    val photo: String = "",
    val fullPhoto: String = "",
    val repost: Post? = null,
    val identity:Identity=Identity.fallback(verified),val fan:FanBadge?=null,
    val expansion:CommentExpansion?=null
)

data class Cursor(val page: Int = 1, val maxId: String = "", val type: String = "0")

data class ThreadQuery(val id: String, val section: Section, val cursor: Cursor = Cursor(),val byTime:Boolean=false) {
    fun path(): String {
        require(id.matches(digits) && cursor.page > 0 && cursor.type.matches(digits))
        val max = cursor.maxId
        require(max.isEmpty() || max.matches(digits))
        if(section==Section.COMMENT && byTime) return "/api/comments/show?id=$id&page=${cursor.page}"
        return when (section) {
            Section.COMMENT -> "/comments/hotflow?id=$id&mid=$id&max_id_type=${cursor.type}" +
                (if (max.isEmpty()) "" else "&max_id=$max")
            Section.CHILD -> "/comments/hotFlowChild?cid=$id&max_id=${max.ifEmpty { "0" }}&max_id_type=${cursor.type}"
            Section.REPOST -> "/api/statuses/repostTimeline?id=$id&page=${cursor.page}"
            Section.LIKE -> "/api/attitudes/show?id=$id&page=${cursor.page}"
        }
    }
}

internal fun JSONObject.requireSuccess(): JSONObject {
    if (has("ok") && !flag("ok")) {
        if (has("login") && !flag("login")) expired()
        val msg = value("msg").ifBlank { value("message") }
        throw RemoteIssue(RemoteIssue.Kind.WEB, msg.takeIf { it.isNotBlank() && it.length < 90 && '<' !in it }
            ?: "微博暂时无法返回数据")
    }
    return this
}

private fun JSONObject.identifier() = sequenceOf("idstr","id","mid").map(::value)
    .firstOrNull { it.matches(digits) }.orEmpty()

private fun JSONArray.entries(section: Section): List<Entry> = (0 until length()).mapNotNull {
    optJSONObject(it)?.entry(section)
}.distinctBy { it.id }

data class CommentExpansion(val preview:String,val full:String,val href:String)

private val fullMarker=Regex("""(?is)(?:<(?:a|span)\b[^>]*>\s*(?:<[^>]+>\s*)*全文\s*(?:</[^>]+>\s*)+|(?:…+|\.{3})\s*全文)\s*$""")
private val fullHref=Regex("""(?i)\bhref\s*=\s*["']([^"']+)["']""")

private fun JSONObject.commentExpansion(text:String):CommentExpansion? {
    val suffix=fullMarker.find(text)
    if(suffix==null && !flag("isLongText") && !flag("is_long_text")) return null
    val href=suffix?.let { fullHref.find(it.value)?.groupValues?.get(1) }.orEmpty().replace("&amp;","&")
    val preview=if(suffix==null || !suffix.value.startsWith("<")) text.trimEnd().removeSuffix("全文").trimEnd()
        else text.take(suffix.range.first).trimEnd()
    val visible=preview.replace(Regex("<[^>]+>"),"").trimEnd(' ','.','…')
    fun complete(candidate:String)=candidate.isNotBlank() && candidate!=text &&
        !fullMarker.containsMatchIn(candidate) && candidate.trim().length>visible.length
    val full=sequenceOf(value("longTextContent"),optJSONObject("longText")?.value("longTextContent").orEmpty())
        .firstOrNull(::complete) ?: value("text_raw").takeIf {
            complete(it) && !it.trimEnd().endsWith("…") && !it.trimEnd().endsWith("...")
        }?.replace("&","&amp;")?.replace("<","&lt;")?.replace(">","&gt;")?.replace("\n","<br>").orEmpty()
    return CommentExpansion(preview,full,href)
}

internal fun JSONObject.entry(section: Section): Entry? {
    val author = optJSONObject("user") ?: if (section == Section.LIKE) this else JSONObject()
    val uid = author.identifier()
    val id = if (section == Section.LIKE) uid else identifier()
    if (id.isEmpty()) return null
    val children = if (section == Section.COMMENT) optJSONArray("comments")?.entries(Section.CHILD).orEmpty() else emptyList()
    val pic = optJSONObject("pic")
    val full = safeImage(pic?.optJSONObject("large")?.value("url") ?: pic?.value("large").orEmpty())
    val small = safeImage(pic?.value("url").orEmpty()).ifEmpty { full }
    val location = value("region_name").ifEmpty { value("source") }
    val text=value("text").ifEmpty { value("text_raw") }
    return Entry(id,uid,author.value("screen_name").ifEmpty { "微博用户" },
        safeImage(author.value("profile_image_url").ifEmpty { author.value("avatar_large") }),
        text, createdMillis(),location,
        optInt("like_count",optInt("attitudes_count")),flag("liked"),author.flag("verified"),
        children,maxOf(children.size,optInt("total_number")),small,full.ifEmpty { small },
        if (section == Section.REPOST) asPost() else null,author.identity(),fanBadge(),
        if(section==Section.COMMENT || section==Section.CHILD) commentExpansion(text) else null)
}

data class ThreadPage(val entries: List<Entry>, val total: Int?, val next: Cursor?, val root: Entry? = null) {
    companion object {
        fun parse(json: JSONObject, request: ThreadQuery): ThreadPage {
            val section = request.section
            if (json.has("ok") && !json.flag("ok")) {
                val reason = json.value("msg")
                if (listOf("暂无评论","暂无回复","还没有评论","快来发表","快来转发","暂无转发","还没有人赞","暂无数据","暂无点赞","没有更多").any(reason::contains))
                    return ThreadPage(emptyList(),null,null)
                json.requireSuccess()
            }
            // hotFlowChild places its array at the top level. The other lists wrap it in data.
            val data = json.optJSONObject("data") ?: json
            val array = data.optJSONArray("data") ?: data.optJSONArray("comments")
                ?: data.optJSONArray("reposts") ?: data.optJSONArray("users") ?: invalidResponse()
            val hot = if (section == Section.REPOST && request.cursor.page == 1)
                data.optJSONArray("hot_data")?.entries(section).orEmpty() else emptyList()
            val rows = (hot + array.entries(section)).distinctBy { it.id }
            if (array.length() > 0 && rows.isEmpty()) invalidResponse()
            val total = data.optInt("total_number",-1).takeIf { it >= 0 }
            val next = when {
                array.length() == 0 -> null
                section==Section.COMMENT && request.byTime -> if(request.cursor.page<data.optInt("max",Int.MAX_VALUE))
                    Cursor(request.cursor.page+1) else null
                section == Section.COMMENT || section == Section.CHILD -> {
                    val id = data.value("max_id")
                    val type = data.value("max_id_type").takeIf { it.matches(digits) } ?: "0"
                    if (id.matches(digits) && id != "0" && (id != request.cursor.maxId || type != request.cursor.type))
                        Cursor(request.cursor.page+1,id,type) else null
                }
                request.cursor.page < data.optInt("max",Int.MAX_VALUE) -> Cursor(request.cursor.page+1)
                else -> null
            }
            val root = (data.optJSONArray("rootComment")?.optJSONObject(0) ?: data.optJSONObject("rootComment"))
                ?.entry(Section.COMMENT)?.takeIf { it.id == request.id }
            return ThreadPage(rows,total,next,root)
        }
    }
}

data class Draft(val section: Section, val target: Entry? = null) {
    val title get() = when (section) {
        Section.REPOST -> "转发微博"
        Section.CHILD -> "回复 @${target?.name}"
        else -> "评论微博"
    }
    fun action(id: String, text: String): Submission {
        require(id.matches(digits) && text.isNotBlank())
        val params = mutableMapOf("mid" to id, "id" to id, "content" to text.trim())
        val path = when(section) {
            Section.REPOST -> "/api/statuses/repost"
            Section.COMMENT -> "/api/comments/create"
            Section.CHILD -> {
                params["cid"] = requireNotNull(target).id.also { require(it.matches(digits)) }
                "/api/comments/reply"
            }
            else -> error("Invalid draft")
        }
        return Submission(path,params)
    }
}
data class Submission(val path: String, val fields: Map<String,String>) {
    companion object {
        fun heart(id: String, comment: Boolean, alreadyLiked: Boolean): Submission {
            require(id.matches(digits))
            return if (comment) Submission(if (alreadyLiked) "/api/likes/destroy" else "/api/likes/update",
                mapOf("id" to id, "type" to "comment"))
            else Submission(if (alreadyLiked) "/api/attitudes/destroy" else "/api/attitudes/create",
                mapOf("id" to id, "attitude" to "heart"))
        }
    }
}
