package dev.sharerr

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/** A place explicitly attached by the author. The post's IP region is unrelated. */
data class PostPlace(val title:String,val container:String,val summary:String="",val link:String="") {
    val name get()=title.substringAfter('·').trim().ifBlank {title}
    val city get()=title.substringBefore('·',"").trim()
    val label get()=if(city.isBlank() || city==name) name else "$name · $city"
    val web get()=if(container.isNotEmpty()) HOME+"p/"+container else link
    fun json()=JSONObject().put("type","place").put("page_title",title).put("page_id",container)
        .put("desc",summary).put("page_url",link)
}

internal val placeContainer=Regex("100101[A-Za-z0-9_-]{1,114}")
private val poiId=Regex("[A-Za-z0-9_-]{1,114}")
private val placeHosts=setOf("weibo.com","www.weibo.com","m.weibo.cn","weibo.cn","place.weibo.com")
private val tagMarkup=Regex("<[^>]*>")
private val visitCount=Regex("""\d+\s*人来过.*\d+\s*条微博""")
private fun String.placeText()=take(1000).replace(tagMarkup,"").replace("&nbsp;"," ").trim()
private fun String.asPlaceId()=removePrefix("1022:").takeIf(placeContainer::matches).orEmpty()
private fun String.asPoi()=when {
    matches(placeContainer) -> this
    matches(poiId) && this!="0" -> "100101"+this
    else -> ""
}

private fun weiboPlaceUri(raw:String):URI? {
    val url=when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("/") -> HOME+raw.drop(1)
        else -> raw
    }
    val uri=runCatching {URI(url.replace("&amp;","&"))}.getOrNull() ?: return null
    if(uri.userInfo!=null || uri.port!=-1) return null
    return uri.takeIf { (it.scheme in setOf("https","http") && it.host?.lowercase() in placeHosts) ||
        (it.scheme=="sinaweibo" && it.host in setOf("pageinfo","place","cardlist")) }
}

private fun URI.placeId():String {
    val wrapped=redirectTarget()?.let(::weiboPlaceUri)
    return (wrapped ?: this).directPlaceId()
}

private fun URI.directPlaceId():String {
    val path=path.orEmpty().trimEnd('/')
    if(path.startsWith("/p/")) path.removePrefix("/p/").asPlaceId().takeIf {it.isNotEmpty()}?.let {return it}
    if(scheme!="sinaweibo" && path !in setOf("/p/index","/p","/place","/page","/page/100101","")) return ""
    for(field in rawQuery.orEmpty().split('&')) {
        val value=runCatching {URLDecoder.decode(field.substringAfter('=',""),"UTF-8")}.getOrNull() ?: continue
        val id=when(field.substringBefore('=')) {
            "containerid","pageid","page_id" -> value.asPlaceId()
            "poiid" -> value.asPoi()
            else -> ""
        }
        if(id.isNotEmpty()) return id
    }
    return ""
}

internal fun JSONObject.pagePlace(explicit:Boolean=false):PostPlace? {
    val title=sequenceOf("page_title","title","url_title","tag_name").map {value(it).placeText()}
        .firstOrNull(String::isNotBlank)?.take(160) ?: return null
    val urls=sequenceOf("page_url","url","scheme","object_url","long_url","tag_scheme")
        .map(::value).filter(String::isNotBlank).mapNotNull(::weiboPlaceUri).toList()
    val id=sequenceOf("page_id","pageid","containerid","object_id").map {value(it).asPlaceId()}
        .firstOrNull(String::isNotEmpty) ?: urls.map {it.placeId()}.firstOrNull(String::isNotEmpty)
        ?: value("poiid").asPoi()
    val type=value("type")
    val summary=value("desc").placeText().ifBlank {
        listOf(value("content1"),value("content2")).map {it.placeText()}.filter(String::isNotEmpty).joinToString(" · ")
    }.take(1000)
    // Older snapshots only preserved the generic web card and its visit statistics.
    val stats='·' in title && visitCount.containsMatchIn(summary) && urls.isNotEmpty()
    if(!explicit && id.isEmpty() && type !in setOf("place","poi","地点") &&
        value("object_type")!="place" && value("page_type")!="place" && !stats) return null
    val city=value("city_name").placeText()
    val full=if(city.isNotBlank() && city!=title && '·' !in title) "$city·$title" else title
    val web=urls.firstOrNull { it.scheme!="sinaweibo" }?.toString()?.replaceFirst("http://","https://").orEmpty()
    return PostPlace(full,id,summary,web)
}

internal fun JSONObject.postPlace(page:PostPlace?):PostPlace? {
    val annotations=optJSONArray("annotations")
    val annotation=(0 until (annotations?.length() ?: 0)).firstNotNullOfOrNull {
        annotations?.optJSONObject(it)?.optJSONObject("place")?.pagePlace(explicit=true)
    }
    if(page!=null) return if(page.container.isBlank() && annotation!=null &&
        annotation.name==page.name) page.copy(container=annotation.container) else page
    if(annotation!=null) return annotation
    for(key in listOf("url_struct","tag_struct")) {
        val rows=optJSONArray(key) ?: continue
        for(i in 0 until rows.length()) {
            val row=rows.optJSONObject(i) ?: continue
            row.pagePlace()?.let { return it }
        }
    }
    return null
}

internal fun Char.linkPadding()=isWhitespace() || this=='\u200b' || this=='\ufeff' || this=='\u2060'
private fun String.compactPlace()=filterNot {it.linkPadding() || it=='\uFFFC'}

// A matching terminal hyperlink is redundant. Never remove an author's unlinked place name.
internal fun PostPlace.matchesSuffix(text:String,url:String):Boolean {
    val label=text.compactPlace()
    if(label!=title.compactPlace() && label!=this.label.compactPlace() && label!=name.compactPlace()) return false
    val uri=weiboPlaceUri(url) ?: return runCatching {URI(url).shortAddress()!=null}.getOrDefault(false)
    val target=uri.placeId()
    if(target.isNotEmpty()) return container.isEmpty() || target==container
    if(uri.toString().replaceFirst("http://","https://")==link) return true
    return uri.redirectTarget()?.let { runCatching {URI(it).shortAddress()!=null}.getOrDefault(false) } ?: false
}
