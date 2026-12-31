package dev.sharerr

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

enum class InboxKind(val label: String, val endpoint: String, val web: String, val counter: String="") {
    MENTION("@我的微博","mentionsAt","atme","mention_status"),
    MENTION_COMMENT("@我的评论","mentionsCmt","atme","mention_cmt"),
    COMMENTS("收到的评论","cmt","cmts","cmt"),
    LIKES("收到的赞","attitude","like","attitude"),
    SENT("我发出的评论","myCmt","cmts"),
    CHATS("私信","msglist","","dm"),
    STRANGERS("未关注人消息","notelist","notes","msgbox");

    val conversations get() = this == CHATS || this == STRANGERS
    fun path(page: Int): String {
        require(page > 0)
        return "/message/$endpoint?page=$page"
    }
    companion object {
        val tabs = listOf(MENTION,MENTION_COMMENT,COMMENTS,LIKES)
    }
}

data class Unread(val counts: Map<InboxKind,Int> = emptyMap(),val follows:Int=0,val includeFollows:Boolean=false) {
    operator fun get(kind: InboxKind) = counts[kind] ?: 0
    val total get() = counts.values.sum()+if(includeFollows) follows else 0
    val mentions get() = get(InboxKind.MENTION) + get(InboxKind.MENTION_COMMENT)
    fun after(seen:Unread)=Unread(counts.mapValues { (k,n) -> (n-seen[k]).coerceAtLeast(0) },
        (follows-seen.follows).coerceAtLeast(0),includeFollows)
    fun filtered(p: Preferences) = Unread(counts.filterKeys {
        p[Option.UNREAD] && when (it) {
            InboxKind.MENTION, InboxKind.MENTION_COMMENT -> p[Option.MENTIONS]
            InboxKind.COMMENTS -> p[Option.COMMENTS]
            InboxKind.LIKES -> p[Option.LIKES]
            InboxKind.CHATS, InboxKind.STRANGERS -> p[Option.DIRECT]
            InboxKind.SENT -> false
        }
    },follows,p[Option.UNREAD] && p[Option.FOLLOW_ALERTS])
    companion object {
        fun parse(response: JSONObject): Unread {
            val data = response.requireSuccess().optJSONObject("data") ?: invalidResponse()
            val counts = InboxKind.entries.filter { it.counter.isNotEmpty() && data.has(it.counter) }
                .associateWith { data.optInt(it.counter).coerceIn(0,999999) }.toMutableMap()
            if (counts.isEmpty() && !data.has("mention") && !data.has("follower")) invalidResponse()
            if (!data.has("mention_status") && !data.has("mention_cmt") && data.has("mention"))
                counts[InboxKind.MENTION]=data.optInt("mention").coerceIn(0,999999)
            return Unread(counts,data.optInt("follower").coerceIn(0,999999))
        }
    }
}

data class ChatPeer(val id: String, val name: String, val face: String="",
                    val group: Boolean=false, val stranger: Boolean=false) {
    init { require(id.matches(digits) && id!="0") }
    private val field get() = if(group) "gid" else "uid"
    private val service get() = if(group) "/api/groupchat" else "/api/chat"
    private val target get() = "$field=$id" + if(group) "" else "&unfollowing=" + if(stranger) "1" else "0"
    val key get() = "$field-$id"
    val web get() = "message/chat?$target"
    fun path(before: String="", since: String=""): String {
        require(before.isEmpty() || since.isEmpty())
        val cursor=when {
            before.isNotEmpty() -> {
                require(before.matches(digits))
                if (group) "&max_mid=$before" else "&max_id=$before"
            }
            since.isNotEmpty() -> {
                require(since.matches(digits))
                "&since_id=$since&is_continuous=1"
            }
            else -> ""
        }
        return "$service/list?$target&count=20$cursor"
    }
    fun sendPhoto(fileIds:String,caption:String):Submission {
        require(fileIds.isNotBlank() && fileIds.length<=1024)
        return Submission("$service/send",mapOf(field to id,"media_type" to "1","fids" to fileIds,"content" to caption.trim()))
    }
    fun send(content: String): Submission {
        require(content.isNotBlank())
        return Submission("$service/send",mapOf(field to id,"content" to content.trim()))
    }
    companion object {
        fun parse(row: JSONObject, strangers: Boolean): ChatPeer? {
            val scheme = row.value("scheme")
            // A few rows link to service announcements. Never turn an arbitrary URL into a chat.
            val parts = if (scheme.isBlank()) emptyMap() else {
                val uri=runCatching { URI(scheme) }.getOrNull() ?: return null
                if (uri.path!="/message/chat" || uri.rawAuthority!=null &&
                    (uri.scheme!="https" || uri.rawAuthority!="m.weibo.cn")) return null
                uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=',"") }
            }
            val user = row.optJSONObject("user") ?: row
            val group = "gid" in parts || row.has("gid")
            val uid = if (group) parts["gid"] ?: row.value("gid")
                else parts["uid"] ?: if (scheme.isBlank()) user.value("id") else ""
            if (!uid.matches(digits) || uid=="0") return null
            return ChatPeer(uid,user.value("screen_name").ifBlank { row.value("title").ifBlank { uid } },
                user.face(),group,strangers || parts["unfollowing"]=="1")
        }
    }
}

