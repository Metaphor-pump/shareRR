package dev.sharerr

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest

internal enum class SaveKind(val label:String,val folder:String,val option:Option) {
    IMAGE("图片","Pictures/ShareRR",Option.UNIQUE_IMAGES),
    VIDEO("视频","Movies/ShareRR",Option.UNIQUE_VIDEOS);

    val pathKey get()="saveFolder$name"
    fun target(p:Preferences)=SaveTarget(this,p.choice(pathKey,""),p[option])
}

internal data class SaveTarget(val kind:SaveKind,val tree:String="",val unique:Boolean=true) {
    val location get()=if(tree.isBlank()) {
        if(Build.VERSION.SDK_INT>=29) kind.folder else "首次保存时选择目录"
    } else runCatching { DocumentsContract.getTreeDocumentId(tree.toUri()).replaceFirst("primary:","内部存储/") }
        .getOrDefault("所选文件夹")
}

internal data class SavedMedia(val uri:Uri,val duplicate:Boolean) {
    fun message(target:SaveTarget)=if(duplicate) "已保存过，跳过重复文件" else "已保存至 ${target.location}"
}

internal fun ByteArray.mediaHash()=MessageDigest.getInstance("SHA-256").digest(this).toHexString()

private suspend fun File.contentHash():String {
    val digest=MessageDigest.getInstance("SHA-256")
    val scope=currentCoroutineContext()
    inputStream().use { input ->
        val bytes=ByteArray(65536)
        while(true) {
            scope.ensureActive()
            val count=input.read(bytes)
            if(count<0) break
            digest.update(bytes,0,count)
        }
    }
    return digest.digest().toHexString()
}

// Keep only hashes and output URIs. A deleted file must be downloadable again.
internal class MediaSave(private val context:Context,private val target:SaveTarget) {
    private val resolver=context.contentResolver
    private val index=context.getSharedPreferences("saved-media",Context.MODE_PRIVATE)
    private fun key(id:String)="${target.kind}|${target.tree}|$id".toByteArray().mediaHash()

    fun existing(id:String):SavedMedia? {
        if(!target.unique) return null
        val uri=index.getString(key(id),null)?.toUri() ?: return null
        val valid=try {
            resolver.openFileDescriptor(uri,"r")?.use { it.statSize!=0L }==true
        } catch(_:java.io.FileNotFoundException) { false }
        return if(valid) SavedMedia(uri,true) else null
    }

    suspend fun publish(file:File,name:String,mime:String,sourceId:String?=null):SavedMedia {
        require(file.length()>0)
        val hash=file.contentHash()
        return locks[hash.first().digitToInt(16)].withLock {
            val saved=existing(hash) ?: SavedMedia(write(file,name,mime),false)
            index.edit {
                putString(key(hash),saved.uri.toString())
                if(sourceId!=null) putString(key(sourceId),saved.uri.toString())
            }
            saved
        }
    }

    private suspend fun write(file:File,name:String,mime:String):Uri {
        val custom=target.tree.isNotEmpty()
        val uri=if(custom) {
            val tree=target.tree.toUri()
            val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
            requireNotNull(DocumentsContract.createDocument(resolver,parent,mime,name))
        } else {
            check(Build.VERSION.SDK_INT>=29)
            val collection=if(target.kind==SaveKind.IMAGE) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            requireNotNull(resolver.insert(collection,ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME,name)
                put(MediaStore.MediaColumns.MIME_TYPE,mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH,target.kind.folder)
                put(MediaStore.MediaColumns.IS_PENDING,1)
            }))
        }
        try {
            val scope=currentCoroutineContext()
            requireNotNull(resolver.openOutputStream(uri,"w")).use { output ->
                file.inputStream().use { input ->
                    val bytes=ByteArray(65536)
                    while(true) {
                        scope.ensureActive()
                        val count=input.read(bytes)
                        if(count<0) break
                        output.write(bytes,0,count)
                    }
                }
            }
            scope.ensureActive()
            if(!custom && Build.VERSION.SDK_INT>=29) {
                check(resolver.update(uri,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null)>0)
            }
            return uri
        } catch(e:Throwable) {
            runCatching {
                if(custom) DocumentsContract.deleteDocument(resolver,uri) else resolver.delete(uri,null,null)
            }
            throw e
        }
    }

    private companion object {
        val locks=Array(16) { Mutex() }
    }
}
