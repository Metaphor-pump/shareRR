package dev.sharerr

import java.net.URI
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

internal enum class ParagraphType { BODY, HEADING, QUOTE, CAPTION, IMAGE }
internal data class Paragraph(val type:ParagraphType,val html:String,val text:String,val image:Int=-1)
internal data class ArticleContent(val parts:List<Paragraph>,val images:List<String>) {
    val headings=parts.indices.filter { parts[it].type==ParagraphType.HEADING }
    fun find(term:String):List<Int> {
        val key=term.trim()
        return if(key.isEmpty()) emptyList() else parts.indices.filter {parts[it].text.contains(key,true)}
    }
}

internal fun isArticleLink(address:String):Boolean {
    val link=runCatching {URI(address)}.getOrNull() ?: return false
    if(link.scheme!="https" || link.userInfo!=null || link.port!=-1) return false
    val path=link.rawPath.orEmpty().trimEnd('/')
    return when(link.host?.lowercase()) {
        "weibo.com","www.weibo.com" -> path.matches(Regex("/ttarticle/x/m/show/id/[0-9]{1,32}")) ||
            path=="/ttarticle/p/show" &&
            link.rawQuery.orEmpty().split('&').any {it.matches(Regex("id=[0-9]{1,32}"))}
        "card.weibo.com" -> path.matches(Regex("/article/m/show/id/[0-9]{1,32}"))
        else -> false
    }
}

// Only parse HTML the post contains or a reader explicitly opened. No fetching
// from jsoup, no embedded browser code, and no resolving an arbitrary base URL.
internal fun articleContent(body:String,cover:String=""):ArticleContent {
    val root=Jsoup.parseBodyFragment(body.take(160000)).body()
    root.select("script,style,form,button,template,noscript,iframe,object,embed,video,audio,svg,[hidden],[aria-hidden=true]").remove()
    val parts=mutableListOf<Paragraph>()
    val images=mutableListOf<String>()
    safeImage(cover).takeIf { it.isNotBlank() }?.let { images.add(it) }
    val buffer=StringBuilder()
    val words=StringBuilder()
    fun escape(value:String)=value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;")
    fun flush(type:ParagraphType) {
        if(words.isNotBlank()) parts+=Paragraph(type,buffer.toString().trim(),words.toString().trim())
        buffer.clear()
        words.clear()
    }
    fun text(value:String,href:String?) {
        words.append(value)
        if(href!=null) buffer.append("<a href=\"").append(escape(href)).append("\">")
        buffer.append(escape(value))
        if(href!=null) buffer.append("</a>")
    }
    fun walk(node:Node,type:ParagraphType,href:String?,depth:Int) {
        if(depth>60 || parts.size>=5000) return
        if(node is TextNode) {
            val value=node.text()
            if(words.isNotEmpty() || value.isNotBlank()) text(value,href)
            return
        }
        if(node !is Element) return
        val style=node.attr("style").lowercase().replace(" ","")
        if("display:none" in style || "visibility:hidden" in style) return
        val tag=node.normalName()
        if(tag=="br" || tag=="hr") {
            flush(type)
            return
        }
        if(tag=="img") {
            val label=node.attr("alt").ifBlank {node.attr("title")}.take(150)
            if(label.startsWith('[') && label.endsWith(']') && label.length<=30) {
                text(label,href)
                return
            }
            val src=sequenceOf("data-original","data-src","src").map {safeImage(node.attr(it))}.firstOrNull {it.isNotBlank()}
            if(src==null) {
                if(label.isNotBlank()) text(label,href)
                return
            }
            flush(type)
            if(parts.isEmpty() && src==cover) return
            parts.add(Paragraph(ParagraphType.IMAGE,"",label,images.size))
            images.add(src)
            return
        }
        val next=when(tag) {
            "h1","h2","h3","h4","h5","h6" -> ParagraphType.HEADING
            "blockquote","q" -> ParagraphType.QUOTE
            "figcaption" -> ParagraphType.CAPTION
            else -> type
        }
        val block=next!=type || tag in setOf("div","section","article","p","li","figure","header","pre","tr")
        if(block) flush(type)
        if(tag=="li") text("• ",null)
        val dest=if(tag!="a") href else node.attr("href").takeIf {it.length in 1..2048 && readingTarget(it,"")!=null}
        for(child in node.childNodes()) walk(child,next,dest,depth+1)
        if(block) flush(next)
    }
    walk(root,ParagraphType.BODY,null,0)
    flush(ParagraphType.BODY)
    return ArticleContent(parts,images)
}
