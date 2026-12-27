package dev.sharerr

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal data class SharedInput(val text:String,val photos:List<Uri>,val video:Uri?=null) {
    companion object {
        fun parse(intent:Intent):SharedInput?=runCatching {
            val multiple=intent.action==Intent.ACTION_SEND_MULTIPLE
            if(!multiple && intent.action!=Intent.ACTION_SEND) return null
            val text=intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().take(15000)
            val type=intent.type.orEmpty()
            val video=type.startsWith("video/") && !multiple
            val streams=if(type.startsWith("image/") || video) {
                val items=if(multiple) IntentCompat.getParcelableArrayListExtra(intent,Intent.EXTRA_STREAM,Uri::class.java).orEmpty()
                    else listOfNotNull(IntentCompat.getParcelableExtra(intent,Intent.EXTRA_STREAM,Uri::class.java))
                val clip=intent.clipData
                (items+List(minOf(clip?.itemCount ?: 0,32)) { clip?.getItemAt(it)?.uri }.filterNotNull()).distinct()
                    .filter { it.scheme=="content" && !it.authority.isNullOrBlank() &&
                        it.authority?.substringAfterLast('@')!="dev.sharerr.postimages" }
            } else emptyList()
            if(video) streams.singleOrNull()?.let { SharedInput(text,emptyList(),it) }
            else if(text.isBlank() && streams.isEmpty()) null else SharedInput(text,streams)
        }.getOrNull()
    }
}
internal class DraftDestination(val store:PublishStore):Destination {
    var revision by mutableIntStateOf(0)
    override fun close() {}
}
internal data class SavedDraft(val key:String,val type:PublishKind,val text:String,val stamp:Long,
    val count:Int,val audience:Audience,val post:Post?,val target:Entry?,val editing:Boolean,val scheduled:Long=0L,val video:Boolean=false) {
    val draft get()=when(type) {
        PublishKind.NEW -> null
        PublishKind.REPOST -> Draft(Section.REPOST,target)
        PublishKind.COMMENT -> Draft(Section.COMMENT)
        PublishKind.REPLY -> Draft(Section.CHILD,target)
    }
    companion object {
        fun parse(key:String,json:JSONObject):SavedDraft {
            val parts=key.split('-')
            val kind=PublishKind.valueOf(parts[1])
            val target=json.optJSONObject("target")?.let {
                Entry(it.getString("id"),it.value("uid"),it.value("name"),"",it.value("text"),0L,"",0,false,false)
            } ?: parts.getOrNull(3)?.takeIf { it.matches(digits) }?.let {
                Entry(it,"","评论 "+it,"","",0L,"",0,false,false)
            }
            val post=json.value("post").takeIf { it.isNotBlank() }?.let {
                TimelineCodec.decode(it).posts.first()
            } ?: parts.getOrNull(2)?.takeIf { it.matches(digits) }?.let {
                JSONObject().put("id",it).put("text","微博 "+it).asPost()
            }
            require(kind==PublishKind.NEW || post!=null)
            require(kind!=PublishKind.REPLY || target!=null)
            return SavedDraft(key,kind,json.getString("text"),json.optLong("time"),json.optJSONArray("images")?.length() ?: 0,
                Audience.valueOf(json.getString("audience")),post,target,json.optBoolean("editing"),json.optLong("schedule"),json.has("video"))
        }
    }
}

@Composable internal fun DraftList(home:HomeModel,page:DraftDestination) {
    var deleting by remember { mutableStateOf<SavedDraft?>(null) }
    val context=androidx.compose.ui.platform.LocalContext.current
    var cancelling by remember {mutableStateOf<SavedDraft?>(null)}
    val rows=remember(page.revision,Delivery.revision) { page.store.drafts() }
    Column(Modifier.fillMaxSize()) {
        TitleBar("草稿箱",LocalExit.current) {
            ToolIcon(Icons.Default.Add,"新建草稿") { home.openDraft() }
        }
        if(rows.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
            Text("暂无草稿",color=Muted)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows,key={it.key}) { row ->
                val owner=row.target?.name ?: row.post?.author
                val sending=row.key in Delivery.running
                Row(Modifier.fillMaxWidth().background(CardBg).clickable(enabled=!sending) {
                    if(row.scheduled>0) cancelling=row else home.openDraft(row)
                }
                    .padding(start=16.dp,top=12.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        when {
                            sending -> Text("正在发送",color=Aqua)
                            row.scheduled>0 -> Text("定时 · "+plannedTime(row.scheduled),color=Aqua)
                            row.scheduled<0 -> Text("未确认发送结果，请先核对个人主页",color=androidx.compose.ui.graphics.Color(0xffef6464))
                        }
                        Text((if(row.editing) "编辑微博" else row.type.title)+if(owner!=null) " · @"+owner else " · "+row.audience.label,
                            color=Aqua,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(row.text.ifBlank { "图片" },Modifier.padding(vertical=6.dp),fontSize=16.sp,color=Ink,
                            maxLines=3,overflow=TextOverflow.Ellipsis)
                        Text(listOfNotNull(date(row.stamp),if(row.video) "视频" else if(row.count>0) row.count.toString()+" 张图片" else null)
                            .joinToString(" · "),fontSize=12.sp,color=Muted)
                    }
                    if(!sending) IconButton(onClick={deleting=row}) { Icon(Icons.Default.DeleteOutline,"删除草稿",tint=Muted) }
                }
                HorizontalDivider(color=Tile)
            }
        }
    }
    cancelling?.let { row -> ConfirmAction("取消定时发布","取消后内容会保留为普通草稿。",{cancelling=null}) {
        Delivery.cancel(context,page.store,row)
    } }
    deleting?.let { row -> ConfirmAction("删除草稿","只删除这一份草稿，保留相册原图。",{deleting=null}) {
        if(row.key !in Delivery.running) {
            if(row.scheduled>0) Delivery.cancel(context,page.store,row)
            page.store.clear(row.key);page.revision++
        }
    } }
}


internal fun importImage(context:android.content.Context,uri:Uri):Uri {
    val resolver=context.contentResolver
    require(uri.scheme=="content" && resolver.getType(uri)?.startsWith("image/")==true)
    val directory=java.io.File(context.filesDir,"draft-images").apply { mkdirs() }
    val file=java.io.File(directory,java.util.UUID.randomUUID().toString()+".img")
    try {
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            file.outputStream().use { out ->
                val buffer=ByteArray(65536)
                var total=0L
                while(true) {
                    val n=input.read(buffer)
                    if(n<0) break
                    total+=n
                    require(total<=32L*1024*1024)
                    out.write(buffer,0,n)
                }
                require(total>0)
            }
        }
        return androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".postimages",file)
    } catch(e:Exception) { file.delete();throw e }
}
