package dev.sharerr

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebView
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONTokener

// Use the selected profile and a fixed WebIM origin. Reading a card never opens chat history.
private suspend fun groupDocument(context:Context,account:Account,path:String)=
    withGroupDocument(context,account,path) { _,data -> data }

private suspend fun <T> withGroupDocument(context:Context,account:Account,path:String,
                                          action:suspend (WebView,JSONObject)->T):T? {
    val url="https://api.weibo.com/webim/$path"
    val web=BrowserProfiles.create(context,account.profile)
    val result=CompletableDeferred<JSONObject?>()
    try {
        web.settings.cacheMode=android.webkit.WebSettings.LOAD_NO_CACHE
        web.webViewClient=object:WeiboClient() {
            override fun recover(view:WebView) { result.complete(null) }
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                if(request.isForMainFrame && request.url.toString()!=url) {
                    result.complete(null)
                    return true
                }
                return super.shouldOverrideUrlLoading(view,request)
            }
            override fun onPageFinished(view:WebView,finished:String) {
                if(result.isCompleted) return
                if(finished!=url || view.url!=url) { result.complete(null);return }
                view.evaluateJavascript("document.body.innerText") { raw ->
                    val data=runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull()
                    result.complete(data)
                }
            }
        }
        web.loadUrl(url,mapOf("Referer" to "https://api.weibo.com/chat/","Accept" to "application/json",
            "X-Requested-With" to "XMLHttpRequest"))
        val data=withTimeoutOrNull(10000) { result.await() } ?: return null
        return action(web,data)
    } finally {
        result.cancel()
        web.destroy()
    }
}

internal suspend fun loadGroupCard(context:Context,account:Account,link:ChatGroupLink):GroupCard? {
    val id=link.id
    val data=groupDocument(context,account,"query_group.json?source=209678993&is_pc=1&query_member=1"+
        "&sort_by_jp=1&query_member_count=5&query_affi_friendship=1&id=$id") ?: return null
    val card=groupCard(data,id) ?: return null
    return card.copy(joined=checkMembership(context,account,id))
}

private fun membershipPath(id:String)="groupchat/is_members.json?gids=$id&source=209678993"

private suspend fun checkMembership(context:Context,account:Account,id:String)=withTimeoutOrNull(5000) {
    membership(groupDocument(context,account,membershipPath(id)),id)
}

private suspend fun WebView.evaluate(script:String):String {
    val result=CompletableDeferred<String>()
    evaluateJavascript(script) { result.complete(it ?: "null") }
    return result.await()
}

// Only the confirmation dialog invokes this. Never retry a POST, even on timeout.
internal suspend fun submitGroupJoin(context:Context,account:Account,link:ChatGroupLink,
                                     access:GroupAccess,reason:String,verify:suspend ()->Unit):JoinResult {
    val path=membershipPath(link.id)
    return withGroupDocument(context,account,path) { web,initial ->
        var first=true
        joinGroup(link,access,reason,check={
            if(first) {
                first=false
                membership(initial,link.id)
            } else checkMembership(context,account,link.id)
        },submit={ fields ->
            if(initial.has("error") || initial.optInt("error_code")!=0) return@joinGroup initial
            verify()
            web.submitWebIm(path,"groupchat/apply_join.json",fields)
        })
    } ?: JoinResult.Unknown
}

private suspend fun WebView.submitWebIm(path:String,endpoint:String,fields:Map<String,String>):JSONObject? {
    require(endpoint in RoomAction.entries.map { it.endpoint } || endpoint in setOf("groupchat/apply_check.json","groupchat/apply_join.json","groupchat/recall.json","2/direct_messages/recall.json"))
    val web=this
    return withTimeoutOrNull(15000) {
        val url="https://api.weibo.com/webim/$path"
        val script="""
            (() => {
              if(location.href!==${JSONObject.quote(url)} || window.actionSent) return false;
              window.actionSent=true;
              fetch('/webim/$endpoint',{
                method:'POST',credentials:'same-origin',mode:'same-origin',redirect:'error',
                headers:{'Accept':'application/json','X-Requested-With':'XMLHttpRequest'},
                body:new URLSearchParams(${JSONObject(fields)})
              }).then(r=>r.text()).then(t=>window.actionReply=t).catch(()=>window.actionReply='');
              return true;
            })()
        """.trimIndent()
        if(web.url!=url || web.evaluate(script)!="true") return@withTimeoutOrNull null
        var raw:String
        do {
            delay(120)
            if(web.url!=url) return@withTimeoutOrNull null
            raw=web.evaluate("window.actionReply ?? null")
        } while(raw=="null")
        runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull()
    }
}

internal suspend fun loadJoinedGroups(context:Context,account:Account):List<InboxItem> {
    val data=groupDocument(context,account,"groupchat/query_join_groups.json?source=209678993") ?: invalidResponse()
    return joinedGroups(data)
}

