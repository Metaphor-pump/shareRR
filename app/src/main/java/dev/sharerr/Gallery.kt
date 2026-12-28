package dev.sharerr

import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Size
import kotlinx.coroutines.*

data class Preview(val photos: List<String>, val index: Int, val thumbnails: List<String> = photos,
                   val frames: Map<Int,Rect> = emptyMap(),val round: Boolean=false,
                   val placeholders: Map<Int,androidx.compose.ui.graphics.painter.Painter> = emptyMap(),
                   val overflow: Rect? = null,val batch:Boolean=false) {
    // Offscreen album items return to the opener. Hidden media in a grid belongs
    // to the last tile, even when the tile itself shows a video.
    internal fun target(page:Int,w:Float,h:Float):Rect? {
        fun Rect.visible()=isFinite && !isEmpty && bottom>0 && top<h && left<w && right>0
        return frames[page]?.takeIf { it.visible() }
            ?: overflow?.takeIf { it.visible() }
            ?: frames[index]?.takeIf { it.visible() }
    }
}

// Draw the same fitted image through a moving crop. No new bitmap is decoded for each frame.
private fun Modifier.photoFlight(from:Rect?,progress:Float,state:PhotoGestureState,round:Boolean)=drawWithContent {
    val view=state.view
    val w=view.fittedWidth
    val h=view.fittedHeight
    val zoom=view.baseScale*state.zoom
    if(progress>=1f || from==null) {
        withTransform({
            translate(state.offset.x,state.offset.y+(1f-progress)*size.height)
            scale(zoom,zoom,center)
        }) { this@drawWithContent.drawContent() }
    } else {
        val target=if(view.long) Rect(0f,0f,size.width,minOf(size.height,h*view.baseScale))
            else Rect(center.x-w/2,center.y-h/2,center.x+w/2,center.y+h/2)
        val box=lerp(from,target,progress)
        val scale=maxOf(box.width/w,box.height/h)*(1f+(state.zoom-1f)*progress)
        val radius=if(round) (1-progress)*from.width/2 else (1-progress)*3.dp.toPx()
        val mask=Path().apply { addRoundRect(RoundRect(box,CornerRadius(radius))) }
        clipPath(mask) {
            withTransform({
                val shift=box.center-center+(state.offset-(target.center-center))*progress
                translate(shift.x,shift.y)
                scale(scale,scale,center)
            }) { this@drawWithContent.drawContent() }
        }
    }
}

