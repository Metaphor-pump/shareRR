package dev.sharerr

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

data class Stream(val name: String, val url: String)

data class Attachment(
    val key: String, val small: String, val large: String,
    val video: Boolean = false, val seconds: Int = 0,
    val width: Int = 0, val height: Int = 0,
    val plays: String = "", val streams: List<Stream> = emptyList()
) {
    val tall get() = width > 0 && height >= width * 3L
    val gif get() = large.substringBefore('?').endsWith(".gif",ignoreCase=true)
    val wide get() = width > 0 && width >= height
}

internal fun mediaTime(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60)
        else String.format(Locale.ROOT,"%02d:%02d",s/60,s%60)
}

internal fun videoUrl(value: String): String {
    val url = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://") -> "https:" + value.removePrefix("http:")
        else -> value
    }
    return runCatching {
        val uri = URI(url)
        val host = uri.host?.lowercase() ?: return ""
        if (uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
            listOf("weibocdn.com","weibo.cn","weibo.com","sinaimg.cn","sina.com.cn","sina.cn")
                .any { host == it || host.endsWith(".$it") }) url else ""
    }.getOrDefault("")
}

private fun JSONObject.image(name: String): String =
    safeImage(optJSONObject(name)?.value("url") ?: value(name))

private fun JSONObject.tracks(): List<Stream> {
    val info = optJSONObject("media_info") ?: this
    val urls = optJSONObject("urls")
    return buildList {
        fun addUrl(name: String, raw: String?) {
            val url = videoUrl(raw.orEmpty())
            if (url.isNotEmpty()) add(Stream(name,url))
        }
        addUrl("默认",value("videoSrc"))
        addUrl("默认",value("video_src"))
        for ((key,label) in listOf("mp4_1080p_mp4" to "1080p","mp4_720p_mp4" to "720p",
            "mp4_hd_mp4" to "480p","mp4_ld_mp4" to "流畅")) addUrl(label,urls?.value(key))
        addUrl("高清",info.value("stream_url_hd"))
        addUrl("默认",info.value("stream_url"))
        addUrl("高清",info.value("mp4_hd_url"))
        addUrl("流畅",info.value("mp4_sd_url"))
        info.optJSONArray("playback_list")?.let { list ->
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i)?.optJSONObject("play_info") ?: continue
                addUrl(item.value("quality_desc").ifBlank { "线路 ${i+1}" },item.value("url"))
            }
        }
    }.distinctBy { it.url }
}

internal fun JSONObject.attachment(index: Int, forceVideo: Boolean = false): Attachment? {
    val data = optJSONObject("data") ?: this
    val cover = data.optJSONObject("page_pic")
    val info = data.optJSONObject("media_info") ?: data
    val large = data.image("large").ifBlank { data.image("original_pic") }
    val small = sequenceOf(data.image("url"),data.image("thumbnail_pic"),data.image("page_pic"),
        data.image("bmiddle"),info.image("poster"),large).firstOrNull { it.isNotBlank() }.orEmpty()
    val streams = data.tracks()
    val video = forceVideo || value("type") == "video" || data.value("type") == "video" ||
        streams.isNotEmpty() || data.has("videoSrc")
    if (!video && small.isBlank()) return null
    val geo = data.optJSONObject("large")?.optJSONObject("geo") ?: data.optJSONObject("geo") ?: cover ?: data
    val key = sequenceOf(data.value("pid"),data.value("object_id"),data.value("fid"),data.value("id"),
        small.substringBefore('?').substringAfterLast('/')).firstOrNull { it.isNotEmpty() }
        ?: "index-$index"
    return Attachment(key,small,large.ifBlank { small },video,
        info.optDouble("duration",data.optDouble("duration",0.0)).toInt().coerceAtLeast(0),
        geo.optInt("width"),geo.optInt("height"),data.value("play_count"),streams)
}

