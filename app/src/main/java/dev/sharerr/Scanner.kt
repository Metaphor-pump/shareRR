package dev.sharerr

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.*

internal class ScanPage:Destination { override fun close()=Unit }

internal fun decodeCode(w:Int,h:Int,pixels:IntArray):String? {
    val image=RGBLuminanceSource(w,h,pixels)
    for(source in listOf(image,image.invert())) {
        try {
            return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)),
                mapOf(DecodeHintType.TRY_HARDER to true,DecodeHintType.CHARACTER_SET to "UTF-8")).text
        } catch(_:ReaderException) { continue }
    }
    return null
}

private suspend fun Bitmap.scanCode()=withContext(Dispatchers.Default) {
    val data=IntArray(width*height)
    getPixels(data,0,width,0,0,width,height)
    decodeCode(width,height,data)
}

// A whole tall PNG reduced to 1800 px can leave less than one pixel per
// QR module. Retry just the footer at native resolution, with bounded memory.
@Suppress("DEPRECATION")
internal suspend fun scanPhotoCode(context:Context,uri:Uri):String? {
    val overview=readPhoto(context,uri,1800)
    try {
        val result=overview.scanCode()
        if(result!=null || overview.height<1799 || overview.height<overview.width*2) return result
    } finally { overview.recycle() }
    val corner=withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val decoder=BitmapRegionDecoder.newInstance(stream,false) ?: return@use null
            try {
                val w=decoder.width
                val h=decoder.height
                val side=minOf(w,h,512)
                decoder.decodeRegion(Rect(w-side,h-side,w,h),null)
            } finally { decoder.recycle() }
        }
    } ?: return null
    return try { corner.scanCode() } finally { corner.recycle() }
}

@Suppress("DEPRECATION")
@SuppressLint("ViewConstructor")
private class CameraPreview(c:Context,val unavailable:()->Unit):TextureView(c),TextureView.SurfaceTextureListener {
    private var camera:CameraDevice?=null
    private var output:Surface?=null
    private var generation=0
    init { surfaceTextureListener=this }
    fun stop() {
        generation++
        camera?.close()
        camera=null
        output?.release()
        output=null
    }
    @SuppressLint("MissingPermission")
    override fun onSurfaceTextureAvailable(texture:SurfaceTexture,w:Int,h:Int) {
        val service=context.getSystemService(CameraManager::class.java)
        val serial=++generation
        try {
            val id=service.cameraIdList.firstOrNull {
                service.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING]==CameraCharacteristics.LENS_FACING_BACK
            } ?:service.cameraIdList.first()
            val size=service.getCameraCharacteristics(id)[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
                ?.getOutputSizes(SurfaceTexture::class.java)?.minByOrNull { kotlin.math.abs(1280-it.width) }
            if(size!=null) texture.setDefaultBufferSize(size.width,size.height)
            val surface=Surface(texture)
            output=surface
            service.openCamera(id, object:CameraDevice.StateCallback() {
                override fun onOpened(device:CameraDevice) {
                    if(serial!=generation) { device.close();return }
                    camera=device
                    try {
                        device.createCaptureSession(listOf(surface),object:CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session:CameraCaptureSession) {
                                if(serial!=generation) { session.close();return }
                                try {
                                    val request=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    request.addTarget(surface)
                                    request.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                    session.setRepeatingRequest(request.build(),null,null)
                                } catch(_:Exception) { if(serial==generation) unavailable() }
                            }
                            override fun onConfigureFailed(session:CameraCaptureSession) {
                                if(serial==generation) unavailable()
                            }
                        },null)
                    } catch(_:Exception) { if(serial==generation) unavailable() }
                }
                override fun onDisconnected(device:CameraDevice) {device.close();if(serial==generation) unavailable()}
                override fun onError(device:CameraDevice,error:Int)=onDisconnected(device)
            },null)
        } catch(_:Exception) { if(serial==generation) unavailable() }
    }
    override fun onSurfaceTextureDestroyed(texture:SurfaceTexture):Boolean { stop();return true }
    override fun onSurfaceTextureUpdated(texture:SurfaceTexture)=Unit
    override fun onSurfaceTextureSizeChanged(texture:SurfaceTexture,w:Int,h:Int)=Unit
}

@Composable internal fun Scanner(home:HomeModel) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var camera by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("开启相机扫描，或从相册选择二维码") }
    val access=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        camera=it
        if(!it) status="相机权限未开启，可从相册识别"
    }
    val select=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if(uri!=null) scope.launch {
            status="正在识别…"
            try {
                code=scanPhotoCode(context,uri).orEmpty()
                if(code.isBlank()) status="未找到二维码，请选择更清晰的图片"
            } catch(cancel:CancellationException) { throw cancel }
              catch(_:Exception) { status="无法识别这张图片" }
        }
    }
    val current by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    Column(Modifier.fillMaxSize().background(Back)) {
        TitleBar("扫一扫",LocalExit.current) {
            ToolIcon(Icons.Default.PhotoLibrary,"从相册识别") {
                camera=false
                select.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            if(code.isNotBlank()) {
                val link=readingTarget(code,"")
                Text("识别结果",color=Aqua)
                SelectionContainer { Text(code,Modifier.padding(16.dp)) }
                if(link!=null) Button(onClick={home.followLink(link)}) {Text("打开链接")}
                TextButton(onClick={code="";status="请将二维码放入取景框"}) {Text("继续扫描")}
            } else if(camera && LocalForeground.current && current==Lifecycle.State.RESUMED) {
                val preview=remember { CameraPreview(context) { camera=false;status="无法使用相机，可从相册识别" } }
                AndroidView(factory={preview},modifier=Modifier.widthIn(max=360.dp).fillMaxWidth().aspectRatio(.75f)
                    .border(2.dp,Aqua))
                DisposableEffect(preview) { onDispose {preview.stop()} }
                LaunchedEffect(preview) {
                    while(isActive && code.isEmpty()) {
                        delay(380)
                        if(preview.isAvailable) {
                            val bitmap=preview.getBitmap(600,800) ?: continue
                            try {
                                code=bitmap.scanCode()?.takeIf { it.isNotBlank() }.orEmpty()
                            } finally { bitmap.recycle() }
                        }
                    }
                }
                Text("对准二维码，识别后可确认打开",Modifier.padding(16.dp))
            } else {
                Text(status,Modifier.padding(12.dp))
                Button(onClick={
                    if(context.checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) camera=true
                    else access.launch(Manifest.permission.CAMERA)
                }) { Text("开启相机") }
            }
        }
    }
}
