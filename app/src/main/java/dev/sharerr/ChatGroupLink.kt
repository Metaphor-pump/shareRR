package dev.sharerr

import java.net.URI
import java.net.URLDecoder

internal data class ChatGroupLink(val id:String,val name:String) : Destination {
    init { require(validGroupId(id)) }
    val scheme get()="sinaweibo://groupinfo?group_id=$id"
    val web get()="https://api.weibo.com/chat/#/chat?check_gid=$id&source_from=11"
    override fun close()=Unit
}

private fun validGroupId(value:String)=value.matches(digits) && !value.startsWith('0')

private fun String?.param(key:String):String? {
    val item=this?.split('&')?.singleOrNull { it.substringBefore('=')==key } ?: return null
    return runCatching { URLDecoder.decode(item.substringAfter('=',""),"UTF-8") }.getOrNull()
}

private val groupSites=setOf("weibo.cn","www.weibo.cn","m.weibo.cn","weibo.com","www.weibo.com")
private const val GROUP_PREFIX="230491"

// Only dispatch group cards from known routes. A generic web link with an id is not a group.
internal fun groupLinkId(uri:URI,depth:Int=0):String? {
    if(depth>2 || uri.userInfo!=null || uri.port!=-1) return null
    val host=uri.host?.lowercase() ?: return null
    val path=uri.rawPath.orEmpty().trimEnd('/')
    val query=uri.rawQuery
    val scheme=uri.scheme?.lowercase()
    fun wrapped(value:String?):String? {
        val inner=value?.let { runCatching { URI(it) }.getOrNull() } ?: return null
        return groupLinkId(inner,depth+1)
    }
    fun container()=query.param("containerid")?.takeIf { it.startsWith(GROUP_PREFIX) }?.drop(GROUP_PREFIX.length)
    val id=when {
        scheme=="sinaweibo" && host in setOf("groupinfo","groupchat") && path.isEmpty() ->
            query.param("group_id") ?: query.param("id") ?: container()
        scheme !in setOf("https","http") -> null
        host=="api.weibo.com" && path=="/chat" && uri.rawFragment?.startsWith("/chat?")==true ->
            uri.rawFragment.substringAfter('?').param("check_gid")
        host !in groupSites -> null
        path=="/sinaurl" -> wrapped(query.param("u"))
        path=="/feature/openapp" -> wrapped(query.param("scheme"))
        path.startsWith("/p/$GROUP_PREFIX") -> path.removePrefix("/p/$GROUP_PREFIX")
        path=="/client/version/group" || path=="/p/index" -> container()
        path=="/qr/groupchat" || path=="/qr/groupinfo" -> query.param("group_id") ?: query.param("id")
        path=="/message/chat" -> query.param("gid")
        else -> null
    }
    return id?.takeIf(::validGroupId)
}
