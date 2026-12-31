package dev.sharerr

import android.media.AudioManager
import android.content.Context
import kotlin.math.roundToInt
import android.content.pm.ActivityInfo
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.*
import java.security.MessageDigest

@androidx.annotation.OptIn(UnstableApi::class)
internal object VideoEngine {
    @Volatile private var cache: SimpleCache? = null

    @Synchronized private fun storage(app: Context): SimpleCache {
        return cache ?: SimpleCache(app.cacheDir.resolve("video"),
            LeastRecentlyUsedCacheEvictor(192L*1024*1024), StandaloneDatabaseProvider(app)).also { cache=it }
    }

    fun cacheSize(context: Context,clear: Boolean): Long {
        val disk=storage(context.applicationContext)
        if (clear) disk.keys.toList().forEach { disk.removeResource(it) }
        return disk.cacheSpace
    }

    fun create(context: Context): ExoPlayer {
        val app = context.applicationContext
        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(mapOf("Referer" to HOME))
            .setUserAgent("ShareRR/0.3 (Android)")
            .setConnectTimeoutMs(10000).setReadTimeoutMs(15000)
        val source = CacheDataSource.Factory().setCache(storage(app)).setUpstreamDataSourceFactory(http)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheKeyFactory { request ->
                // Keep query-specific variants separate without using signed URLs as cache keys.
                val bytes = MessageDigest.getInstance("SHA-256").digest(request.uri.toString().toByteArray())
                android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE)
            }
        return ExoPlayer.Builder(app).setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .setAudioAttributes(AudioAttributes.DEFAULT,false).setHandleAudioBecomingNoisy(true).build()
    }
}

internal class MovieState(val request: Movie, val player: ExoPlayer, private val prefs: Preferences) : Player.Listener {
    var index by mutableIntStateOf(request.index)
    val clip get() = request.clips[index]
    var active by mutableStateOf(clip)
    var track by mutableIntStateOf(0)
    var playing by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var error by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var locked by mutableStateOf(false)
    var overlay by mutableStateOf(false)
    var muted by mutableStateOf(prefs[Option.MOVIE_MUTED])
    var speed by mutableFloatStateOf(1f)
    var turbo by mutableStateOf(false)
    var ratio by mutableFloatStateOf(16f/9)
    var position by mutableLongStateOf(0L)
    var length by mutableLongStateOf(clip.seconds*1000L)
    var seek by mutableStateOf<Long?>(null)
    var controls by mutableStateOf(true)
    var lastAction by mutableIntStateOf(0)
    var menu by mutableStateOf("")
    var attempt by mutableIntStateOf(0)
    var refresh by mutableStateOf(false)
    var foreground = true
    private var resumeAt = 0L
    private var autoPlay = true
    private var refreshed = false
    private var triedFallback = false
    private val positions = LongArray(request.clips.size)

    init {
        player.volume = if (muted) 0f else 1f
        if (!muted) player.setAudioAttributes(AudioAttributes.DEFAULT,true)
        player.addListener(this)
    }
    fun show() { controls = true; lastAction++ }
    fun tick() {
        if (!error && player.mediaItemCount > 0) {
            position = player.currentPosition.coerceAtLeast(0)
            if (player.duration > 0) length = player.duration
        }
    }
    fun select(next: Int) {
        if (next !in request.clips.indices || next == index) return
        positions[index] = if (player.playbackState == Player.STATE_ENDED) 0 else position
        player.stop()
        player.clearMediaItems()
        index = next
        active = clip
        position = positions[next]
        resumeAt = position
        length = clip.seconds*1000L
        seek = null
        track = 0
        refresh = false
        refreshed = false
        triedFallback = false
        autoPlay = true
        error = false
        loading = true
        attempt++
        show()
    }
    fun load(source: Attachment) {
        active = source
        if (source.streams.isEmpty()) { fail(); return }
        track = track.coerceIn(source.streams.indices)
        if (length == 0L) length = source.seconds*1000L
        if (refresh) refreshed = true
        refresh = false
        loading = true
        error = false
        player.setMediaItem(MediaItem.fromUri(source.streams[track].url),resumeAt)
        player.prepare()
        player.playWhenReady = autoPlay && foreground
    }
    fun fail() { error=true; loading=false; show() }
    fun retry() {
        resumeAt = position
        autoPlay = true
        refreshed = false
        triedFallback = false
        error = false
        loading = true
        refresh = true
        attempt++
    }
    fun quality(i: Int) {
        if (i == track) return
        resumeAt = position
        autoPlay = player.playWhenReady
        track = i
        triedFallback = true
        load(active)
    }
    fun toggle() {
        if (error) retry()
        else if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause()
        else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
            player.play()
        }
        show()
    }
    fun finishSeek() {
        seek?.let { position=it; player.seekTo(it) }
        seek=null
        show()
    }
    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width > 0 && videoSize.height > 0)
            ratio=videoSize.width*videoSize.pixelWidthHeightRatio/videoSize.height
    }
    override fun onIsPlayingChanged(isPlaying: Boolean) { playing=isPlaying }
    override fun onPlaybackStateChanged(state: Int) {
        if (state==Player.STATE_BUFFERING) loading=true
        if (state==Player.STATE_READY) { loading=false; tick() }
        if (state==Player.STATE_ENDED) {
            if (index < request.clips.lastIndex && foreground && prefs[Option.PLAY_NEXT]) select(index+1)
            else { tick(); show() }
        }
    }
    override fun onPlayerError(error: PlaybackException) {
        resumeAt = position
        if (!refreshed) {
            refresh=true
            attempt++
        } else if (!triedFallback && active.streams.size>1) {
            triedFallback = true
            track = if (track==0) 1 else 0
            attempt++
        } else fail()
    }
}

