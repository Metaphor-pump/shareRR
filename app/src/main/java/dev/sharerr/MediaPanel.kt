package dev.sharerr

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import okio.Path.Companion.toOkioPath

class ShareApplication : Application(), SingletonImageLoader.Factory, Configuration.Provider {
    // UnreadJob uses 9205 and scheduled posts start at 1,000,000.
    override val workManagerConfiguration:Configuration
        get()=Configuration.Builder().setJobSchedulerJobIdRange(10000,999999).build()

    override fun newImageLoader(context: Context): ImageLoader {
        val low = context.getSystemService(ActivityManager::class.java).isLowRamDevice
        return ImageLoader.Builder(context)
            .components {
                add(FeedImageCache)
                add(AnimatedImageDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context,if (low) .12 else .23).build() }
            .diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("image").toOkioPath())
                .maxSizeBytes(80L * 1024 * 1024).build() }
            .build()
    }
}

internal fun imageCacheSize(context: Context, clear: Boolean): Long {
    val loader = SingletonImageLoader.get(context)
    if (clear) { avatarKeys.evictAll(); loader.memoryCache?.clear(); loader.diskCache?.clear() }
    return loader.diskCache?.size ?: 0L
}

@Composable internal fun originalQuality(key:String,default:Boolean):Boolean {
    val ctx=androidx.compose.ui.platform.LocalContext.current
    return when(LocalPrefs.current.choices[key]) {
        "原图" -> true
        "缩略图" -> false
        "仅在非计费网络使用原图" -> !ctx.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered
        else -> default
    }
}

