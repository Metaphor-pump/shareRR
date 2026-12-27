package dev.sharerr

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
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
    val dir=File(context.cacheDir,"post-images").apply { mkdirs() }
    val expired=System.currentTimeMillis()-24*60*60*1000L
    dir.listFiles()?.filter { it.lastModified()<expired }?.forEach { it.delete() }
    val file=File.createTempFile("ShareRR-",".png",dir)
    try {
        bitmap.writePng(file.outputStream())
        val uri=FileProvider.getUriForFile(context,context.packageName+".postimages",file)
        Intent(Intent.ACTION_SEND).apply {
            type="image/png"
            putExtra(Intent.EXTRA_STREAM,uri)
            clipData=ClipData.newUri(context.contentResolver,"微博长图",uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch(failure: Throwable) {
        file.delete()
        throw failure
    }
}
