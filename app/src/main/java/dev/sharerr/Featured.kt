package dev.sharerr

import androidx.core.net.toUri

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import org.json.JSONObject

data class Feature(val kind:String,val title:String,val text:String,val cover:String,val link:String,val body:String) {
    internal fun json()=JSONObject().put("type",kind).put("page_title",title).put("desc",text)
        .put("page_pic",cover).put("page_url",link).put("content_html",body)
}
internal fun JSONObject.feature():Feature? {
    val type=value("type")
    if(type=="video") return null
    val link=listOf("page_url","url","scheme","object_url").map(::value)
        .firstOrNull { it.isNotBlank() && readingTarget(it,"")!=null }.orEmpty()
    // Group links are already tappable in the post body. Skip their extra preview, including cached ones.
    if(readingTarget(link,"") is ReadingTarget.Group) return null
    val kind=when {
        type in setOf("article","文章","headline") || "ttarticle" in link || "/article/" in link -> "文章"
        type in setOf("qa","qanda","question","answer","问答") || "wenda" in link -> "问答"
        type in setOf("audio","music","song","音乐") -> "音乐"
        type in setOf("story","故事") -> "故事"
        type in setOf("video_collection","专辑","视频专题") -> "视频专题"
        else -> "网页"
    }
    val title=value("page_title").ifBlank { value("title") }.take(300)
    topicFeature(type,title,link)?.let { return it }
    val html=value("content_html").ifBlank {value("article_content")}.ifBlank {value("answer_content")}.take(160000)
    if(title.isBlank() || (link.isBlank() && html.isBlank())) return null
    val cover=safeImage(optJSONObject("page_pic")?.value("url") ?: value("page_pic"))
    val text=value("desc").ifBlank { listOf(value("content1"),value("content2")).filter(String::isNotBlank).joinToString(" · ") }
    return Feature(kind,title,text.take(1000),cover,link,html)
}
internal class FeaturePage(initial:Feature,val author:String,val origin:androidx.compose.ui.geometry.Rect?):Destination {
    var page by mutableStateOf(initial)
    var font by mutableIntStateOf(0)
    val list=LazyListState()
    override fun close()=Unit
}
internal class StoryPage(val videos:Boolean):Destination {
    var current=0
    override fun close()=Unit
}

