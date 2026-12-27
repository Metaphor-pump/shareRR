package dev.sharerr

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

internal data class UploadImage(val data:ByteArray,val mime:String,val filename:String) {
    fun chunks()=sequence {
        // Each chunk can be decoded separately, with no padding except the final chunk.
        val block=3*32768
        for(start in data.indices step block) {
            yield(Base64.encodeToString(data,start,minOf(data.size-start,block),Base64.NO_WRAP))
        }
    }
}

internal suspend fun selectedImage(resolver:ContentResolver,uri:Uri):UploadImage=withContext(Dispatchers.IO) {
    require(uri.scheme==ContentResolver.SCHEME_CONTENT)
    val bytes=ByteArrayOutputStream()
    resolver.openInputStream(uri)?.use { input ->
        val buf=ByteArray(65536)
        while(true) {
            val read=input.read(buf)
            if(read<0) break
            if(bytes.size()+read>32*1024*1024) throw RemoteIssue(RemoteIssue.Kind.WEB,"原图超过 32 MB，请选择较小的图片")
            bytes.write(buf,0,read)
        }
    }
    val raw=bytes.toByteArray()
    require(raw.isNotEmpty())
    if(raw.size>=6 && String(raw,0,6,Charsets.US_ASCII) in setOf("GIF87a","GIF89a")) {
        if(raw.size>8*1024*1024) throw RemoteIssue(RemoteIssue.Kind.WEB,"动图超过 8 MB，请选择较小的图片")
        return@withContext UploadImage(raw,"image/gif","image.gif")
    }
    val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(raw))) { decoder,info,_ ->
        val w=info.size.width
        val h=info.size.height
        val scale=minOf(1f,4096f/maxOf(w,h),kotlin.math.sqrt(8_000_000f/w/h))
        decoder.setTargetSize((w*scale).toInt().coerceAtLeast(1),(h*scale).toInt().coerceAtLeast(1))
        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
    }
    try {
        bytes.reset()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG,90,bytes))
        if(bytes.size()>8*1024*1024) {
            bytes.reset()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG,78,bytes))
        }
        UploadImage(bytes.toByteArray(),"image/jpeg","image.jpg")
    } finally { bitmap.recycle() }
}
