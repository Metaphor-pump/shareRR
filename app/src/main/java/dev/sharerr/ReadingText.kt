package dev.sharerr

import android.content.Intent
import android.text.Html
import android.text.style.URLSpan
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.core.text.htmlEncode
import java.net.URI
import java.net.URLDecoder

internal sealed interface ReadingTarget {
    data class Short(val url:String):ReadingTarget
    data class Video(val url:String,val key:String):ReadingTarget
    data class Group(val info:ChatGroupLink):ReadingTarget
    data class Person(val uid:String):ReadingTarget
    data class Post(val id:String):ReadingTarget
    data class Mention(val name:String):ReadingTarget
    data class Topic(val title:String):ReadingTarget
    data class Picture(val url:String):ReadingTarget
    data class Web(val href:String,val local:Boolean):ReadingTarget
}

private val pictureExtension=Regex("""\.(?:jpe?g|png|gif|webp|avif|bmp|heic)$""",RegexOption.IGNORE_CASE)
private val sinaRedirects=setOf("weibo.cn","www.weibo.cn","m.weibo.cn")
private fun isImageHost(host:String)=host.endsWith(".sinaimg.cn") || host.endsWith(".sinaimg.com")

// A repost can have a separate "查看图片" link per author. The mobile
// site wraps each CDN URL in a single percent-encoded sinaurl parameter.
private fun pictureLink(uri:URI,host:String,label:String):String? {
    val wrapped=host in sinaRedirects && uri.rawPath.trimEnd('/')=="/sinaurl"
    if(!wrapped && !isImageHost(host)) return null
    val raw=if(wrapped) {
        val field=uri.rawQuery?.split('&')?.singleOrNull { it.startsWith("u=") } ?: return null
        runCatching { URLDecoder.decode(field.substring(2),"UTF-8") }.getOrNull() ?: return null
    } else uri.toString()
    val url=safeImage(raw).ifEmpty { return null }
    val image=if(wrapped) URI(url) else uri
    if(!isImageHost(image.host.lowercase())) return null
    val path=image.rawPath
    if(path.substringAfterLast('/').isEmpty()) return null
    if(!pictureExtension.containsMatchIn(path) && !(label.trim()=="查看图片" && path.startsWith("/large/"))) return null
    return url
}

internal fun readingTarget(url:String,label:String):ReadingTarget? {
    val clean=url.trim()
    if(clean.contains('\\') || clean.any { it.code<32 }) return null
    val resolved=when {
        clean.startsWith("//") -> "https:$clean"
        clean.startsWith('/') -> "https://m.weibo.cn$clean"
        else -> clean
    }
    val uri=runCatching { URI(resolved) }.getOrNull()
    if(uri!=null) groupLinkId(uri)?.let { id ->
        return ReadingTarget.Group(ChatGroupLink(id,label.trim().take(100)))
    }
    val host=uri?.host?.lowercase()
    val valid=uri!=null && !host.isNullOrBlank() && uri.userInfo==null && uri.port<0 &&
        uri.scheme?.lowercase() in setOf("https","http")
    if(clean.isNotBlank() && !valid) return null
    if(valid) {
        uri.shortAddress()?.let { return ReadingTarget.Short(it) }
        uri.videoKey()?.let { return ReadingTarget.Video("https:"+resolved.substringAfter(':'),it) }
        pictureLink(uri,host,label)?.let {return ReadingTarget.Picture(it)}
        uri.redirectTarget()?.let { raw ->
            runCatching { URI(raw).shortAddress() }.getOrNull()?.let { return ReadingTarget.Short(it) }
        }
    }
    val local=host=="m.weibo.cn"
    if(valid && (local || host=="weibo.com" || host=="www.weibo.com")) {
        val path=uri.rawPath.orEmpty().trimEnd('/')
        statusId(resolved)?.let {return ReadingTarget.Post(it)}
        if(path.startsWith("/k/") && uri.path.removePrefix("/k/").trim('/').isNotBlank()) {
            val topic=uri.path.removePrefix("/k/").trim('/','#').take(100)
            return ReadingTarget.Topic("#"+topic+"#")
        }
        Regex("""/(?:u|profile)/([0-9]{1,32})""").matchEntire(path)?.let {
            return ReadingTarget.Person(it.groupValues[1])
        }
        Regex("""/(?:status|detail)/([0-9]{1,32})""").matchEntire(path)?.let {
            return ReadingTarget.Post(it.groupValues[1])
        }
        if(label.startsWith('#') && label.endsWith('#') && label.length>2)
            return ReadingTarget.Topic(label)
        if(label.startsWith('@') && label.length>1) return ReadingTarget.Mention(label.drop(1))
    }
    if(valid) return ReadingTarget.Web(if(local) resolved.removePrefix("http://").removePrefix("https://").substringAfter('/',"") else resolved,local)
    return when {
        label.startsWith('@') && label.length>1 -> ReadingTarget.Mention(label.drop(1))
        label.startsWith('#') && label.endsWith('#') && label.length>2 -> ReadingTarget.Topic(label)
        else -> null
    }
}

