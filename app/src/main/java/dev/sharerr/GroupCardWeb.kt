package dev.sharerr

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener

// The web chat group card uses the account's existing WebView profile. Only load the
// two read-only JSON documents, without opening chat history or marking messages read.
private suspend fun groupDocument(context:Context,account:Account,path:String):JSONObject? {
    val url="https://api.weibo.com/webim/$path"
    val web=BrowserProfiles.create(context,account.profile)
    val result=CompletableDeferred<JSONObject?>()
    try {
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
        return withTimeoutOrNull(10000) { result.await() }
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
    val membership=withTimeoutOrNull(3500) {
        groupDocument(context,account,"groupchat/is_members.json?gids=$id&source=209678993")
    }
    return card.copy(joined=membership?.takeIf { !it.isNull(id) }?.flag(id))
}