@Composable internal fun MediaPanel(
    post: Post, detail: Boolean, preview: (Preview)->Unit, play: (Post,Int)->Unit
) {
    val config=LocalPrefs.current
    if (!detail && !config[Option.SHOW_MEDIA]) return
    val dim = config[Option.DIM_IMAGES] && LocalPalette.current.night
    val items = remember(post.media,post.pics,post.video) {
        post.media.ifEmpty {
            // Pre-0.3 snapshots did not distinguish video posters from photos.
            if (post.video) listOf(Attachment("legacy",post.pics.firstOrNull().orEmpty(),"",video=true))
            else post.pics.mapIndexed { i, src -> Attachment("photo-$i",src,post.fullPics.getOrNull(i) ?: src) }
        }
    }
    if (items.isEmpty()) return
    val videos = items.count { it.video }
    val columns = when {
        items.size == 1 -> 1
        items.size == 4 || items.size == 2 && (videos > 0 || !detail) -> 2
        else -> 3
    }
    val gap = if (detail) 2.dp else 5.dp
    val radius = if (detail) 0.dp else 3.dp
    val single = items.singleOrNull()
    val high=originalQuality(if(detail)"detailQuality" else "feedQuality",detail && single!=null)
    val imageRatio = if (single != null && single.width > 0 && single.height > 0)
        (single.width.toFloat()/single.height).coerceIn(.65f,2.4f) else 1f
    val photos=remember(items) { items.filterNot { it.video } }
    val sites=remember(items) { List(minOf(items.size,9)) { MotionSite() } }
    val launches=LocalLaunchSites.current
    val overflowSite=if(items.size>9) sites.last() else null
    val rendered=remember(items) { mutableMapOf<Int,androidx.compose.ui.graphics.painter.Painter>() }
    var chooser by remember(items) { mutableStateOf(false) }
    fun show(index: Int) {
        val frames=items.take(9).withIndex().filterNot {it.value.video}.mapIndexedNotNull { i, item ->
            sites[item.index].frame()?.let {i to it}
        }.toMap()
        preview(Preview(photos.map { it.large },index,photos.map { it.small },frames,placeholders=rendered.toMap(),overflow=overflowSite?.frame(),batch=true))
    }
    if(chooser) AlertDialog(onDismissRequest={chooser=false},confirmButton={},text={
        val before=items.take(8).count { it.video }
        Column {
            DropdownMenuItem(text={Text("查看全部图片（${photos.size}）")},onClick={
                chooser=false;show((8-before).coerceAtMost(photos.lastIndex))
            })
            DropdownMenuItem(text={Text("播放全部视频（$videos）")},onClick={
                chooser=false;launches.cover=overflowSite?.frame();play(post,before.coerceAtMost(videos-1))
            })
        }
    })
    items.take(9).chunked(columns).forEachIndexed { line, row ->
        Row(Modifier.padding(top=if (line == 0) 6.dp else gap)
            .fillMaxWidth(if (!detail && single?.video == false) .7f else 1f),
            horizontalArrangement=Arrangement.spacedBy(gap)) {
            row.forEachIndexed { col, part ->
                val i = line*columns+col
                val videoIndex = items.take(i).count { it.video }
                val target=sites[i]
                val overflow=i==8 && items.size>9
                val ratio = when {
                    single?.video == true -> 16f/9
                    single != null -> imageRatio
                    else -> 1f
                }
                Box(Modifier.weight(1f).aspectRatio(ratio)
                    .track(target).clip(RoundedCornerShape(radius)).background(Back)
                    .clickable(onClickLabel=if (overflow) "查看全部${items.size}项媒体" else if (part.video) "播放第${videoIndex+1}段视频" else "查看第${i-videoIndex+1}张图片") {
                        if(overflow && videos>0 && photos.isNotEmpty()) chooser=true
                        else if (part.video) { launches.cover=target.frame();play(post,videoIndex) }
                        else show(i-videoIndex)
                    }) {
                    val src = if (high && !part.video && part.large.isNotBlank()) part.large else part.small
                    var fallback by remember(src,part.small) { mutableStateOf(false) }
                    var failed by remember(src,part.small) { mutableStateOf(false) }
                    val slot=firstScreenImage(src)
                    val variant=when {
                        part.video || fallback -> null
                        src==part.small -> part.large
                        else -> part.small
                    }
                    val model=feedImageModel(if(fallback) part.small else src,slot,variant)
                    AsyncImage(model,if (part.video) null else "第 ${i-videoIndex+1} 张配图",
                        Modifier.fillMaxSize().then(slot?.position ?: Modifier),contentScale=ContentScale.Crop,
                        onSuccess={
                            if(!part.video) rendered[i-videoIndex]=it.painter
                            slot?.complete()
                        },onError={
                            if(!fallback && src!=part.small) fallback=true
                            else { failed=true;slot?.complete() }
                        })
                    if (dim) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.36f)))
                    if(overflow) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(.52f)),contentAlignment=Alignment.Center) {
                            Text("+${items.size-9}",color=Color.White,fontSize=24.sp)
                            if(part.video) Icon(Icons.Default.PlayArrow,"播放视频 ${videoIndex+1}/$videos",
                                Modifier.align(Alignment.BottomStart).size(24.dp),tint=Color.White)
                        }
                    } else if (part.video) {
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                            Color.Black.copy(alpha=.12f),Color.Black.copy(alpha=.23f),Color.Black.copy(alpha=.58f)))))
                        Icon(Icons.Default.PlayArrow,"播放视频 ${videoIndex+1}/$videos",
                            Modifier.align(Alignment.Center).size(if(single == null) 40.dp else 51.dp),tint=Color.White)
                        if (videos > 1) Label("${videoIndex+1}/$videos",Modifier.align(Alignment.TopStart).padding(5.dp))
                        if (part.plays.isNotBlank() && single != null)
                            Text(part.plays,Modifier.align(Alignment.BottomStart).padding(5.dp),fontSize=12.sp,color=Color.White)
                        if (part.seconds > 0) Text(mediaTime(part.seconds),Modifier.align(Alignment.BottomEnd)
                            .padding(5.dp),fontSize=12.sp,lineHeight=16.sp,color=Color.White)
                    } else {
                        if (failed)
                            Icon(Icons.Default.BrokenImage,"加载失败",Modifier.align(Alignment.Center),tint=Muted)
                        if (part.gif || part.tall) Label(if(part.gif) "GIF" else "长图",
                            Modifier.align(Alignment.BottomEnd).padding(3.dp))
                    }
                }
            }
            repeat(columns-row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable private fun Label(value: String, modifier: Modifier) {
    Text(value,modifier.background(Color.Black.copy(alpha=.55f),RoundedCornerShape(2.dp))
        .padding(horizontal=4.dp,vertical=1.dp),fontSize=11.sp,lineHeight=15.sp,color=Color.White)
}