private fun JSONObject.face() = safeImage(value("profile_image_url").ifEmpty { value("avatar_large") })
private fun JSONObject.messageTime(): Long {
    val stamp = value("created_at").toLongOrNull() ?: value("time").toLongOrNull() ?: return createdMillis()
    return if (stamp in 1..9999999999L) stamp*1000 else stamp
}

data class InboxItem(val key: String, val actor: Entry, val post: Post?=null,
                     val peer: ChatPeer?=null, val unread: Int=0,val subscription:Boolean=false) {
    companion object {
        fun parse(row: JSONObject, kind: InboxKind): InboxItem? {
            if (kind.conversations) {
                val peer = ChatPeer.parse(row,kind==InboxKind.STRANGERS) ?: return null
                val actor = Entry(peer.id,if (peer.group) "" else peer.id,peer.name,peer.face,
                    row.value("text"),row.messageTime(),"",0,false,false)
                return InboxItem(peer.key,actor,peer=peer,unread=row.optInt("unread").coerceAtLeast(0),
                    subscription=!peer.group && (row.flag("is_subscription") || row.flag("is_subscribe") ||
                        row.value("type") in setOf("subscription","subscribe") || row.value("subscription_id").toLongOrNull()?.let { it>0 }==true))
            }
            val status = row.optJSONObject("status") ?: row.optJSONObject("mblog")
            val post = status?.asPost() ?: if (kind==InboxKind.MENTION || kind==InboxKind.LIKES && row.has("mid"))
                row.asPost() else null
            val entry = row.entry(Section.COMMENT) ?: row.entry(Section.LIKE) ?: return null
            val actor = entry.copy(created=row.messageTime())
            val key = if (kind==InboxKind.LIKES) "${actor.id}-${actor.uid}-${post?.id}-${actor.created}" else actor.id
            return InboxItem(key,actor,post)
        }
    }
}

data class InboxPage(val rows: List<InboxItem>, val more: Boolean) {
    companion object {
        fun parse(json: JSONObject, kind: InboxKind, page: Int): InboxPage {
            if (json.has("ok") && !json.flag("ok") && !json.has("login") &&
                listOf("暂无","还没有","没有更多","没有收到").any(json.value("msg")::contains))
                return InboxPage(emptyList(),false)
            val data = json.requireSuccess().optJSONObject("data")
            val array = json.optJSONArray("data") ?: data?.optJSONArray("data")
                ?: data?.optJSONArray("list") ?: invalidResponse()
            val rows = (0 until array.length()).mapNotNull { i ->
                array.optJSONObject(i)?.let { InboxItem.parse(it,kind) }
            }.distinctBy { it.key }
            if (array.length()>0 && rows.isEmpty()) invalidResponse()
            val max=data?.optInt("maxPage") ?: 0
            return InboxPage(rows,rows.isNotEmpty() && (max<=0 || max>page))
        }
    }
}

data class ChatLine(val id: String, val uid: String, val name: String, val face: String,
                    val text: String, val time: Long, val photo: String="", val full: String="",
                    val extraPictures:List<ChatPicture> = emptyList(),val shares:List<ChatShare> = emptyList(),val reference:ChatReference?=null) {
    private val inlineQuote by lazy { parseQuote(text) }
    internal val quoteBlock get()=reference ?: inlineQuote
    internal val messageBody get()=inlineQuote?.remaining ?: body
    internal val pictures get()=if(photo.isBlank()) extraPictures else listOf(ChatPicture(photo,full.ifBlank {photo}))+extraPictures
    internal val body get()=text.takeUnless {
        photo.isNotEmpty() && it.trim()=="[图片]" || shares.any { card -> card.url==it.trim() || card.shortUrl.isNotEmpty() && card.shortUrl==it.trim() }
    }.orEmpty()
    internal val readable by lazy {
        (listOf(body)+shares.flatMap { listOf(it.title,it.summary,it.url) }).filter(String::isNotBlank)
            .joinToString("\n") { if('<' in it || '&' in it && "://" !in it) plain(it) else it.trim() }
    }
    internal val preview get()=shares.firstOrNull()?.title ?: text.ifBlank { if(photo.isNotBlank()) "[图片]" else "[附件]" }
}
data class ChatParticipant(val uid:String,val name:String,val face:String="",val role:String="",val nick:String="")

