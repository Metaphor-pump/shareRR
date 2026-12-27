package dev.sharerr

import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import java.time.LocalTime
import java.io.File
import java.util.UUID

internal fun clockMinute()=LocalTime.now().toSecondOfDay()/60
internal fun withinHours(now:Int,start:Int,end:Int)=
    if(start>end) now>=start || now<end else now in start until end

internal fun Preferences.quiet()=this[Option.DO_NOT_DISTURB] &&
    withinHours(clockMinute(),number("quietStart",1320),number("quietEnd",480))
internal fun Preferences.interval()=number("notifyMinutes",15).coerceIn(15,1440)*60_000L

@Composable internal fun TimeSetting(store:PreferenceStore,key:String,title:String,default:Int) {
    val c=LocalContext.current
    val n=store.config.number(key,default).coerceIn(0,1439)
    SettingRow(title,"%02d:%02d".format(n/60,n%60),click={
        TimePickerDialog(c,{_,h,m->store.change(store.config.with(key,(h*60+m).toString()))},n/60,n%60,true).show()
    })
}

internal fun Context.wallpaperFile(p:Preferences):File?=p.choices["wallpaper"]?.takeIf {
    it.matches(Regex("[a-f0-9-]{36}"))
}?.let { filesDir.resolve("backdrop/$it.jpg") }

internal suspend fun readPhoto(c:Context,uri:Uri,max:Int):Bitmap=withContext(Dispatchers.IO) {
    require(uri.scheme=="content")
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)) { decoder,info,_ ->
        val w=info.size.width
        val h=info.size.height
        val ratio=maxOf(w,h).toDouble()/max
        if(ratio>1.0) decoder.setTargetSize(maxOf(1,(w/ratio).toInt()),maxOf(1,(h/ratio).toInt()))
        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
    }
}

@Composable internal fun WallpaperOption(store:PreferenceStore) {
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    val current=c.wallpaperFile(store.config)
    var saving by remember { mutableStateOf(false) }
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if(uri!=null) scope.launch {
            saving=true
            val next=store.config.with("wallpaper",UUID.randomUUID().toString())
            val out=checkNotNull(c.wallpaperFile(next))
            try {
                val bitmap=readPhoto(c,uri,2048)
                withContext(Dispatchers.IO) {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,90,it)) }
                }
                store.change(store.config.with("wallpaper",out.nameWithoutExtension))
                current?.delete()
            } catch(cancel:CancellationException) {out.delete();throw cancel}
              catch(_:Exception) {out.delete();Toast.makeText(c,"这张图片无法打开",Toast.LENGTH_SHORT).show()}
            finally { saving=false }
        }
    }
    SettingRow("自定义首页背景",if(saving) "正在保存…" else "从相册选择，仅保存在本机",click={
        if(!saving) pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }) {
        if(current!=null) AsyncImage(current,null,Modifier.size(48.dp),contentScale=ContentScale.Crop)
    }
    if(current!=null) SettingRow("恢复默认背景",click={
        if(!saving) {store.change(store.config.with("wallpaper",""));current.delete()}
    })
}

@Composable internal fun HomeWallpaper() {
    val file=LocalContext.current.wallpaperFile(LocalPrefs.current) ?: return
    val slot=firstScreenImage(file)
    AsyncImage(file,null,Modifier.fillMaxSize().then(slot?.position ?: Modifier),alpha=.65f,contentScale=ContentScale.Crop,
        onSuccess={slot?.complete()},onError={slot?.complete()})
}

internal val sidebarItems=listOf("我的微博","收藏","草稿箱","浏览历史","我的评论和赞","分组管理","我的好友","经常访问",
    "热门微博","超话社区","附近的微博","扫一扫","视频专题","故事","账号管理","微博网页版","重新登录")
internal val defaultTabs=listOf("时间线","消息","搜索")
internal val bottomItems=defaultTabs+listOf("发微博","热门微博","我的微博","收藏","扫一扫","草稿箱","浏览历史","特别关注")

// The editor owns an unsent draft. Only a deliberate tap should open it.
internal fun homePages(tabs:List<String>)=tabs.filterNot { it=="发微博" }

internal fun Preferences.navigation(bottom:Boolean):List<String> {
    val allowed=if(bottom) bottomItems else sidebarItems
    val raw=choice(if(bottom) "tabs" else "sidebar",(if(bottom) defaultTabs else allowed).joinToString("|"))
    val result=raw.split("|").filter { it in allowed }.distinct()
    if(!bottom) return result
    val kept=result.take(5)
    return if("时间线" in kept) kept else listOf("时间线")+kept.take(4)
}

@Composable internal fun NavigationEditor(store:PreferenceStore,bottom:Boolean) {
    val available=if(bottom) bottomItems else sidebarItems
    val selected=store.config.navigation(bottom)
    val key=if(bottom) "tabs" else "sidebar"
    fun save(items:List<String>)=store.change(store.config.with(key,items.joinToString("|")))
    SettingRow("恢复默认",if(bottom) "最多选择 5 个，时间线始终保留" else "设置和主题入口始终保留",
        click={save(if(bottom) defaultTabs else available)})
    (selected+(available-selected.toSet())).forEach { item ->
        val index=selected.indexOf(item)
        val enabled=item!="时间线" && (!bottom || index>=0 || selected.size<5)
        fun toggle()=save(if(index<0) selected+item else selected-item)
        fun move(by:Int)=save(selected.toMutableList().apply { add(index+by,removeAt(index)) })
        Row(Modifier.fillMaxWidth().height(54.dp).clickable(enabled=enabled) {toggle()}.padding(horizontal=12.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Checkbox(index>=0,onCheckedChange={toggle()},enabled=enabled)
            Text(item,Modifier.weight(1f),fontWeight=settingWeight)
            if(index>=0) {
                IconButton(onClick={move(-1)},enabled=index>0) {Icon(Icons.Default.KeyboardArrowUp,"上移$item")}
                IconButton(onClick={move(1)},enabled=index<selected.lastIndex) {Icon(Icons.Default.KeyboardArrowDown,"下移$item")}
            }
        }
    }
}
