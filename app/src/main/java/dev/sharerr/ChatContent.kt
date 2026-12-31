package dev.sharerr

import org.json.JSONArray
import org.json.JSONObject

data class ChatPicture(val small:String,val original:String)
data class ChatShare(val title:String,val summary:String,val url:String,val cover:String,val shortUrl:String="") {
    internal val target get()=readingTarget(url,title)
}

private fun JSONObject.firstString(vararg keys:String):String =
    keys.firstNotNullOfOrNull { (opt(it) as? String)?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()

private fun JSONObject.imageUrl(vararg keys:String):String {
    for(key in keys) {
        val raw=optJSONObject(key)?.firstString("url","src") ?: firstString(key)
        safeImage(raw).takeIf { it.isNotEmpty() }?.let { return it }
    }
    return ""
}

private fun JSONArray.objects()=(0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONObject.children(key:String):List<JSONObject> =
    optJSONArray(key)?.objects() ?: listOfNotNull(optJSONObject(key))

private fun JSONObject.picture():ChatPicture? {
    val full=imageUrl("original_image","original_pic","original","large","large_pic","pic_big")
    val small=imageUrl("thumbnail","preview_image","thumbnail_pic","bmiddle_pic","bmiddle","small","url")
    if(full.isEmpty() && small.isEmpty()) return null
    return ChatPicture(small.ifEmpty { full },full.ifEmpty { small })
}

private val inlinePhoto=Regex("""(?i)<img\b[^>]*?\bsrc\s*=\s*["']([^"']+)["'][^>]*>""")
internal fun chatPictures(msg:JSONObject,text:String):List<ChatPicture> = buildList {
    for(node in msg.children("attachment")+msg) {
        if(node!==msg || node.has("original_pic") || node.has("original_image"))
            node.picture()?.let { add(it) }
        for(key in listOf("pics","images","pic_infos")) {
            val map=node.optJSONObject(key)
            val entries=if(map!=null && map.picture()==null) map.keys().asSequence().mapNotNull { map.optJSONObject(it) }.toList()
                else node.children(key)
            entries.mapNotNullTo(this) { it.picture() }
        }
    }
    for(match in inlinePhoto.findAll(text)) {
        val url=safeImage(match.groupValues[1].replace("&amp;","&"))
        if(url.isNotBlank() && listOf("/large/","/bmiddle/","/mw690/","/original/").any { it in url })
            add(ChatPicture(url,url))
    }
}.distinctBy { it.original }

private fun JSONObject.share():ChatShare? {
    val info=optJSONObject("info") ?: this
    val obj=optJSONObject("object")?.let { it.optJSONObject("object") ?: it } ?: this
    val post=optJSONObject("status") ?: optJSONObject("mblog")
    val author=post?.optJSONObject("user") ?: optJSONObject("user")
    val name=author?.firstString("screen_name","name").orEmpty()
    fun JSONObject.id()=value("idstr").ifBlank { value("id") }.ifBlank { value("mid") }
        .takeIf { it.matches(digits) && it!="0" }
    val direct=when {
        post!=null -> post.id()?.let { "https://m.weibo.cn/detail/$it" }
        author!=null -> author.id()?.let { "https://m.weibo.cn/u/$it" }
        else -> null
    }
    val url=listOfNotNull(direct,info.firstString("url_long","long_url"),obj.firstString("object_url","page_url","url"),
        info.firstString("url_short","short_url","url","scheme")).firstOrNull {
        it.isNotBlank() && readingTarget(it,"")!=null
    } ?: return null
    val title=when {
        post!=null -> if(name.isBlank()) "分享的微博" else "@$name 的微博"
        author!=null && name.isNotBlank() -> "@$name"
        else -> obj.firstString("display_name","title","page_title","url_title").ifBlank {
            info.firstString("title","url_title").ifBlank { "分享的链接" }
        }
    }
    val summary=post?.firstString("text_raw","text").orEmpty().ifBlank { obj.firstString("summary","description","desc") }
    val cover=post?.imageUrl("thumbnail_pic","bmiddle_pic","original_pic").orEmpty()
        .ifBlank { post?.children("pics")?.firstOrNull()?.picture()?.small.orEmpty() }
        .ifBlank { obj.imageUrl("image","page_pic","pic","url_pic","cover_image") }
        .ifBlank { author?.imageUrl("profile_image_url","avatar_large").orEmpty() }
    return ChatShare(title,summary,url,cover,info.firstString("url_short","short_url"))
}

internal fun chatShares(msg:JSONObject):List<ChatShare> = buildList {
    for(node in listOf(msg)+msg.children("attachment")+msg.children("data")) {
        for(key in listOf("url_objects","url_struct","card","page_info"))
            node.children(key).mapNotNullTo(this) { it.share() }
        if(node.has("status") || node.has("mblog") || node.has("url_long") ||
            node!==msg && node.has("title") && node.has("url")) node.share()?.let { add(it) }
    }
}.distinctBy { it.url }

internal fun ChatPage.enriched(history:JSONObject,peer:ChatPeer):ChatPage {
    if(!peer.group || history.has("error") || history.optInt("error_code")!=0 ||
        history.has("gid") && history.value("gid")!=peer.id) return this
    val extra=history.optJSONArray("messages")?.objects()?.associateBy { it.value("idstr").ifBlank { it.value("id") } }
        ?: return this
    return copy(newestFirst=newestFirst.map { line ->
        val msg=extra[line.id] ?: return@map line
        if(msg.has("gid") && msg.value("gid")!=peer.id || line.uid.isBlank() ||
            msg.value("from_uid").ifBlank { msg.optJSONObject("from_user")?.value("id").orEmpty() }!=line.uid) return@map line
        val shares=line.shares.ifEmpty { chatShares(msg) }
        val pictures=line.pictures.ifEmpty { chatPictures(msg,"") }
        line.copy(shares=shares,reference=line.reference ?: chatReference(msg),photo=pictures.firstOrNull()?.small.orEmpty(),
            full=pictures.firstOrNull()?.original.orEmpty(),extraPictures=pictures.drop(1))
    })
}
