package dev.sharerr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

internal data class CropBox(val x:Int,val y:Int,val w:Int,val h:Int)

internal fun fitCrop(w:Int,h:Int,ratio:Float,zoom:Float,x:Float,y:Float):CropBox {
    require(w>0 && h>0 && zoom>=1f)
    val r=if(ratio<=0) w.toFloat()/h else ratio
    val width=(minOf(w.toFloat(),h*r)/zoom).roundToInt().coerceIn(1,w)
    val height=(minOf(h.toFloat(),w/r)/zoom).roundToInt().coerceIn(1,h)
    val left=(w*x-width/2f).roundToInt().coerceIn(0,w-width)
    val top=(h*y-height/2f).roundToInt().coerceIn(0,h-height)
    return CropBox(left,top,width,height)
}

private fun saveEdit(c:Context,bitmap:Bitmap,box:CropBox,mark:String):Uri {
    val target=createBitmap(box.w,box.h)
    val canvas=Canvas(target)
    canvas.drawColor(android.graphics.Color.WHITE)
    canvas.drawBitmap(bitmap,Rect(box.x,box.y,box.x+box.w,box.y+box.h),Rect(0,0,box.w,box.h),null)
    if(mark.isNotBlank()) {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign=Paint.Align.RIGHT
            textSize=(box.w*.043f).coerceAtLeast(1f)
            color=android.graphics.Color.WHITE
            setShadowLayer(textSize*.14f,0f,0f,android.graphics.Color.BLACK)
            if(measureText(mark)>box.w*.9f) textSize*=box.w*.9f/measureText(mark)
        }
        canvas.drawText(mark,box.w*.965f,box.h-minOf(box.h*.05f,box.w*.035f),paint)
    }
    val file=File(c.filesDir,"draft-images/${UUID.randomUUID()}.img")
    try {
        file.parentFile?.mkdirs()
        file.outputStream().use { check(target.compress(Bitmap.CompressFormat.JPEG,94,it)) }
        return FileProvider.getUriForFile(c,c.packageName+".postimages",file)
    } catch(e:Exception) {file.delete();throw e}
      finally {target.recycle()}
}

@Composable internal fun EditPhoto(m:PublishModel,uri:Uri,close:()->Unit) {
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var angle by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var shape by remember {mutableStateOf("原比例")}
    val initial=LocalPrefs.current[Option.PHOTO_MARK]
    var mark by remember {mutableStateOf(initial)}
    var error by remember {mutableStateOf("")}
    val sizes=mapOf("原比例" to 0f,"1:1" to 1f,"4:3" to 4f/3,"3:4" to .75f,"16:9" to 16f/9,"9:16" to 9f/16)
    LaunchedEffect(uri,angle) {
        bitmap=null
        try {
            val image=readPhoto(c,uri,2560)
            bitmap=if(angle==0) image else withContext(Dispatchers.Default) {
                Bitmap.createBitmap(image,0,0,image.width,image.height,Matrix().apply { postRotate(angle.toFloat()) },true)
            }
        } catch(cancel:CancellationException) { throw cancel }
          catch(_:Exception) {error="无法打开这张图片"}
    }
    val image=bitmap
    var zoom by remember(angle,shape) {mutableFloatStateOf(1f)}
    var center by remember(angle,shape) {mutableStateOf(Offset(.5f,.5f))}
    var size by remember {mutableStateOf(IntSize(1,1))}
    val crop=image?.let {fitCrop(it.width,it.height,sizes.getValue(shape),zoom,center.x,center.y)}
    PageMotion(remember {Any()},back=close,enabled=!working) {
        val leave=LocalExit.current
        Column(Modifier.fillMaxSize().background(Back).imePadding()) {
            TitleBar("编辑图片",leave) {
                ToolIcon(Icons.AutoMirrored.Filled.RotateRight,"旋转") {if(!working) angle=(angle+90)%360}
                TextButton(enabled=!working && image!=null,onClick={
                    if(crop!=null) scope.launch {
                        working=true
                        try {
                            val label=if(mark) "@"+m.account.name else ""
                            val output=withContext(Dispatchers.IO) {saveEdit(c,image,crop,label)}
                            m.replace(uri,output)
                            leave()
                        } catch(cancel:CancellationException) {throw cancel}
                          catch(_:Exception) {error="无法保存修改";working=false}
                    }
                }) {Text("完成",color=BarText)}
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black),contentAlignment=Alignment.Center) {
                if(image!=null && crop!=null) {
                    val state=rememberTransformableState { _,scale,pan,_ ->
                        val box=fitCrop(image.width,image.height,sizes.getValue(shape),zoom,center.x,center.y)
                        zoom=(zoom*scale).coerceIn(1f,5f)
                        center=Offset((box.x+box.w*(.5f-pan.x/size.width))/image.width,
                            (box.y+box.h*(.5f-pan.y/size.height))/image.height)
                    }
                    val frame=remember(image) {image.asImageBitmap()}
                    Box(Modifier.aspectRatio(crop.w.toFloat()/crop.h).onSizeChanged { size=it }
                        .transformable(state,enabled=!working).border(1.dp,Color.White)) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                            drawImage(frame,srcOffset=IntOffset(crop.x,crop.y),srcSize=IntSize(crop.w,crop.h),
                                dstSize=IntSize(this.size.width.toInt(),this.size.height.toInt()))
                        }
                        if(mark) Text("@"+m.account.name,Modifier.align(Alignment.BottomEnd).padding(10.dp),maxLines=1,color=Color.White)
                    }
                }
                if(working || image==null && error.isEmpty()) CircularProgressIndicator()
            }
            if(error.isNotEmpty()) Text(error,Modifier.padding(10.dp),color=Aqua)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                sizes.keys.forEach { name -> TextButton(onClick={shape=name},enabled=!working) {
                    Text(name,color=if(shape==name) Aqua else Ink)
                } }
            }
            Row(Modifier.padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("缩放")
                Slider(zoom,onValueChange={zoom=it},valueRange=1f..5f,modifier=Modifier.weight(1f).padding(horizontal=8.dp),enabled=!working)
                Checkbox(mark,onCheckedChange={mark=it},enabled=!working)
                Text("昵称水印")
            }
            Text("拖动调整裁剪区域。保存为静态照片，保留相册原图。",Modifier.padding(12.dp),fontSize=12.sp,color=Muted)
        }
    }
}