data class ChatPage(val title: String, val newestFirst: List<ChatLine>,
                    val participants:List<ChatParticipant> = emptyList(),val lastReadMid:String="") {
    companion object {
        fun parse(json: JSONObject, peer: ChatPeer): ChatPage {
            val data = json.requireSuccess().optJSONObject("data") ?: invalidResponse()
            val users = data.optJSONObject("users")
            val profiles=buildMap<String,ChatParticipant> {
                if(peer.group && users!=null) for(key in users.keys()) {
                    val profile=users.optJSONObject(key) ?: continue
                    val uid=profile.value("idstr").ifBlank { profile.value("id") }.ifBlank { key }
                    if(!uid.matches(digits) || uid=="0" || uid!=key) continue
                    put(uid,ChatParticipant(uid,profile.value("screen_name"),profile.face()))
                }
            }
            // Starting a conversation can return its header before any messages exist.
            val array = data.optJSONArray("msgs") ?: when {
                !data.isNull("msgs") -> invalidResponse()
                data.has("msgs") || data.has("title") || users!=null || data.has("last_read_mid") -> JSONArray()
                else -> invalidResponse()
            }
            val rows = (0 until array.length()).mapNotNull { i ->
                val msg=array.optJSONObject(i) ?: return@mapNotNull null
                val id=msg.value("idstr").ifBlank { msg.value("id") }.ifBlank { msg.value("mid") }
                if (!id.matches(digits)) return@mapNotNull null
                val from=msg.optJSONObject("from_user") ?: msg.optJSONObject("sender")
                val uid=msg.value("sender_idstr").ifBlank {msg.value("sender_id")}.ifBlank {
                    msg.value("from_uid").ifBlank { from?.value("idstr").orEmpty().ifBlank {from?.value("id").orEmpty()} }
                }
                val user=(if(peer.group && uid !in profiles) null else users?.optJSONObject(uid)) ?: from
                val text=msg.value("text").ifBlank { msg.value("content") }
                val pictures=chatPictures(msg,text)
                val first=pictures.firstOrNull()
                ChatLine(id,uid,msg.value("sender_screen_name").ifBlank { user?.value("screen_name").orEmpty() },
                    user?.face().orEmpty(),text,msg.messageTime(),first?.small.orEmpty(),
                    first?.original.orEmpty(),pictures.drop(1),chatShares(msg),chatReference(msg))
            }
            if (array.length()>0 && rows.isEmpty()) invalidResponse()
            val mid=data.value("last_read_mid").ifBlank { data.value("last_read_id") }.takeIf {it.matches(digits) && it!="0"}.orEmpty()
            return ChatPage(data.value("title"),(if(peer.group) rows.reversed() else rows).distinctBy { it.id },
                profiles.values.toList(),mid)
        }
    }
}

// A group send can return a raw mid/from_user/content row before list catches up.
internal fun groupReceipt(json:JSONObject,peer:ChatPeer,uid:String):ChatLine? {
    require(peer.group)
    if(!json.requireSuccess().flag("ok")) invalidResponse()
    val data=json.optJSONObject("data") ?: return null
    if(data.has("gid") && data.value("gid")!=peer.id) return null
    if(data.optJSONArray("msgs")==null) return null
    return try {
        ChatPage.parse(json,peer).newestFirst.firstOrNull { it.uid==uid && it.id!="0" && it.text.isNotBlank() }
    } catch(_:RemoteIssue) { null }
}

interface MessageApi {
    suspend fun reviewApplication(account:Account,notice:GroupNotification,allow:Boolean):Unit = invalidResponse()
    suspend fun groupNotifications(account:Account,before:String):List<GroupNotification> = invalidResponse()
    suspend fun members(account:Account,peer:ChatPeer):List<ChatParticipant> = emptyList()
    suspend fun groupsForChat(account:Account):List<InboxItem> = invalidResponse()
    suspend fun recall(account:Account,peer:ChatPeer,line:ChatLine):Unit = invalidResponse()
    suspend fun unread(account: Account): Unread
    suspend fun inbox(account: Account, kind: InboxKind, page: Int): InboxPage
    suspend fun chat(account: Account, peer: ChatPeer, before: String="", since: String=""): ChatPage
    suspend fun send(account: Account, peer: ChatPeer, text: String)
    suspend fun sendGroupText(account:Account,peer:ChatPeer,text:String):ChatLine? {
        require(peer.group)
        send(account,peer,text)
        return null
    }
    suspend fun sendPhoto(account:Account,peer:ChatPeer,photo:android.net.Uri,caption:String) {
        throw IllegalStateException("图片发送不可用")
    }
    fun close()
}