internal fun JSONObject.attachments(): List<Attachment> {
    val page = optJSONObject("page_info")
    val primary = page?.takeIf { it.value("type") == "video" || (it.value("type") !in setOf("music","audio","song") && it.optJSONObject("media_info") != null) }
        ?.attachment(0,true)
    val pics = optJSONArray("pics")?.takeIf { it.length()>0 }
    val mixed = optJSONObject("mix_media_info")?.optJSONArray("items")
    val items = when {
        mixed != null && mixed.length() > (pics?.length() ?: 0) -> mixed
        else -> pics ?: optJSONArray("pic_urls") ?: JSONArray()
    }
    val result = (0 until minOf(items.length(),100)).mapNotNull { i ->
        items.optJSONObject(i)?.attachment(i,flag("is_all_video"))
    }.toMutableList()
    if (primary == null) return result
    val clips = result.indices.filter { result[it].video }
    if (clips.isEmpty()) {
        result.add(primary)
    } else {
        // A page summary describes just one clip. Match by object, permalink or a sole video.
        val ids = optJSONArray("mix_media_ids")
        val index = clips.firstOrNull { i ->
            val clip = result[i]
            primary.key == clip.key || (page.value("url_ori").isNotEmpty() &&
                ids?.optString(i) == page.value("url_ori")) ||
                clip.streams.any { src -> primary.streams.any { it.url == src.url } }
        } ?: clips.singleOrNull()
        if (index != null) {
            val clip = result[index]
            result[index] = clip.copy(small=clip.small.ifEmpty { primary.small },
                seconds=clip.seconds.takeIf { it>0 } ?: primary.seconds,
                plays=primary.plays, streams=(clip.streams+primary.streams).distinctBy { it.url })
        }
    }
    return result
}

// Feed snapshots keep the order and covers. Short-lived playback URLs are resolved on demand.
internal fun Attachment.snapshot() = JSONObject().put("key",key).put("small",small).put("large",large)
    .put("video",video).put("seconds",seconds).put("width",width).put("height",height).put("plays",plays)

internal fun JSONArray.restoreMedia() = (0 until length()).map { index ->
    val data = getJSONObject(index)
    Attachment(data.value("key"),safeImage(data.value("small")),safeImage(data.value("large")),
        data.optBoolean("video"),data.optInt("seconds"),data.optInt("width"),data.optInt("height"),data.value("plays"))
}

data class Movie(val postId: String, val title: String, val clips: List<Attachment>, val index: Int) {
    init {
        require(postId.matches(digits) && clips.all { it.video } && index in clips.indices)
    }
    fun match(fresh: Post, selected: Int): Attachment? {
        if (fresh.id != postId) return null
        val original = clips[selected]
        val videos = fresh.media.filter { it.video }
        val same = videos.filter { it.key == original.key }
        if (same.size == 1) return same.single()
        if (videos.size == clips.size && videos[selected].key == original.key) return videos[selected]
        return null
    }
}

private const val linkAlphabet="0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

// Weibo's desktop permalink packs each seven decimal digits into a four-character URL segment.
internal fun permalinkId(key:String):String? {
    if(key.length !in 5..16 || key.any {it !in linkAlphabet}) return null
    val groups=key.reversed().chunked(4).asReversed().map { chars ->
        chars.reversed().fold(0) { acc,letter -> acc*62+linkAlphabet.indexOf(letter) }
    }
    if(groups.first()==0 || groups.any {it>9_999_999}) return null
    return groups.mapIndexed { index,n -> if(index==0) n.toString() else n.toString().padStart(7,'0') }.joinToString("")
}

internal fun statusId(link:String):String?=runCatching {
    val uri=URI(link)
    val host=uri.host?.lowercase()
    if(uri.scheme!="https" || host !in setOf("m.weibo.cn","weibo.com","www.weibo.com") ||
        uri.port!=-1 || uri.userInfo!=null) return null
    val path=uri.rawPath
    val value=Regex("/(?:detail|status)/([0-9a-zA-Z]{1,32})/?").matchEntire(path)?.groupValues?.get(1)
    if(value!=null) return if(digits.matches(value)) value else permalinkId(value)
    if(host=="m.weibo.cn") return null
    val key=Regex("/[0-9]{1,32}/([0-9a-zA-Z]{5,16})/?").matchEntire(path)?.groupValues?.get(1) ?: return null
    permalinkId(key)
}.getOrNull()
