package dev.sharerr

import org.json.JSONObject

internal fun joinedGroups(json:JSONObject):List<InboxItem> {
    if(json.has("error") || json.optInt("error_code")!=0) invalidResponse()
    val groups=json.optJSONArray("join_groups") ?: invalidResponse()
    return (0 until groups.length()).mapNotNull { index ->
        val group=groups.optJSONObject(index) ?: return@mapNotNull null
        val id=group.value("idstr").ifBlank { group.value("id") }
        if(!id.matches(digits) || id.startsWith("0")) return@mapNotNull null
        val name=group.value("name").ifBlank { group.value("system_name") }.ifBlank { id }
        val face=safeImage(group.value("round_avatar_s").ifBlank { group.value("round_avatar") })
        val peer=ChatPeer(id,name,face,group=true)
        InboxItem(peer.key,Entry(id,"",name,face,"",0,"",0,false,false),peer=peer)
    }.distinctBy { it.key }
}

internal fun groupDirectory(directory:List<InboxItem>,chats:List<InboxItem>):List<InboxItem> {
    val recent=chats.filter { it.peer?.group==true }.associateBy { it.key }
    return directory.map { item ->
        val conversation=recent[item.key] ?: return@map item
        item.copy(actor=item.actor.copy(text=conversation.actor.text,created=conversation.actor.created),unread=conversation.unread)
    }.sortedByDescending { it.actor.created }
}

internal fun ChatLine.quote():String {
    val body=readable.replace(Regex("\\s+")," ").ifBlank { if(photo.isNotEmpty()) "[图片]" else "[附件]" }
    val label=name.ifBlank { uid }.take(36)
    return "「$label：${body.take(100)}${if(body.length>100) "…" else ""}」"
}

internal fun recallRequest(account:Account,peer:ChatPeer,line:ChatLine):Submission {
    require(line.uid==account.uid && line.uid.matches(digits) && line.id.matches(digits) && line.id!="0")
    return if(peer.group) Submission("groupchat/recall.json",mapOf("gid" to peer.id,"mid" to line.id))
        else Submission("2/direct_messages/recall.json",mapOf("id" to line.id))
}

internal fun confirmRecall(json:JSONObject?) {
    val data=json ?: invalidResponse()
    val error=data.value("error").ifBlank {data.value("error_msg")}
    if(error.isNotBlank() || data.optInt("error_code")!=0) {
        val message=if("over 3 mins" in error || "三分钟" in error) "超过三分钟的消息无法撤回"
            else error.takeIf {it.length in 1..90 && '<' !in it} ?: "微博拒绝了撤回请求"
        throw RemoteIssue(RemoteIssue.Kind.WEB,message)
    }
    if(data.has("result") && !data.flag("result")) invalidResponse()
    if(!data.flag("result") && data.value("recall_text").isBlank() &&
        data.optJSONObject("info")?.value("recall_text").isNullOrBlank()) invalidResponse()
}