@Composable internal fun FeatureCard(home:HomeModel?,post:Post) {
    if(home==null) return
    post.place?.let { PlaceTag(home,it) }
    val f=post.feature ?: return
    if(f.kind=="话题") {
        TopicTag(home,f)
        return
    }
    val target=remember(f) {readingTarget(f.link,"")}
    val site=remember(f) {MotionSite()}
    Row(Modifier.fillMaxWidth().padding(top=8.dp).track(site).clip(RoundedCornerShape(4.dp)).background(Tile)
        .clickable {
            if(target is ReadingTarget.Short || target is ReadingTarget.Video) home.followLink(target)
            else home.read(f,post.author,site.frame())
        }.heightIn(min=70.dp),verticalAlignment=Alignment.CenterVertically) {
        if(f.cover.isNotEmpty()) {
            val slot=firstScreenImage(f.cover)
            AsyncImage(feedImageModel(f.cover,slot),null,Modifier.size(82.dp).then(slot?.position ?: Modifier),contentScale=ContentScale.Crop,
                onSuccess={slot?.complete()},onError={slot?.complete()})
        }
        Column(Modifier.weight(1f).padding(9.dp)) {
            Text(plain(f.title),fontSize=15.sp,lineHeight=21.sp,color=Strong,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(f.kind+"  "+plain(f.text),fontSize=12.sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable internal fun FeatureReader(home:HomeModel,destination:FeaturePage) {
    val f=destination.page
    if(f.kind in setOf("文章","问答")) {
        ArticleReader(home,destination)
        return
    }
    val target=readingTarget(f.link,"")
    val prefs=LocalPrefs.current
    var font by remember {mutableIntStateOf(prefs.font+2)}
    var photo by remember {mutableStateOf<Preview?>(null)}
    val site=remember {MotionSite()}
    Column(Modifier.fillMaxSize()) {
        TitleBar(f.kind,LocalExit.current) {
            ToolIcon(Icons.Default.TextDecrease,"缩小字号") {font=(font-1).coerceAtLeast(12)}
            ToolIcon(Icons.Default.TextIncrease,"放大字号") {font=(font+1).coerceAtMost(28)}
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
            Text(plain(f.title),color=Strong,fontSize=(font+6).sp,lineHeight=(font+16).sp)
            Text(destination.author,Modifier.padding(vertical=12.dp),color=Muted)
            if(f.cover.isNotEmpty()) AsyncImage(f.cover,"封面",Modifier.fillMaxWidth().heightIn(max=300.dp)
                .track(site).clickable {photo=Preview(listOf(f.cover),0,listOf(f.cover),site.single())},contentScale=ContentScale.FillWidth)
            Spacer(Modifier.height(12.dp))
            CompositionLocalProvider(LocalPrefs provides prefs.copy(font=font)) {
                Rich(f.body.ifBlank {f.text},home,body=true)
            }
            if(f.kind=="音乐") LocalSong()
            if(target!=null) Button(onClick={
                val uri=runCatching { f.link.toUri() }.getOrNull()
                if(f.kind!="音乐" && uri!=null && trusted(uri)) home.openFeature(f.link,f.kind)
                else home.followLink(target)
            },modifier=Modifier.padding(vertical=16.dp)) {
                Text(when(f.kind) {"文章" -> "阅读原文";"问答" -> "查看完整问答";else -> "打开原始链接"})
            }
        }
    }
    photo?.let {Gallery(it) {photo=null}}
}

// Only a file selected by the reader is passed to the local audio player.
@Composable private fun LocalSong() {
    val c=LocalContext.current
    val player=remember {android.media.MediaPlayer()}
    var preparing by remember {mutableStateOf(false)}
    var ready by remember {mutableStateOf(false)}
    var playing by remember {mutableStateOf(false)}
    var failure by remember {mutableStateOf(false)}
    var position by remember {mutableFloatStateOf(0f)}
    var length by remember {mutableIntStateOf(0)}
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player,lifecycle) {
        val observer=androidx.lifecycle.LifecycleEventObserver {_,event ->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP && playing) {player.pause();playing=false}
        }
        lifecycle.addObserver(observer)
        onDispose {lifecycle.removeObserver(observer);player.release()}
    }
    val active=LocalForeground.current
    LaunchedEffect(active) {
        if(!active && playing) {player.pause();playing=false}
    }
    LaunchedEffect(playing) {
        while(playing) {
            position=player.currentPosition.toFloat()
            delay(300)
        }
    }
    val choose=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {uri ->
        if(uri?.scheme=="content") {
            preparing=true
            ready=false
            playing=false
            failure=false
            position=0f
            try {
                player.reset()
                player.setOnPreparedListener {length=it.duration.coerceAtLeast(0);ready=true;preparing=false}
                player.setOnCompletionListener { playing=false;position=0f }
                player.setOnErrorListener {_,_,_ -> failure=true;ready=false;preparing=false;playing=false;true }
                player.setDataSource(c,uri)
                player.prepareAsync()
            } catch(_:Exception) {preparing=false;failure=true}
        }
    }
    TextButton(onClick={choose.launch(arrayOf("audio/*"))},enabled=!preparing) {Text("选择本机音频")}
    if(failure) Text("无法打开此音频",color=Muted)
    if(ready) Row(verticalAlignment=Alignment.CenterVertically) {
        IconButton(onClick={if(playing) player.pause() else player.start();playing=!playing}) {
            Icon(if(playing) Icons.Default.Pause else Icons.Default.PlayArrow,if(playing)"暂停" else "播放")
        }
        Slider(position,onValueChange={position=it;player.seekTo(it.toInt())},valueRange=0f..maxOf(1,length).toFloat(),modifier=Modifier.weight(1f))
        Text(mediaTime(length/1000),fontSize=12.sp,color=Muted)
    }
}

private data class StoryItem(val post:Post,val index:Int,val item:Attachment)

@Composable internal fun StoryReader(home:HomeModel,destination:StoryPage) {
    val filter=LocalVisibility.current
    val rows=remember(home.timeline,filter,home.group) {
        home.timeline.posts.filter { home.group.accepts(it) && !filter.hide(it) }
            .flatMap { listOfNotNull(it,it.repost) }.distinctBy { it.id }
            .flatMap { p ->p.media.filter { it.video==destination.videos }.mapIndexed { index, item -> StoryItem(p,index,item) } }
    }
    val pager=rememberPagerState(initialPage=destination.current.coerceIn(0,rows.lastIndex.coerceAtLeast(0))) {rows.size}
    LaunchedEffect(pager.settledPage,rows.isNotEmpty()) { if(rows.isNotEmpty()) destination.current=pager.settledPage }
    var photo by remember {mutableStateOf<Preview?>(null)}
    val active=LocalForeground.current
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        TitleBar(if(destination.videos) "视频专题" else "故事",LocalExit.current) {
            if(rows.isNotEmpty()) Text("${pager.currentPage+1}/${rows.size}",Modifier.padding(end=14.dp),color=BarText)
        }
        if(rows.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
            TextButton(enabled=!home.loading && !home.timeline.end,onClick={home.refresh(true)}) {
                Text(if(home.loading)"正在加载…" else if(home.timeline.end)"本组暂无媒体" else "当前分组暂无匹配内容，加载更多",color=Color.White)
            }
        } else VerticalPager(pager,Modifier.fillMaxSize(),key={i -> rows[i].post.id+"-"+rows[i].index}) { i ->
            val row=rows[i]
            val post=row.post
            val part=row.item
            val site=remember {MotionSite()}
            val caption=remember(post.id,row.index) {CardSite(post.id,"story-"+row.index)}
            val launches=LocalLaunchSites.current
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AsyncImage(part.small,null,Modifier.fillMaxSize(),alpha=.24f,contentScale=ContentScale.Crop)
                AsyncImage(if(part.video)part.small else part.large,"查看媒体",Modifier.fillMaxWidth().align(Alignment.Center)
                    .heightIn(max=760.dp).track(site).clickable {
                        if(part.video) {launches.cover=site.frame();home.play(post,row.index)}
                        else {
                            val pics=post.media.filterNot {it.video}
                            photo=Preview(pics.map {it.large},row.index,pics.map {it.small},
                                site.frame()?.let {mapOf(row.index to it)}.orEmpty(),batch=true)
                        }
                    },contentScale=ContentScale.Fit)
                if(part.video) IconButton(onClick={launches.cover=site.frame();home.play(post,row.index)},
                    modifier=Modifier.align(Alignment.Center).size(72.dp)) {Icon(Icons.Default.PlayCircle,"播放视频",Modifier.size(60.dp),tint=Color.White)}
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().cardSource(caption).background(Brush.verticalGradient(
                    listOf(Color.Transparent,Color.Black.copy(.88f)))).padding(top=50.dp,start=18.dp,end=18.dp,bottom=20.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        AuthorAvatar(home,post.authorId,post.author,post.avatar,Modifier.size(40.dp))
                        Text(post.author,Modifier.padding(start=10.dp),color=Color.White,fontSize=16.sp)
                    }
                    Text(plain(post.html),Modifier.fillMaxWidth().clickable {home.showPost(post,origin=caption.origin())}.padding(vertical=10.dp),
                        fontSize=15.sp,lineHeight=23.sp,color=Color.White,maxLines=4,overflow=TextOverflow.Ellipsis)
                    if(i==rows.lastIndex && !home.timeline.end) TextButton(enabled=!home.loading && active,onClick={home.refresh(true)}) {
                        Text(if(home.loading) "正在加载…" else "加载更早的微博",color=Color.White)
                    }
                }
            }
        }
    }
    photo?.let {Gallery(it) {photo=null}}
}
