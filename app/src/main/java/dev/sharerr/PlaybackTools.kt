package dev.sharerr

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Rational
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlin.math.roundToInt

internal fun downloadStream(available:List<Stream>,selected:Int):String?=
    (listOfNotNull(available.getOrNull(selected))+available).asSequence().map { videoUrl(it.url) }
        .firstOrNull { it.isNotBlank() && !it.substringBefore('?').endsWith(".m3u8",true) }

private fun Activity.hint(msg:String)=Toast.makeText(this,msg,Toast.LENGTH_SHORT).show()

private fun Activity.systemCast() {
    val launch=runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
    if(launch.isFailure) hint("此设备未提供系统投屏入口")
}

private fun Activity.smallPlayer(ratio:Float) {
    val entered=runCatching {
        enterPictureInPictureMode(PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio.coerceIn(.43f,2.35f)*1000).roundToInt(),1000))
            .apply {
                if(Build.VERSION.SDK_INT>=31) setAutoEnterEnabled(false)
                val frame=android.graphics.Rect()
                if(window.decorView.getGlobalVisibleRect(frame)) {
                    val w=minOf(frame.width(),(frame.height()*ratio).roundToInt())
                    val h=minOf(frame.height(),(frame.width()/ratio).roundToInt())
                    frame.inset((frame.width()-w)/2,(frame.height()-h)/2)
                    setSourceRectHint(frame)
                }
            }.build())
    }.getOrDefault(false)
    if(!entered) hint("无法进入画中画，请检查系统浮窗权限")
}

@Composable internal fun VideoMenu(movie:MovieState) {
    val activity=LocalActivity.current ?: return
    val save=rememberMediaSave(SaveKind.VIDEO) { target,url ->
        MediaDownloads.enqueue(activity,target,url)
    }
    fun download() {
        val src=downloadStream(movie.active.streams,movie.track)
            ?:return activity.hint("当前没有可直接下载的视频文件")
        save(src)
    }
    Box {
        ToolIcon(Icons.Default.MoreVert,"视频选项") { movie.menu="tools" }
        DropdownMenu(movie.menu=="tools",{movie.menu=""}) {
            fun close() { movie.menu="";movie.show() }
            DropdownMenuItem(text={ Text(if(movie.overlay) "关闭评论弹幕" else "开启评论弹幕") },
                onClick={close();movie.overlay=!movie.overlay})
            DropdownMenuItem(text={ Text("下载当前视频") },onClick={ close();download() })
            DropdownMenuItem(text={ Text("浮窗播放") },onClick={close();activity.smallPlayer(movie.ratio)})
            DropdownMenuItem(text={ Text("系统投屏") },onClick={close();activity.systemCast()})
        }
    }
}

// Replay post comments against the playback clock. A pause or seek changes the same clock.
@Composable internal fun CommentOverlay(home:HomeModel,state:MovieState) {
    val activity=LocalActivity.current
    var lines by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(state.request) {
        try {
            lines=home.videoComments(state.request)
            if(lines.isEmpty()) activity?.hint("暂无可展示的评论")
        } catch(cancel:CancellationException) { throw cancel }
          catch(_:Exception) { activity?.hint("评论弹幕加载失败") }
    }
    if(lines.isEmpty()) return
    var ms by remember { mutableLongStateOf(state.position) }
    LaunchedEffect(state.playing,state.position.takeUnless { state.playing }) {
        do { withFrameNanos { ms=state.player.currentPosition.coerceAtLeast(0L) } } while(state.playing)
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().padding(top=56.dp)) {
        val width=constraints.maxWidth
        val rows=if(maxHeight>240.dp) 5 else 3
        val period=6800L
        repeat(rows) { lane ->
            val offset=ms-lane*period/rows
            if(offset>=0) {
                val line=lines[((offset/period*rows+lane)%lines.size).toInt()]
                Text(line,Modifier.padding(top=(lane*29).dp).graphicsLayer {
                    translationX=width-(width+size.width)*((ms-lane*period/rows)%period)/period
                }.wrapContentWidth(unbounded=true),maxLines=1,softWrap=false,
                    style=TextStyle(color=Color.White,fontSize=16.sp,shadow=Shadow(Color.Black,blurRadius=6f)))
            }
        }
    }
}
