package dev.sharerr

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.work.*
import kotlinx.coroutines.flow.first
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MediaSaveTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver=context.contentResolver

    @Test fun concurrentSavesAndDeletion()=runBlocking<Unit> {
        if(Build.VERSION.SDK_INT<29) return@runBlocking
        val file=File.createTempFile("dedup",".png",context.cacheDir)
        val outputs=mutableSetOf<Uri>()
        try {
            val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(System.nanoTime().toInt() or 0xff000000.toInt())
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
            val target=SaveTarget(SaveKind.IMAGE)
            val pair=List(2) { async(Dispatchers.IO) {
                MediaSave(context,target).publish(file,"ShareRR-test-${System.nanoTime()}.png","image/png")
            } }.awaitAll()
            outputs.addAll(pair.map { it.uri })
            assertEquals(1,outputs.size)
            assertEquals(1,pair.count { it.duplicate })
            val uri=outputs.single()
            assertArrayEquals(file.readBytes(),resolver.openInputStream(uri)!!.use { it.readBytes() })
            resolver.query(uri,arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),null,null,null)!!.use {
                assertTrue(it.moveToFirst())
                assertEquals("Pictures/ShareRR/",it.getString(0))
            }
            resolver.delete(uri,null,null)
            outputs.clear()
            val again=MediaSave(context,target).publish(file,"ShareRR-test.png","image/png")
            outputs.add(again.uri)
            assertFalse(again.duplicate)
            val copy=MediaSave(context,target.copy(unique=false)).publish(file,"ShareRR-test.png","image/png")
            outputs.add(copy.uri)
            assertEquals(2,outputs.size)
        } finally {
            file.delete()
            outputs.forEach { resolver.delete(it,null,null) }
        }
    }

    @Test fun videoWorkerSkipsPreviouslySavedSource()=runBlocking<Unit> {
        if(Build.VERSION.SDK_INT<29) return@runBlocking
        val url="https://example.weibocdn.com/${System.nanoTime()}.mp4"
        val target=SaveTarget(SaveKind.VIDEO)
        val source="source:"+url.toByteArray().mediaHash()
        val file=File.createTempFile("dedup",".mp4",context.cacheDir)
        // A container header is enough to exercise storage. The worker must never fetch this URL.
        file.writeBytes(byteArrayOf(0,0,0,24)+"ftypisom0000isommp42".toByteArray()+url.toByteArray())
        val store=MediaSave(context,target)
        val saved=store.publish(file,"ShareRR-test.mp4","video/mp4",source)
        try {
            resolver.query(saved.uri,arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),null,null,null)!!.use {
                assertTrue(it.moveToFirst())
                assertEquals("Movies/ShareRR/",it.getString(0))
            }
            val request=OneTimeWorkRequestBuilder<MediaDownload>()
                .setInputData(workDataOf("url" to url,"video" to true,"name" to "ShareRR-test")).build()
            val manager=WorkManager.getInstance(context)
            manager.enqueue(request)
            val info=withTimeout(20000) { manager.getWorkInfoByIdFlow(request.id).first { it?.state?.isFinished==true }!! }
            assertEquals(WorkInfo.State.SUCCEEDED,info.state)
            assertEquals("已保存过，跳过重复文件",info.outputData.getString("message"))
        } finally {
            resolver.delete(saved.uri,null,null)
            file.delete()
        }
        assertNull(store.existing(source))
    }
}