internal fun HomeModel.followLink(target:ReadingTarget) {
    when(target) {
        is ReadingTarget.Short -> expandShort(target.url)
        is ReadingTarget.Video -> {
            val match=(sequenceOf(detail?.post)+timeline.posts.asSequence()).filterNotNull()
                .flatMap {sequenceOf(it,it.repost).filterNotNull()}.map { post ->
                    post to post.media.filter { it.video }.indexOfFirst { it.key==target.key }
                }.firstOrNull { it.second>=0 }
            if(match!=null) play(match.first,match.second) else openFeature(target.url,"微博视频")
        }
        is ReadingTarget.Group -> showChatGroup(target.info)
        is ReadingTarget.Person -> showPerson(target.uid)
        is ReadingTarget.Post -> openStatus(HOME+"detail/"+target.id)
        is ReadingTarget.Mention -> {
            val author=sequenceOf(detail?.post).filterNotNull().plus(timeline.posts.asSequence())
                .flatMap { listOfNotNull(it,it.repost).asSequence() }
                .find { it.author==target.name && it.authorId.matches(digits) }
            if(author!=null) showPerson(author.authorId,author.author,author.avatar)
            else search(target.name,SearchKind.USERS)
        }
        is ReadingTarget.Topic -> searchTopic(target.title)
        is ReadingTarget.Picture -> linkedPhotos=Preview(listOf(target.url),0)
        is ReadingTarget.Web -> {
            if(!target.local && isArticleLink(target.href)) openFeature(target.href,"头条文章")
            else if(target.local) open(target.href,"微博")
            else {
                val context=getApplication<android.app.Application>()
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW,target.href.toUri())
                        .addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch(_:android.content.ActivityNotFoundException) {
                    Toast.makeText(context,"没有可用的浏览器",Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

private val imageTag=Regex("""<img[^>]*(?:alt|title)=["']([^"']*)["'][^>]*>""",RegexOption.IGNORE_CASE)
private val plainLinks=Regex("""https?://[^\s，。！？、【】<>]+|#[^#\n]{1,100}#|@[\p{L}\p{N}_-]+""")
private val faceCode=Regex("""\[[^\[\]\n]{1,28}\]""")
private data class Tap(val start:Int,val end:Int,val target:ReadingTarget)

private class InlinePictures {
    val site=MotionSite()
    var layout:TextLayoutResult?=null

    fun preview(links:List<Tap>,clicked:Tap):Preview {
        val bounds=site.frame()
        val text=layout
        val frames=mutableMapOf<Int,Rect>()
        if(bounds!=null && text!=null) {
            val visibleEnd=text.getLineEnd(text.lineCount-1,visibleEnd=true)
            links.forEachIndexed { i,tap ->
                if(tap.start>=visibleEnd) return@forEachIndexed
                val local=text.getPathForRange(tap.start,minOf(tap.end,visibleEnd)).getBounds()
                val frame=local.translate(bounds.topLeft).intersect(bounds)
                if(!frame.isEmpty && frame.isFinite) frames[i]=frame
            }
        }
        return Preview(links.map { (it.target as ReadingTarget.Picture).url },links.indexOf(clicked),frames=frames)
    }
}

internal fun decodedText(html:String)=Html.fromHtml(imageTag.replace(html) {
    it.groupValues[1].htmlEncode()
},Html.FROM_HTML_MODE_COMPACT)

internal val Post.singleVideo get() = media.singleOrNull()?.video == true

private val videoPage = Regex("""(?i)^(?:https?:)?//(?:(?:www\.|m\.)?weibo\.(?:com|cn)/tv/(?:show/|v/)|video\.weibo\.com/show\?|m\.weibo\.cn/s/video/)""")

// Work in decoded span offsets so the remaining links and emoji keep their original positions.
internal fun videoSuffixStart(text:String,start:Int,end:Int,url:String):Int? {
    if(start !in text.indices || end !in (start+1)..text.length) return null
    if((end until text.length).any { !text[it].linkPadding() }) return null
    val label=text.substring(start,end).trim(Char::linkPadding)
    val generated=label=="微博视频" || label.endsWith("的微博视频") || label.endsWith("的秒拍视频")
    if(!generated && !(videoPage.containsMatchIn(url) && (label==url || label=="视频" || label=="网页链接"))) return null
    return text.take(start).trimEnd(Char::linkPadding).length
}

internal fun postBody(decoded:android.text.Spanned,spans:Array<URLSpan>,
                      singleVideo:Boolean,place:PostPlace?):String {
    val source=decoded.toString().replace('\uFFFC',' ')
    if(!singleVideo && place==null) return source
    var body=source
    var location=place
    var video=singleVideo
    for(span in spans.sortedByDescending { decoded.getSpanEnd(it) }) {
        val start=decoded.getSpanStart(span)
        val end=decoded.getSpanEnd(span)
        if(start<0 || end<=start || end>body.length) continue
        if((end until body.length).any { !body[it].linkPadding() }) break
        val url=span.url.orEmpty()
        if(location!=null && location.matchesSuffix(body.substring(start,end),url)) {
            body=body.take(start).trimEnd { it.linkPadding() }
            location=null
        } else if(video) {
            val cut=videoSuffixStart(body,start,end,url) ?: break
            body=body.take(cut)
            video=false
        } else break
        if(location==null && !video) break
    }
    return body
}

@Composable internal fun Rich(
    html:String,home:HomeModel?,modifier:Modifier=Modifier,prefix:String="",body:Boolean=false,
    prefixUid:String="",maxLines:Int=Int.MAX_VALUE,card:Boolean=false,singleVideo:Boolean=false,mine:Boolean=false,chat:Boolean=false,place:PostPlace?=null
) {
    val context=LocalContext.current
    val faces=remember(context) { readerFaces(context) }
    val link=if(mine) androidx.compose.ui.graphics.Color.White else if(card) Aqua else TealText
    val prefs=LocalPrefs.current
    val highlight=LocalSearchHighlight.current
    val (value,embedded,pictures)=remember(html,home,prefix,prefixUid,link,highlight,card,singleVideo,mine,place) {
        val decoded=decodedText(html)
        val spans=decoded.getSpans(0,decoded.length,URLSpan::class.java)
        val raw=postBody(decoded,spans,singleVideo,place)
        val startOffset=if(card) raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0) else 0
        val text=prefix+raw.substring(startOffset).trimEnd()
        val starts=prefix.length-startOffset
        val taps=mutableListOf<Tap>()
        fun add(start:Int,end:Int,target:ReadingTarget?) {
            if(target!=null && start>=0 && end<=text.length && end>start &&
                taps.none { it.start<end && start<it.end }) taps+=Tap(start,end,target)
        }
        if(prefixUid.matches(digits)) add(0,prefix.trimEnd().trimEnd(':','：').length,ReadingTarget.Person(prefixUid))
        for(span in spans) {
            val lo=(decoded.getSpanStart(span)+starts).coerceAtLeast(prefix.length)
            val hi=(decoded.getSpanEnd(span)+starts).coerceAtMost(text.length)
            if(hi>lo && (!card || text.substring(lo,hi)!="全文")) add(lo,hi,readingTarget(span.url.orEmpty(),text.substring(lo,hi)))
        }
        for(match in plainLinks.findAll(text)) {
            val token=if(match.value.startsWith("http")) match.value.trimEnd('.',',',';',')','）','」','』','”') else match.value
            add(match.range.first,match.range.first+token.length,readingTarget(if(token.startsWith("http")) token else "",token))
        }
        val groupIcons=taps.filter { it.target is ReadingTarget.Group }.map { it.start }.sorted()
        // Replace the mobile site's inline pictogram or a space without shifting subsequent links.
        val iconSlots=groupIcons.filter { text[it].isWhitespace() }.toSet()
        val photoLinks=taps.filter { it.target is ReadingTarget.Picture }.sortedBy {it.start}
        val pictures=if(home!=null && photoLinks.isNotEmpty()) InlinePictures() else null
        val images=mutableMapOf<String,InlineTextContent>()
        val style=SpanStyle(color=link,textDecoration=if(mine) TextDecoration.Underline else TextDecoration.None)
        val styles=TextLinkStyles(style=style,focusedStyle=style,hoveredStyle=style,pressedStyle=style)
        val result=buildAnnotatedString {
            var offset=0
            fun appendText(end:Int) {
                for(slot in iconSlots) if(slot in offset until end) {
                    append(text.substring(offset,slot))
                    images.getOrPut("group") {
                        InlineTextContent(Placeholder(1.12.em,1.em,PlaceholderVerticalAlign.TextCenter)) {
                            Icon(Icons.Default.People,null,tint=link)
                        }
                    }
                    appendInlineContent("group"," ")
                    offset=slot+1
                }
                append(text.substring(offset,end))
            }
            for(match in faceCode.findAll(text)) {
                val face=faces.weibo[match.value] ?: continue
                appendText(match.range.first)
                images.getOrPut(face.text) {
                    InlineTextContent(Placeholder(1.18.em,1.18.em,PlaceholderVerticalAlign.TextCenter)) {
                        Image(painterResource(face.image),null)
                    }
                }
                appendInlineContent(face.text,face.text)
                offset=match.range.last+1
            }
            appendText(text.length)
            if(prefix.isNotEmpty()) addStyle(SpanStyle(color=link),0,prefix.length)
            if(highlight.isNotBlank()) {
                var at=text.indexOf(highlight,ignoreCase=true)
                while(at>=0) {
                    addStyle(SpanStyle(color=link,fontWeight=FontWeight.Medium),at,at+highlight.length)
                    at=text.indexOf(highlight,at+highlight.length,ignoreCase=true)
                }
            }
            if(card && text.endsWith("全文")) addStyle(SpanStyle(color=link),text.length-2,text.length)
            for(tap in taps) {
                if(home==null) addStyle(style,tap.start,tap.end)
                else addLink(LinkAnnotation.Clickable("link-"+tap.start,styles) {
                    if(pictures!=null && tap.target is ReadingTarget.Picture) home.linkedPhotos=pictures.preview(photoLinks,tap)
                    else home.followLink(tap.target)
                },tap.start,tap.end)
            }
        }
        Triple(result,images,pictures)
    }
    if(value.isNotEmpty()) Text(value,if(pictures!=null) modifier.track(pictures.site) else modifier,
        onTextLayout={ pictures?.layout=it },
        color=if(mine) androidx.compose.ui.graphics.Color.White else Ink,fontSize=if(chat) 16.sp else (prefs.font-if(body) .45f else 1.4f).sp,
        lineHeight=if(chat) 23.sp else (prefs.font+if(body) 10.5f+prefs.gap else 6.5f+prefs.gap).sp,inlineContent=embedded,
        maxLines=maxLines,overflow=TextOverflow.Ellipsis)
}

private var faceTable:Faces?=null
internal fun readerFaces(context:android.content.Context):Faces=
    faceTable ?: Faces(context.applicationContext).also { faceTable=it }

