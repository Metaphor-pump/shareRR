package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.net.URI

private val markup=Regex("<[^>]*>")
private val countText=Regex("""(?<![\d.])(\d[\d,]*(?:\.\d+)?\s*[万亿]?)\s*(新讨论|讨论|新帖子?)""")
private val countFirst=Regex("""^(新讨论|讨论|新帖子?)[：:\s]*(\d[\d,]*(?:\.\d+)?\s*[万亿]?)""")
private fun shownCount(raw:String,label:String):String? {
    val number=raw.trim().replace(" ","")
    if(number.none { it in '1'..'9' } || number.length>16) return null
    return number+label
}

internal fun JSONObject.discussionLabel():String {
    for(key in listOf("new_discussion_count","new_discuss_count","discussion_count","discuss_count")) {
        val count=optLong(key)
        if(count>0) return count.toString()+if(key.startsWith("new_")) "新讨论" else "讨论"
    }
    for(key in listOf("desc","description","content1","content2","desc1","desc2","tag_name","title","title_sub")) {
        val line=value(key).take(512).replace(markup,"").replace("&nbsp;"," ")
        countText.find(line)?.let { shownCount(it.groupValues[1],it.groupValues[2])?.let { result -> return result } }
        countFirst.find(line)?.let { shownCount(it.groupValues[2],it.groupValues[1])?.let { result -> return result } }
    }
    return ""
}

// Search cards in older timeline snapshots were stored with the generic "网页" type.
internal fun JSONObject.topicFeature(type:String,title:String,link:String):Feature? {
    val label=title.replace(markup,"").trim()
    val legacy=type=="网页" && label.startsWith('#') && label.endsWith('#') && runCatching {
        val uri=URI(link)
        uri.host=="m.weibo.cn" && uri.path=="/search" && uri.query.orEmpty().contains("containerid=231522")
    }.getOrDefault(false)
    if(!legacy && type !in setOf("search_topic","topic","话题")) return null
    val name=label.trim('#').trim()
    if(name.isBlank() || name.length>100 || '#' in name) return null
    return Feature("话题","#$name#",discussionLabel(),"",link,"")
}

internal fun JSONObject.postFeature():Feature? {
    val page=optJSONObject("page_info")?.feature()
    if(page!=null && page.kind!="话题") return page
    val tags=optJSONArray("tag_struct") ?: return page
    for(i in 0 until tags.length()) {
        val tag=tags.optJSONObject(i) ?: continue
        val raw=tag.value("tag_name").replace(markup,"").trim()
        val title=raw.substringBefore('·').trim().trim('#').trim()
        if(title.length !in 1..100) continue
        if(page!=null) {
            if(title==page.title.trim('#') && tag.discussionLabel().isNotEmpty())
                return page.copy(text=tag.discussionLabel())
        } else if(tag.value("tag_scheme").contains("searchall") || raw.startsWith("#") && raw.endsWith("#")) {
            return tag.topicFeature("话题",title,"")
        }
    }
    return page
}

// Only trust the topic header and a matching topic card. Post text and other
// suggested topics on the page can contain unrelated discussion counts.
internal fun JSONObject.topicHeader(title:String):String {
    val data=optJSONObject("data") ?: return ""
    val name=title.trim('#')
    fun read(row:JSONObject,header:Boolean):String {
        val label=sequenceOf("title_sub","title","page_title","name").map { row.value(it) }
            .firstOrNull(String::isNotBlank)?.replace(markup,"")?.trim()?.trim('#')?.trim().orEmpty()
        if(label!=name && !(header && label.isEmpty())) return ""
        return row.discussionLabel()
    }
    for(key in listOf("pageInfo","cardlistInfo","topic_info")) {
        val header=data.optJSONObject(key) ?: continue
        read(header,true).takeIf(String::isNotEmpty)?.let { return it }
        val items=header.optJSONArray("cardlist_head_cards") ?: continue
        for(i in 0 until minOf(6,items.length())) {
            val card=items.optJSONObject(i) ?: continue
            read(card,false).takeIf(String::isNotEmpty)?.let { return it }
        }
    }
    val cards=data.optJSONArray("cards") ?: return ""
    for(i in 0 until minOf(6,cards.length())) {
        val card=cards.optJSONObject(i) ?: continue
        if(!card.has("mblog")) read(card,false).takeIf(String::isNotEmpty)?.let { return it }
    }
    return ""
}

@Composable internal fun TopicTag(home:HomeModel,feature:Feature) {
    val night=LocalPalette.current.night
    val border=if(night) Color(0xff595959) else Color(0xffdddddd)
    val ink=if(night) Ink else Color(0xff666666)
    Row(Modifier.padding(top=12.dp,bottom=2.dp).heightIn(min=24.dp)
        .border(1.dp,border,CircleShape).clickable { home.searchTopic(feature.title) }
        .padding(start=5.dp,end=9.dp,top=2.dp,bottom=2.dp),verticalAlignment=Alignment.CenterVertically) {
        Image(painterResource(R.drawable.topic_hot),"热搜",Modifier.width(17.dp).height(9.dp))
        Text(feature.title.trim('#'),modifier=Modifier.padding(start=6.dp).weight(1f,fill=false),
            color=ink,fontSize=12.sp,lineHeight=18.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        if(feature.text.isNotBlank()) Text("  ·  "+feature.text,color=ink,fontSize=12.sp,lineHeight=18.sp,maxLines=1)
    }
}