internal fun adjustedLevel(start:Float,drag:Float,height:Int):Float =
    (start-drag/(height.coerceAtLeast(1)*.65f)).coerceIn(0f,1f)

@Composable fun PlayerScreen(home: HomeModel, request: Movie) {
    val activity = checkNotNull(LocalActivity.current)
    val owner = activity as androidx.lifecycle.LifecycleOwner
    val view = LocalView.current
    val state = remember(request) { MovieState(request,VideoEngine.create(activity),home.settings.config) }
    val player = state.player
    val gestures=home.settings.config[Option.VIDEO_GESTURES]
    val audio=remember(activity) { activity.getSystemService(AudioManager::class.java) }
    var level by remember { mutableStateOf<String?>(null) }
    val floating=(activity as? MainActivity)?.floating==true
    val sites=LocalLaunchSites.current
    val origin=remember(request) { sites.cover }
    PageMotion(request,back=home::closeMovie,source=origin,enabled=!floating && !state.fullscreen && !state.locked) {
    val exit=LocalExit.current
    fun back() {
        when {
            state.locked -> { state.locked=false; state.show() }
            state.fullscreen -> { state.fullscreen=false; state.show() }
            else -> exit()
        }
    }
    BackHandler(enabled=state.fullscreen || state.locked,onBack=::back)
    DisposableEffect(state) {
        val orientation = activity.requestedOrientation
        val oldKeep = view.keepScreenOn
        val bars = WindowCompat.getInsetsController(activity.window,view)
        val oldBrightness=activity.window.attributes.screenBrightness
        val oldBehavior = bars.systemBarsBehavior
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        val observer = LifecycleEventObserver { _,event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> { state.foreground=false; player.pause() }
                Lifecycle.Event.ON_START -> state.foreground=true
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            player.removeListener(state)
            activity.window.attributes=activity.window.attributes.apply { screenBrightness=oldBrightness }
            player.release()
            view.keepScreenOn = oldKeep
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.systemBarsBehavior = oldBehavior
            activity.requestedOrientation = orientation
        }
    }
    LaunchedEffect(state.fullscreen) {
        activity.requestedOrientation = if (state.fullscreen) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    LaunchedEffect(state.playing,state.loading) { view.keepScreenOn = state.playing || state.loading }
    LaunchedEffect(state.index,state.attempt) {
        val selected = state.index
        val source = if (state.refresh || state.active.streams.isEmpty()) {
            state.refresh = true
            try { home.renew(request,selected) } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        } else state.active
        ensureActive()
        if (state.index == selected) {
            if (source==null) state.fail() else state.load(source)
        }
    }
    LaunchedEffect(state) { while (isActive) { state.tick(); delay(250) } }
    LaunchedEffect(state.controls,state.lastAction,state.playing,state.menu,state.seek != null) {
        if (state.controls && state.playing && state.menu.isEmpty() && state.seek == null) {
            delay(3200)
            state.controls=false
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)
        .pointerInput(state.locked) {
            detectTapGestures(onTap={ if (state.controls) state.controls=false else state.show() },
                onDoubleTap={ if (!state.locked) state.toggle() },
                onPress={
                    if (!state.locked && state.playing) coroutineScope {
                        val job=launch { delay(450); state.turbo=true; player.setPlaybackSpeed(2f) }
                        try { tryAwaitRelease() } finally {
                            job.cancel()
                            if (state.turbo) { state.turbo=false; player.setPlaybackSpeed(state.speed) }
                        }
                    }
                })
        }.pointerInput(state.locked,state.index,gestures,floating) {
            if (state.locked || !gestures || floating) return@pointerInput
            var origin=0L
            var distance=0f
            detectHorizontalDragGestures(onDragStart={origin=state.position; distance=0f; state.show()},
                onDragEnd={state.finishSeek()},onDragCancel={state.seek=null}) { change, delta ->
                change.consume()
                distance+=delta
                state.seek=(origin + distance/size.width*minOf(state.length,120000L)).toLong().coerceIn(0,state.length)
            }
        }.pointerInput(state.locked,state.index,gestures,floating) {
            if(state.locked || !gestures || floating) return@pointerInput
            var left=false
            var start=0f
            var drag=0f
            val stream=AudioManager.STREAM_MUSIC
            val max=audio.getStreamMaxVolume(stream).coerceAtLeast(1)
            try {
                detectVerticalDragGestures(onDragStart={ point ->
                    left=point.x<size.width/2f
                    drag=0f
                    start=if(left) activity.window.attributes.screenBrightness.takeIf { it>=0f }
                        ?: (android.provider.Settings.System.getInt(activity.contentResolver,
                            android.provider.Settings.System.SCREEN_BRIGHTNESS,128)/255f).coerceIn(0f,1f)
                    else if(state.muted) 0f else audio.getStreamVolume(stream)/max.toFloat()
                },onDragEnd={level=null},onDragCancel={level=null}) { change,delta ->
                    change.consume()
                    drag+=delta
                    val value=adjustedLevel(start,drag,size.height)
                    if(left) {
                        val brightness=value.coerceAtLeast(.01f)
                        activity.window.attributes=activity.window.attributes.apply { screenBrightness=brightness }
                        level="亮度 ${(brightness*100).roundToInt()}%"
                    } else if(audio.isVolumeFixed) level="设备音量固定"
                    else {
                        val volume=(value*max).roundToInt()
                        if(state.muted && volume==0) level="静音"
                        else try {
                            if(audio.getStreamVolume(stream)!=volume) audio.setStreamVolume(stream,volume,0)
                            if(state.muted && volume>0) {
                                state.muted=false
                                player.setAudioAttributes(AudioAttributes.DEFAULT,true)
                                player.volume=1f
                            }
                            level="音量 ${(audio.getStreamVolume(stream)*100f/max).roundToInt()}%"
                        } catch(_:SecurityException) { level="系统限制音量调整" }
                    }
                }
            } finally { level=null }
        },contentAlignment=Alignment.Center) {
        AndroidView(factory={ context -> TextureView(context).also(player::setVideoTextureView) },
            modifier=Modifier.aspectRatio(state.ratio).fillMaxSize())
        if(state.loading && !state.error) {
            val cover=state.clip.small
            if(cover.isNotBlank()) coil3.compose.AsyncImage(cover,null,Modifier.fillMaxSize(),
                contentScale=androidx.compose.ui.layout.ContentScale.Fit)
            CircularProgressIndicator(color=Color.White,strokeWidth=2.dp)
        }
        if (state.error) Column(horizontalAlignment=Alignment.CenterHorizontally) {
            Text("这段视频暂时无法播放",color=Color.White)
            TextButton(onClick=state::retry) { Text("重新获取播放地址") }
        }
        if(state.overlay && !floating && !state.error) CommentOverlay(home,state)
        if (!floating && (state.controls || state.error)) PlayerControls(state,::back)
        if (level!=null || state.seek != null || state.turbo) Text(
            level ?: state.seek?.let { mediaTime((it/1000).toInt())+" / "+mediaTime((state.length/1000).toInt()) } ?: "2× 快进中",
            Modifier.align(Alignment.TopCenter).padding(top=96.dp).background(Color.Black.copy(alpha=.65f))
                .padding(9.dp),color=Color.White,fontSize=15.sp)
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun BoxScope.PlayerControls(s: MovieState,back: ()->Unit) {
    val request = s.request
    val multi = request.clips.size > 1
    val dark = Color.Black.copy(alpha=.72f)
    val edge = if (s.fullscreen) 40.dp else 0.dp
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(dark,Color.Transparent,
        Color.Transparent,Color.Transparent,dark))))
    fun muted() {
        s.muted=!s.muted
        s.player.setAudioAttributes(AudioAttributes.DEFAULT,!s.muted)
        s.player.volume=if (s.muted) 0f else 1f
        s.show()
    }
    if (!s.locked) {
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().displayCutoutPadding()
            .padding(horizontal=edge).height(56.dp),verticalAlignment=Alignment.CenterVertically) {
            ToolIcon(Icons.AutoMirrored.Filled.ArrowBack,"返回",back)
            Text(request.title,Modifier.weight(1f),fontSize=17.sp,color=Color.White,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if (multi) Text("${s.index+1}/${request.clips.size}",color=Ink,
                modifier=Modifier.padding(horizontal=8.dp),fontSize=14.sp)
            ToolIcon(if (s.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                if (s.muted) "开启声音" else "静音",::muted)
            VideoMenu(s)
        }
        Row(Modifier.align(Alignment.Center),horizontalArrangement=Arrangement.spacedBy(20.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if (multi) CircleControl(Icons.Default.SkipPrevious,"上一段",s.index>0) { s.select(s.index-1) }
            if (!s.error && !s.loading)
                CircleControl(if (s.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (s.playing) "暂停" else "播放",true,s::toggle)
            else Spacer(Modifier.size(if (s.error) 162.dp else 50.dp))
            if (multi) CircleControl(Icons.Default.SkipNext,"下一段",s.index < request.clips.lastIndex) { s.select(s.index+1) }
        }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().displayCutoutPadding()
            .padding(start=edge+9.dp,end=edge,bottom=if (s.fullscreen) 1.dp else 19.dp).height(50.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Text(mediaTime(((s.seek ?: s.position)/1000).toInt()),color=Color.White,fontSize=13.sp)
            Slider(value=(s.seek ?: s.position).toFloat().coerceIn(0f,s.length.coerceAtLeast(1).toFloat()),
                onValueChange={s.seek=it.toLong();s.show()},valueRange=0f..s.length.coerceAtLeast(1L).toFloat(),
                enabled=s.length>0 && !s.error,onValueChangeFinished=s::finishSeek,
                thumb={ Box(Modifier.size(12.dp).background(Color.White,CircleShape)) },
                track={ slider ->
                    Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha=.56f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth((slider.value/slider.valueRange.endInclusive)
                            .coerceIn(0f,1f)).background(Color.White))
                    }
                },modifier=Modifier.weight(1f).padding(horizontal=8.dp))
            Text(mediaTime((s.length/1000).toInt()),color=Color.White,fontSize=13.sp)
            Box {
                Text(if(s.speed==1f) "倍速" else "${s.speed}×",
                    Modifier.clickable {s.menu="speed"}.padding(horizontal=9.dp,vertical=13.dp),fontSize=14.sp,color=Color.White)
                DropdownMenu(s.menu=="speed",{s.menu=""}) {
                    for (v in listOf(.5f,.75f,1f,1.25f,1.5f,2f))
                        DropdownMenuItem(text={Text("$v ×")},onClick={
                            s.menu=""; s.speed=v; s.player.setPlaybackSpeed(v); s.show()
                        })
                }
            }
            val streams=s.active.streams
            if (streams.isNotEmpty()) Box {
                Text(streams.getOrNull(s.track)?.name ?: "默认",Modifier.widthIn(max=61.dp)
                    .clickable { s.menu="quality" }.padding(vertical=13.dp,horizontal=2.dp),color=Color.White,
                    fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                DropdownMenu(s.menu=="quality",{s.menu=""}) {
                    streams.forEachIndexed { index,stream ->
                        DropdownMenuItem(text={Text(stream.name, color=if(index==s.track) Aqua else Ink)},
                            onClick={s.menu="";s.quality(index);s.show()})
                    }
                }
            }
            ToolIcon(if (s.fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                if(s.fullscreen) "退出全屏" else "全屏"){ s.fullscreen=!s.fullscreen;s.show() }
        }
    }
    Box(Modifier.align(Alignment.CenterEnd).padding(end=if (s.fullscreen) 30.dp else 15.dp)) {
        CircleControl(if(s.locked) Icons.Default.Lock else Icons.Default.LockOpen,if(s.locked)"解锁" else "锁定",true) {
            s.locked=!s.locked
            s.show()
        }
    }
}

@Composable private fun CircleControl(icon: ImageVector,label: String,enabled: Boolean,click: ()->Unit) {
    IconButton(onClick=click,enabled=enabled,modifier=Modifier.size(48.dp).clip(CircleShape)
        .background(Color.Black.copy(alpha=.48f))) {
        Icon(icon,label,Modifier.size(29.dp),tint=if (enabled) Color.White else Color.White.copy(alpha=.28f))
    }
}
