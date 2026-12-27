package dev.sharerr

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.edit
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import java.util.concurrent.TimeUnit

internal const val DOWNLOAD_TAG="media-download"
internal const val NAME_TAG="filename:"

// Waiting workers suspend without holding an IO thread. Lowering the limit lets active writes finish.
internal class DownloadSlots(initial:Int) {
    private data class State(val limit:Int,val active:Int=0)
    private val state=MutableStateFlow(State(initial.coerceIn(1,4)))
    fun resize(limit:Int)=state.update { it.copy(limit=limit.coerceIn(1,4)) }
    suspend fun <T> run(task:suspend ()->T):T {
        while(true) {
            val previous=state.first { it.active<it.limit }
            if(state.compareAndSet(previous,previous.copy(active=previous.active+1))) break
        }
        try {
            currentCoroutineContext().ensureActive()
            return task()
        } finally { state.update { it.copy(active=it.active-1) } }
    }
}

internal object MediaDownloads {
    private val slots=DownloadSlots(2)
    private fun settings(context:Context)=context.getSharedPreferences(DOWNLOAD_TAG,Context.MODE_PRIVATE)
    fun limit(context:Context)=settings(context).getInt("limit",2)
    fun resize(context:Context,value:Int) {
        settings(context).edit { putInt("limit",value) }
        slots.resize(value)
    }
    suspend fun <T> run(context:Context,task:suspend ()->T):T {
        slots.resize(limit(context))
        return slots.run(task)
    }

    fun enqueue(context:Context,target:SaveTarget,url:String)=enqueueMany(context,target,listOf(url))

    fun enqueueMany(context:Context,target:SaveTarget,urls:List<String>) {
        val batch=if(target.unique) urls.distinct() else urls
        val start=System.currentTimeMillis()
        val count=batch.withIndex().count { (i,url) -> queue(context,target,url,"ShareRR_${start}_${i+1}",batch.size>1) }
        val message=when {
            count==0 -> "无法创建保存任务"
            batch.size==1 -> "${target.kind.label}已加入保存队列"
            else -> "已提交 $count 张原图，进度见下载管理"
        }
        Toast.makeText(context,message,Toast.LENGTH_SHORT).show()
    }

    private fun queue(context:Context,target:SaveTarget,url:String,name:String,batch:Boolean):Boolean {
        val manager=WorkManager.getInstance(context)
        val video=target.kind==SaveKind.VIDEO
        val result=runCatching {
            val request=OneTimeWorkRequestBuilder<MediaDownload>()
                .setInputData(workDataOf("url" to url,"video" to video,"tree" to target.tree,
                    "batch" to batch,"unique" to target.unique,"name" to name))
                .addTag(DOWNLOAD_TAG).addTag(NAME_TAG+target.kind.label+" · "+name)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,10,TimeUnit.SECONDS)
            if(video || batch) request.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            if(target.unique) {
                val key="${target.kind}|${target.tree}|$url".toByteArray().mediaHash()
                manager.enqueueUniqueWork(key,ExistingWorkPolicy.KEEP,request.build())
            } else manager.enqueue(request.build())
        }
        return result.isSuccess
    }
}

class MediaDownload(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val video=inputData.getBoolean("video",false)
        val kind=if(video) SaveKind.VIDEO else SaveKind.IMAGE
        val target=SaveTarget(kind,inputData.getString("tree").orEmpty(),inputData.getBoolean("unique",true))
        val url=inputData.getString("url").orEmpty()
        val name=requireNotNull(inputData.getString("name"))
        try {
            val saved=MediaDownloads.run(applicationContext) {
                progress(0)
                val store=MediaSave(applicationContext,target)
                if(video) saveVideo(store,url,name)
                else withGalleryFile(applicationContext,url) { file,mime,ext ->
                    store.publish(file,"$name.$ext",mime)
                }
            }
            finish(saved.message(target),true)
        } catch(e:CancellationException) { throw e }
        catch(_:SecurityException) { finish("保存失败，请重新选择保存目录",false) }
        catch(e:Exception) {
            val transient=e is SocketException || e is SocketTimeoutException || e is UnknownHostException ||
                e is TemporaryDownloadFailure
            if((video || inputData.getBoolean("batch",false)) && transient && runAttemptCount<2) Result.retry()
            else finish("${kind.label}保存失败，请检查网络、目录和剩余空间",false)
        }
    }

    private suspend fun finish(message:String,success:Boolean):Result {
        if(!inputData.getBoolean("batch",false)) withContext(Dispatchers.Main) { Toast.makeText(applicationContext,message,Toast.LENGTH_SHORT).show() }
        val data=workDataOf("message" to message)
        return if(success) Result.success(data) else Result.failure(data)
    }

    private suspend fun progress(percent:Int)=setProgress(workDataOf("percent" to percent))

    private suspend fun saveVideo(store:MediaSave,url:String,name:String):SavedMedia {
        require(url.isNotEmpty() && videoUrl(url)==url)
        val key="source:"+url.toByteArray().mediaHash()
        store.existing(key)?.let { return it }
        val file=File(applicationContext.cacheDir,"download-$id.part")
        try {
            fetch(url,file)
            return store.publish(file,"$name.mp4","video/mp4",key)
        } finally { file.delete() }
    }

    private class TemporaryDownloadFailure:IOException()

    private suspend fun fetch(url:String,file:File) {
        val connection=URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout=15000
            connection.readTimeout=30000
            connection.setRequestProperty("Referer",HOME)
            connection.setRequestProperty("Accept-Encoding","identity")
            val code=connection.responseCode
            if(code in 500..599 || code==429 || code==408) throw TemporaryDownloadFailure()
            check(code==200)
            val mime=connection.contentType.orEmpty().substringBefore(';').lowercase()
            check(mime.startsWith("video/") || mime=="application/octet-stream" || mime.isEmpty())
            val total=connection.contentLengthLong
            var size=0L
            var last=0L
            connection.inputStream.use { input ->
                file.outputStream().buffered().use { output ->
                    val buffer=ByteArray(65536)
                    while(true) {
                        currentCoroutineContext().ensureActive()
                        val count=input.read(buffer)
                        if(count<0) break
                        output.write(buffer,0,count)
                        size+=count
                        val now=SystemClock.elapsedRealtime()
                        if(total>0 && now-last>=500) {
                            progress((size*100/total).toInt().coerceIn(0,99))
                            last=now
                        }
                    }
                }
            }
            if(size==0L || (total>0 && size!=total)) throw TemporaryDownloadFailure()
            progress(100)
        } finally { connection.disconnect() }
    }
}
