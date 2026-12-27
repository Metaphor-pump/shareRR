package dev.sharerr

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage

@Composable internal fun rememberPhotoPicker(m:PublishModel):()->Unit {
    val single=rememberLauncherForActivityResult(PickVisualMedia()) { it?.let { image -> m.addImages(listOf(image)) } }
    val remaining=m.kind.images-m.photos.size
    val multiple=rememberLauncherForActivityResult(remember(remaining) { PickMultipleVisualMedia(maxOf(remaining,2)) }) {
        m.addImages(it)
    }
    return {
        if(remaining<=0) m.error="最多选择 ${m.kind.images} 张图片"
        else try {
            val request=PickVisualMediaRequest(PickVisualMedia.ImageOnly)
            if(remaining==1) single.launch(request) else multiple.launch(request)
        } catch(_:android.content.ActivityNotFoundException) { m.error="设备上没有可用的图片选择器" }
    }
}

@Composable internal fun PublishPhotos(m:PublishModel,add:()->Unit) {
    val frames=remember(m.photos) { List(m.photos.size) { MotionSite() } }
    var dragging by remember { mutableIntStateOf(-1) }
    var delta by remember { mutableStateOf(Offset.Zero) }
    fun reset() { dragging=-1;delta=Offset.Zero }
    val rows=m.photos.size+if(m.photos.size<m.kind.images) 1 else 0
    Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
        repeat((rows+2)/3) { r ->
            Row(Modifier.fillMaxWidth().zIndex(if(dragging>=0 && dragging/3==r) 1f else 0f),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                repeat(3) { col ->
                    val index=r*3+col
                    val uri=m.photos.getOrNull(index)
                    val tile=Modifier.weight(1f).aspectRatio(1f)
                    when {
                        uri!=null -> Box(tile.zIndex(if(dragging==index) 1f else 0f).graphicsLayer {
                            if(dragging==index) {
                                translationX=delta.x
                                translationY=delta.y
                                scaleX=1.06f
                                scaleY=1.06f
                                shadowElevation=6.dp.toPx()
                            }
                        }.background(Tile)) {
                            AsyncImage(uri,"预览第 ${index+1} 张",Modifier.fillMaxSize().track(frames[index]).pointerInput(uri,m.pending) {
                                if(!m.pending && m.kind.images>1) detectDragGesturesAfterLongPress(
                                    onDragStart={dragging=index},
                                    onDragCancel=::reset,
                                    onDragEnd={
                                        val gap=size.width+5.dp.toPx()
                                        val row=(r+(delta.y/gap).roundToInt()).coerceIn(0,m.photos.lastIndex/3)
                                        val column=(col+(delta.x/gap).roundToInt()).coerceIn(0,2)
                                        m.move(index,minOf(row*3+column,m.photos.lastIndex))
                                        reset()
                                    },
                                    onDrag={change,movement -> change.consume();delta+=movement}
                                )
                            }.clickable(enabled=!m.pending) {
                                m.reviewSource=frames[index].frame()
                                m.review=index
                            },contentScale=ContentScale.Crop)
                            Box(Modifier.align(Alignment.TopEnd).size(36.dp).clickable(enabled=!m.pending) {
                                m.remove(uri)
                            },contentAlignment=Alignment.Center) {
                                Icon(Icons.Default.Close,"移除第 ${index+1} 张",Modifier.size(23.dp).clip(CircleShape)
                                    .background(Color.Black.copy(alpha=.54f)).padding(3.dp),tint=Color.White)
                            }
                        }
                        index<rows -> Box(tile.border(1.dp,Muted.copy(alpha=.35f)).clickable(enabled=!m.pending,onClick=add),
                            contentAlignment=Alignment.Center) {
                            Icon(Icons.Default.Add,"继续添加图片",Modifier.size(36.dp),tint=Muted)
                        }
                        else -> Spacer(tile)
                    }
                }
            }
        }
    }

}

@Composable internal fun PhotoReview(m:PublishModel,index:Int) {
    var editing by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<(() -> Unit)?>(null) }
    val pager=rememberPagerState(initialPage=index) { m.photos.size }
    val current=pager.currentPage.coerceAtMost(m.photos.lastIndex)
    val uri=m.photos[current]
    var zoom by remember(uri) { mutableFloatStateOf(1f) }
    PageMotion(remember {Any()},back={m.review=-1;operation?.invoke()},source=m.reviewSource,enabled=!editing && zoom<=1f) {
        val close=LocalExit.current
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            TitleBar("${current+1} / ${m.photos.size}",close) {
                ToolIcon(Icons.Default.Edit,"编辑图片") { editing=true }
                if(current!=0) ToolIcon(Icons.Default.VerticalAlignTop,"移到第一张") { operation={m.move(current,0)};close() }
                ToolIcon(Icons.Default.DeleteOutline,"移除图片") { operation={m.remove(uri)};close() }
            }
            HorizontalPager(pager,Modifier.weight(1f),userScrollEnabled=zoom<=1f) { i ->
                var pan by remember(uri,i) { mutableStateOf(Offset.Zero) }
                val state=rememberTransformableState { _,factor,offset,_ ->
                    zoom=(zoom*factor).coerceIn(1f,5f)
                    pan=if(zoom<=1f) Offset.Zero else pan+offset
                }
                AsyncImage(m.photos[i],"已选图片 ${i+1}",Modifier.fillMaxSize()
                    .combinedClickable(onClick=close,onDoubleClick={ zoom=if(zoom>1f) 1f else 2.5f;pan=Offset.Zero })
                    .transformable(state,canPan={zoom>1f}).graphicsLayer {
                        if(i==current) {
                            scaleX=zoom
                            scaleY=zoom
                            val x=size.width*(zoom-1f)/2
                            val y=size.height*(zoom-1f)/2
                            translationX=pan.x.coerceIn(-x,x)
                            translationY=pan.y.coerceIn(-y,y)
                        }
                    },contentScale=ContentScale.Fit)
            }
        }
    }
    if(editing) EditPhoto(m,uri) {editing=false}
}