internal suspend fun recallWebIm(context:Context,account:Account,request:Submission,verify:suspend ()->Unit) {
    val path="query_config.json?source=209678993"
    val response=withGroupDocument(context,account,path) { web,data ->
        if(data.has("error") || data.optInt("error_code")!=0) return@withGroupDocument data
        verify()
        web.submitWebIm(path,request.path,request.fields+("source" to "209678993"))
    }
    confirmRecall(response)
}

// Ask for the corresponding page only when the mobile site omitted rich content.
// Enrichment may supply attachments, never additional messages or pagination cursors.
internal suspend fun loadGroupContent(context:Context,account:Account,peer:ChatPeer,before:String,page:ChatPage):ChatPage {
    if(!peer.group || page.newestFirst.none {
        it.shares.isEmpty() && (it.text.contains("http",true) || it.text.contains("暂不支持") ||
            it.photo.isBlank() && (it.text.isBlank() || it.text.trim() in listOf("[图片]","[链接]","[微博]")))
    }) return page
    val path="groupchat/query_messages.json?source=209678993&convert_emoji=1&query_sender=1&count=20&id="+
        peer.id+"&max_mid="+before.ifEmpty { "0" }
    return try {
        withTimeoutOrNull(2500) {
            val extra=groupDocument(context,account,path) ?: return@withTimeoutOrNull null
            withContext(Dispatchers.Default) { page.enriched(extra,peer) }
        } ?: page
    } catch(c:CancellationException) { throw c }
    catch(_:Exception) { page }
}

internal suspend fun loadGroupNotifications(context:Context,account:Account,before:String):List<GroupNotification> {
    require(before.isEmpty() || before.matches(digits))
    val path="groupchat/query_sys_messages.json?source=209678993&query_sender=1&query_group_info=1"+
        if(before.isEmpty()) "" else "&max_mid=$before"
    val data=groupDocument(context,account,path) ?: invalidResponse()
    return withContext(Dispatchers.Default) { parseGroupNotifications(data) }
}

private fun rosterPath(id:String)="query_group.json?source=209678993&is_pc=1&query_member=1"+
    "&query_all_member=1&sort_by_jp=1&query_member_count=5000&id=$id"

internal suspend fun groupNicks(context:Context,account:Account,id:String):Map<String,String> {
    require(id.matches(digits))
    val rows=groupDocument(context,account,"groupchat/query_nick.json?source=209678993&gid=$id")
        ?.optJSONArray("nick_infos") ?: return emptyMap()
    return buildMap {
        for(index in 0 until rows.length()) {
            val row=rows.optJSONObject(index) ?: continue
            val uid=row.value("uid")
            val nick=row.value("nick").trim()
            if(uid.matches(digits) && nick.isNotEmpty()) put(uid,nick)
        }
    }
}

internal suspend fun loadChatMembers(context:Context,account:Account,peer:ChatPeer):List<ChatParticipant> {
    require(peer.group)
    val data=groupDocument(context,account,rosterPath(peer.id)) ?: invalidResponse()
    if(data.optJSONArray("member_infos")==null) invalidResponse()
    val nicks=try { withTimeoutOrNull(3500) { groupNicks(context,account,peer.id) }.orEmpty() }
        catch(e:CancellationException) { throw e } catch(_:Exception) { emptyMap() }
    return withContext(Dispatchers.Default) {
        val card=groupCard(data,peer.id) ?: invalidResponse()
        card.people.map { ChatParticipant(it.uid,it.name,it.face,card.role(it.uid),nicks[it.uid].orEmpty()) }
            .sortedBy { if(it.uid==card.owner) 0 else if(it.role.isNotEmpty()) 1 else 2 }
    }
}

internal suspend fun submitRoomChange(context:Context,account:Account,link:ChatGroupLink,edit:RoomChange,
                                      verify:suspend ()->Unit):String {
    val path=rosterPath(link.id)
    val response=withGroupDocument(context,account,path) { web,data ->
        val card=groupCard(data,link.id) ?: invalidResponse()
        val request=edit.request(link.id,account.uid,card)
        if(checkMembership(context,account,link.id)!=true) invalidResponse()
        verify()
        web.submitWebIm(path,request.path,request.fields+("source" to "209678993"))
    }
    return roomResult(response,edit.action)
}

internal suspend fun reviewInGroup(context:Context,account:Account,notice:GroupNotification,
                                   allow:Boolean,verify:suspend ()->Unit) {
    val action=reviewRequest(notice,allow)
    val path="query_group.json?source=209678993&id="+notice.groupId
    val reply=withGroupDocument(context,account,path) { web,initial ->
        val group=groupCard(initial,notice.groupId) ?: invalidResponse()
        if(!group.manages(account.uid)) throw RemoteIssue(RemoteIssue.Kind.WEB,"仅群主和管理员可以审核")
        verify()
        web.submitWebIm(path,action.path,action.fields+("source" to "209678993"))
    } ?: invalidResponse()
    confirmReview(reply,notice,allow)
}