@Composable fun Gallery(value: Preview, close: () -> Unit) {
    if (value.photos.isEmpty()) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val pager = rememberPagerState(value.index.coerceIn(value.photos.indices)) { value.photos.size }
    val context = LocalContext.current
    val prefs=LocalPrefs.current
    val scope = rememberCoroutineScope()
    val save=rememberAlbumSave()
    var picking by remember { mutableStateOf(false) }
    val flight=remember { DetailMotion(value.frames.isEmpty() && value.overflow==null) }
    val currentClose by rememberUpdatedState(close)
    fun dismiss() {
        if(flight.leaving) return
        flight.leaving=true
        flight.settle(scope,0f,(350*flight.expansion).toInt().coerceAtLeast(70),
            if(flight.expansion<1f) LinearOutSlowInEasing else FastOutSlowInEasing) { currentClose() }
    }
    Dialog(onDismissRequest=::dismiss,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val window=(LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.setDimAmount(0f)
            window?.setWindowAnimations(0)
            onDispose {}
        }
        LaunchedEffect(flight) {
            withFrameNanos { }
            if(flight.expansion<1f && !flight.leaving) flight.settle(scope,1f,350,FastOutSlowInEasing) {}
        }
        PredictiveBackHandler { events ->
            val start=flight.expansion
            try {
                events.collect { flight.seek(start*(1f-it.progress)) }
                dismiss()
            } catch(e:CancellationException) {
                if(!flight.leaving) flight.settle(scope,1f,180,LinearOutSlowInEasing) {}
                throw e
            }
        }
        val progress=flight.expansion
        var vertical by remember { mutableFloatStateOf(0f) }
        var reset by remember { mutableStateOf<Job?>(null) }
        var height by remember { mutableIntStateOf(1) }
        val displacement=vertical*progress
        val fraction=(kotlin.math.abs(displacement)/height).coerceIn(0f,1f)
        Box(Modifier.fillMaxSize().onSizeChanged { height=it.height.coerceAtLeast(1) }
            .background(Color.Black.copy(alpha=progress*(1f-fraction*1.7f).coerceAtLeast(.25f)))) {
            HorizontalPager(pager,Modifier.fillMaxSize().graphicsLayer {
                translationY=displacement
                scaleX=1f-fraction.coerceAtMost(.6f)*.48f
                scaleY=scaleX
            },userScrollEnabled=progress>=1f && !flight.leaving) { i ->
                var fallback by remember { mutableStateOf(!prefs[Option.ORIGINAL] && value.thumbnails.getOrNull(i) != value.photos[i]) }
                var originalFailed by remember { mutableStateOf(false) }
                var failed by remember { mutableStateOf(false) }
                var loading by remember { mutableStateOf(true) }
                val painted=value.placeholders[i]
                var aspect by remember {
                    val size=painted?.intrinsicSize
                    mutableFloatStateOf(if(size!=null && size.height>0f && size.width>0f) size.width/size.height else 0f)
                }
                var actions by remember { mutableStateOf(false) }
                var sharing by remember { mutableStateOf(false) }
                val pageScope=rememberCoroutineScope()
                var reload by remember { mutableIntStateOf(0) }
                val thumbnail = value.thumbnails.getOrNull(i) ?: value.photos[i]
                val url = if (fallback) thumbnail else value.photos[i]
                BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(),contentAlignment=Alignment.Center) {
                    val w = constraints.maxWidth.toFloat()
                    val h = constraints.maxHeight.toFloat()
                    val state=remember(w,h,aspect) { PhotoGestureState(PhotoViewport(w,h,aspect)) }
                    val canDismiss by remember(state) { derivedStateOf { !state.view.long && state.zoom==1f } }
                    DisposableEffect(state) { onDispose { state.stop() } }
                    LaunchedEffect(pager.settledPage,state) {
                        if(pager.settledPage!=i) state.reset()
                    }
                    fun retry() {
                        failed=false
                        fallback=false
                        loading=true
                        reload++
                    }
                    val request = remember(url,reload) {
                        ImageRequest.Builder(context).data(url).diskCacheKey(url)
                            .size(Size.ORIGINAL).precision(Precision.EXACT)
                            .memoryCacheKey("preview:$url").build()
                    }
                    val source=value.target(i,w,h)
                    val motion=Modifier.photoFlight(source,progress,state,value.round)
                    if (loading && painted!=null)
                        androidx.compose.foundation.Image(painted,null,Modifier.fillMaxSize().then(motion),contentScale=ContentScale.Fit)
                    else if (loading && (thumbnail!=url || source!=null))
                        AsyncImage(thumbnail,null,Modifier.fillMaxSize().then(motion),contentScale=ContentScale.Fit,
                            onSuccess={
                                val image=it.result.image
                                if(loading && image.height>0) aspect=image.width.toFloat()/image.height
                            })
                    key(reload) {
                    AsyncImage(request,"第 ${i+1} 张图片",Modifier.fillMaxSize()
                        .photoGestures(state,pageScope)
                        .pointerInput(i,state) {
                            detectTapGestures(onTap={if(prefs[Option.TAP_CLOSE]) dismiss()},onLongPress={actions=true},onDoubleTap={ point ->
                                state.doubleTap(pageScope,point)
                            })
                        }
                        .then(if (canDismiss && prefs[Option.DRAG_CLOSE]) Modifier.draggable(
                            orientation=Orientation.Vertical,state=rememberDraggableState {
                                reset?.cancel()
                                if(!flight.leaving) vertical+=it
                            },
                            onDragStopped={ speed ->
                                if (kotlin.math.abs(vertical)>h*.15f || (speed*vertical>0 && kotlin.math.abs(speed)>1800f)) dismiss()
                                else reset=scope.launch {
                                    animate(vertical,0f,animationSpec=tween(180,easing=LinearOutSlowInEasing)) { offset,_ -> vertical=offset }
                                }
                            }) else Modifier)
                        .then(motion),
                        contentScale=ContentScale.Fit,onSuccess={
                            loading=false
                            val image = it.result.image
                            if (image.height > 0) aspect = image.width.toFloat()/image.height
                        },onError={
                            if (!fallback && thumbnail != url) { originalFailed=true;fallback=true }
                            else {failed=true;loading=false}
                        })
                    }
                    if ((loading || sharing) && progress>=1f) CircularProgressIndicator(Modifier.size(24.dp),color=Color.White,strokeWidth=2.dp)
                    if (failed && progress>=1f) Button(onClick=::retry) { Text("图片加载失败，重试") }
                    if (fallback && !failed && !loading && progress>=1f)
                        TextButton(onClick=::retry,modifier=Modifier.align(Alignment.BottomStart)
                            .navigationBarsPadding().padding(6.dp)) { Text(if(originalFailed) "重试原图" else "查看原图") }
                    if (actions) ActionListDialog({actions=false}) {
                        val ready=!loading && !failed && !sharing
                        if(fallback) ActionListItem(if(originalFailed) "重试原图" else "查看原图",!sharing) {
                            actions=false
                            retry()
                        }
                        ActionListItem("分享图片",ready) {
                            actions=false
                            sharing=true
                            pageScope.launch {
                                try {
                                    val send=galleryShareIntent(context,url)
                                    if(pager.currentPage!=i || flight.leaving) return@launch
                                    val chooser=Intent.createChooser(send,"分享图片").apply {
                                        putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,arrayOf(ComponentName(context,MainActivity::class.java)))
                                    }
                                    context.startActivity(chooser)
                                } catch(cancel:CancellationException) { throw cancel }
                                catch(_:Exception) {
                                    if(pager.currentPage==i && !flight.leaving)
                                        Toast.makeText(context,"无法分享图片，请重新加载后重试",Toast.LENGTH_SHORT).show()
                                } finally { sharing=false }
                            }
                        }
                        ActionListItem("保存原图",ready && !fallback) {
                            actions=false
                            save(listOf(url))
                        }
                        if(value.batch && value.photos.size>1) {
                            ActionListItem("保存全部原图（${value.photos.size}）",!sharing) { actions=false;save(value.photos) }
                            ActionListItem("选择图片保存",!sharing) { actions=false;picking=true }
                        }
                        if(!fallback) ActionListItem("重新加载原图",!sharing) { actions=false;retry() }
                    }
                }
            }
            if(progress>=1f) Text("${pager.currentPage+1}/${value.photos.size}",Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding().padding(bottom=12.dp).background(Color.Black.copy(alpha=.45f))
                .padding(horizontal=9.dp,vertical=2.dp),fontSize=14.sp,color=Color.White)
        }
    }
    if(picking) SelectPhotos(value.photos,value.thumbnails,{picking=false},save)
}
