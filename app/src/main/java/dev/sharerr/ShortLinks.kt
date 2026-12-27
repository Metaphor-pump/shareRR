package dev.sharerr

import kotlinx.coroutines.*
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder

private val shortPath=Regex("/[A-Za-z0-9_-]{1,64}/?")
private val videoId=Regex("(?:[0-9]{1,8}:)?[0-9]{1,32}")
private val videoRoute=Regex("/(?:tv/(?:show|v)|s/video)/([^/]+)/*")
private val weiboHosts=setOf("weibo.com","www.weibo.com","m.weibo.cn","weibo.cn","www.weibo.cn","video.weibo.com","card.weibo.com","api.weibo.com")

internal fun URI.shortAddress():String? {
    if(!host.equals("t.cn",true) || scheme?.lowercase() !in setOf("http","https") ||
        userInfo!=null || port!=-1 || !shortPath.matches(rawPath.orEmpty())) return null
    return "https://t.cn"+rawPath.trimEnd('/')
}

internal fun URI.videoKey():String? {
    if(host?.lowercase() !in weiboHosts || userInfo!=null || port!=-1) return null
    val key=videoRoute.matchEntire(path.orEmpty())?.groupValues?.get(1) ?:
        if(path in setOf("/show","/tv/show","/s/video","/s/video/show")) query.orEmpty().split('&')
            .singleOrNull {it.startsWith("fid=") || it.startsWith("object_id=")}?.substringAfter('=')
        else null
    return key?.takeIf { it.matches(videoId) }
}

internal fun URI.redirectTarget():String? {
    if(userInfo!=null || port!=-1 || host?.lowercase() !in weiboHosts) return null
    val name=when(path) {
        "/sinaurl" -> "u"
        "/s/url" -> "url"
        else -> return null
    }
    val raw=rawQuery?.split('&')?.singleOrNull { it.startsWith("$name=") } ?: return null
    return runCatching { URLDecoder.decode(raw.substringAfter('='),"UTF-8") }.getOrNull()
}

// Only connect to t.cn. Never follow redirects with the user's login session or fetch arbitrary hosts.
internal suspend fun resolveShortLink(start:String,redirect:suspend (String)->String?):ReadingTarget? {
    var address=start
    val seen=mutableSetOf<String>()
    repeat(5) {
        val uri=runCatching { URI(address) }.getOrNull() ?: return null
        if(uri.userInfo!=null || uri.port!=-1 || uri.scheme !in setOf("http","https") || !seen.add(address)) return null
        val short=uri.shortAddress()
        val wrapper=uri.redirectTarget()
        when {
            short!=null -> {
                val location=redirect(short) ?: return null
                address=runCatching { URI(short).resolve(location).toString() }.getOrNull() ?: return null
            }
            wrapper!=null -> address=wrapper
            else -> {
                val safe=if(uri.scheme=="http" && uri.host?.lowercase() in weiboHosts) "https:"+address.substringAfter(':') else address
                return readingTarget(safe,"")
            }
        }
    }
    return null
}

internal suspend fun shortRedirect(address:String):String?=withContext(Dispatchers.IO) {
    val uri=URI(address)
    require(uri.shortAddress()==address)
    val connection=uri.toURL().openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects=false
        connection.connectTimeout=3000
        connection.readTimeout=3000
        connection.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Mobile Safari/537.36")
        when(connection.responseCode) {
            in 300..399 -> connection.getHeaderField("Location")
            200 -> connection.inputStream.bufferedReader().use { reader ->
                val buffer=CharArray(32768)
                var size=0
                while(size<buffer.size) {
                    val n=reader.read(buffer,size,buffer.size-size)
                    if(n<=0) break
                    size+=n
                }
                shortLanding(String(buffer,0,size))
            }
            else -> null
        }
    } finally { connection.disconnect() }
}

// Some short links return a landing page instead of a Location header. Never execute its scripts.
internal fun shortLanding(html:String):String? {
    val doc=org.jsoup.Jsoup.parse(html)
    val refresh=doc.selectFirst("meta[http-equiv=refresh]")?.attr("content")
    val url=refresh?.let { Regex("""(?i)^\s*\d+\s*;\s*url\s*=\s*(.+)$""").matchEntire(it)?.groupValues?.get(1) }
    if(url!=null) return url.trim().trim('\'', '"')
    val jump=Regex("""(?:window\.)?location(?:\.href\s*=|\.replace\()\s*['"](https?://[^'"]+)['"]""")
    return doc.select("script").firstNotNullOfOrNull { jump.find(it.data())?.groupValues?.get(1) }
}
