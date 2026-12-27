package dev.sharerr

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

private fun Bitmap.writePng(output: OutputStream) {
    output.buffered().use { check(compress(Bitmap.CompressFormat.PNG,100,it)) }
}

// API 28 uses a user-chosen document. Newer devices can publish directly to Pictures.
internal suspend fun savePostImage(context: Context,bitmap: Bitmap,name: String,document: Uri?=null): Uri =
    withContext(Dispatchers.IO) {
        val resolver=context.contentResolver
        if (document!=null) {
            bitmap.writePng(requireNotNull(resolver.openOutputStream(document)))
            return@withContext document
        }
        check(Build.VERSION.SDK_INT>=29)
        val data=ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,name)
            put(MediaStore.Images.Media.MIME_TYPE,"image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/ShareRR")
            put(MediaStore.Images.Media.IS_PENDING,1)
        }
        val uri=requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,data))
        try {
            bitmap.writePng(requireNotNull(resolver.openOutputStream(uri)))
            data.clear()
            data.put(MediaStore.Images.Media.IS_PENDING,0)
            check(resolver.update(uri,data,null,null)>0)
            uri
        } catch (failure: Throwable) {
            resolver.delete(uri,null,null)
            throw failure
        }
    }

internal suspend fun postImageShareIntent(context: Context,bitmap: Bitmap): Intent=withContext(Dispatchers.IO) {
    imageShareIntent(context,"微博长图","image/png","png",bitmap::writePng)
}

// Copy the downloaded file, including every animation frame. The on-screen painter
// may be downsampled or zoomed, and a CDN filename need not match its media type.
internal suspend fun galleryShareIntent(context:Context,url:String):Intent=withContext(Dispatchers.IO) {
    val loader=context.imageLoader
    val disk=requireNotNull(loader.diskCache)
    val cached=disk.openSnapshot(url) ?: run {
        // An image can still be in memory after its disk entry was evicted.
        require(url.isNotBlank() && safeImage(url)==url)
        loader.execute(ImageRequest.Builder(context).data(url).diskCacheKey(url)
            .memoryCachePolicy(CachePolicy.DISABLED).size(64,64).build())
        requireNotNull(disk.openSnapshot(url))
    }
    cached.use { snapshot ->
        val source=snapshot.data.toFile()
        val info=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeFile(source.path,info)
        val mime=requireNotNull(info.outMimeType)
        require(mime.startsWith("image/") && info.outWidth>0 && info.outHeight>0)
        val ext=requireNotNull(MimeTypeMap.getSingleton().getExtensionFromMimeType(mime))
        imageShareIntent(context,"微博图片",mime,ext) { out ->
            source.inputStream().use { it.copyTo(out) }
        }
    }
}

private fun imageShareIntent(
    context:Context,label:String,mime:String,extension:String,write:(OutputStream)->Unit
):Intent {
    val dir=File(context.cacheDir,"post-images").apply { mkdirs() }
    val expired=System.currentTimeMillis()-24*60*60*1000L
    dir.listFiles()?.filter { it.lastModified()<expired }?.forEach { it.delete() }
    val file=File.createTempFile("ShareRR-",".$extension",dir)
    return try {
        file.outputStream().use(write)
        val uri=FileProvider.getUriForFile(context,context.packageName+".postimages",file)
        Intent(Intent.ACTION_SEND).apply {
            type=mime
            putExtra(Intent.EXTRA_STREAM,uri)
            clipData=ClipData.newUri(context.contentResolver,label,uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch(failure: Throwable) {
        file.delete()
        throw failure
    }
}
