package dev.sharerr

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale
import java.util.UUID

internal suspend fun copyVideo(c:Context,source:Uri):Uri=withContext(Dispatchers.IO) {
    require(source.scheme=="content" && c.contentResolver.getType(source)?.startsWith("video/")==true)
    val file=File(c.filesDir,"draft-videos/${UUID.randomUUID()}.mp4")
    try {
        file.parentFile?.mkdirs()
        checkNotNull(c.contentResolver.openInputStream(source)).use { input ->
            file.outputStream().use {output ->
                val b=ByteArray(131072)
                var total=0L
                while(true) {
                    ensureActive()
                    val n=input.read(b)
                    if(n<0) break
                    total+=n
                    require(total<=512L*1024*1024)
                    output.write(b,0,n)
                }
                check(total>0)
            }
        }
        FileProvider.getUriForFile(c,c.packageName+".postimages",file)
    } catch(e:Exception) {file.delete();throw e}
}

internal fun continueVideo(c:Context,m:PublishModel) {
    val uri=m.video ?: return
    val send=Intent(Intent.ACTION_SEND).apply {
        type="video/*"
        putExtra(Intent.EXTRA_STREAM,uri)
        putExtra(Intent.EXTRA_TEXT,m.text)
        clipData=ClipData.newRawUri("视频",uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        setPackage("com.sina.weibo")
    }
    try {
        c.startActivity(send)
    } catch(_:Exception) {
        m.error="未找到可接收视频的微博客户端。草稿仍保留。"
    }
}

@Composable internal fun VideoDraft(m:PublishModel,uri:Uri) {
    val c=LocalContext.current
    var playing by remember(uri) {mutableStateOf(false)}
    val view=remember(uri) {
        VideoView(c).apply {
            setVideoURI(uri)
            setOnPreparedListener {it.seekTo(1)}
            setOnCompletionListener {playing=false}
            setOnErrorListener {_,_,_->playing=false;m.error="无法预览这段视频";true}
        }
    }
    DisposableEffect(view) {onDispose {view.stopPlayback()}}
    Box(Modifier.fillMaxWidth().height(214.dp).background(Color.Black)) {
        AndroidView(factory={view},modifier=Modifier.fillMaxSize())
        IconButton(onClick={if(view.isPlaying) view.pause() else view.start();playing=view.isPlaying},
            modifier=Modifier.align(Alignment.Center)) {
            Icon(if(playing)Icons.Default.PauseCircle else Icons.Default.PlayCircle,if(playing)"暂停" else "预览视频",
                Modifier.size(46.dp),tint=Color.White)
        }
        IconButton(onClick={m.removeVideo()},modifier=Modifier.align(Alignment.TopEnd)) {
            Icon(Icons.Default.Close,"移除视频",tint=Color.White)
        }
    }
    Text("将视频和正文交给微博客户端。账号、可见范围和最终发布在微博中确认。",Modifier.padding(12.dp),fontSize=13.sp,color=Muted)
}

@Suppress("DEPRECATION")
@Composable internal fun PlaceChooser(close:()->Unit,insert:(String)->Unit) {
    val c=LocalContext.current
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    val signal=remember {android.os.CancellationSignal()}
    DisposableEffect(signal) {onDispose {signal.cancel()}}
    fun locate() {
        if(c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED) {
            error="未开启定位，可手动填写"
            return
        }
        busy=true
        try {
            LocationManagerCompat.getCurrentLocation(c.getSystemService(LocationManager::class.java),
                LocationManager.NETWORK_PROVIDER,signal,c.mainExecutor) { point ->
                scope.launch {
                    try {
                        val name=withContext(Dispatchers.IO) {
                            checkNotNull(point)
                            val address=Geocoder(c,Locale.CHINA).getFromLocation(point.latitude,point.longitude,1)?.firstOrNull()
                            listOfNotNull(address?.locality,address?.subLocality).distinct().joinToString("·")
                        }
                        if(name.isBlank()) error="未取得地点，请手动填写" else text=name
                    } catch(cancel:CancellationException) { throw cancel }
                      catch(_:Exception) {error="未取得地点，请手动填写"}
                      finally {busy=false}
                }
            }
        } catch(_:Exception) {busy=false;error="定位不可用，可手动填写"}
    }
    val access=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {locate()}
    AlertDialog(onDismissRequest=close,title={Text("插入地点")},text={
        Column {
            Text("以可编辑的文字插入正文，不附带坐标。",fontSize=13.sp,color=Muted)
            OutlinedTextField(text,onValueChange={text=it.take(60)},placeholder={Text("城市或地点")},singleLine=true)
            TextButton(enabled=!busy,onClick={access.launch(Manifest.permission.ACCESS_COARSE_LOCATION)}) {
                Text(if(busy)"正在定位…" else "使用大致位置")
            }
            if(error.isNotEmpty()) Text(error,color=Muted)
        }
    },confirmButton={TextButton(onClick={insert(" 📍"+text.trim()+" ");close()},enabled=text.isNotBlank()) {Text("插入")}},
        dismissButton={TextButton(onClick=close){Text("取消")}})
}
