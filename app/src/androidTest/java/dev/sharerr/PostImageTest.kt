package dev.sharerr

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import coil3.imageLoader
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PostImageTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun gallerySharePreservesAnimatedGifWhenTheUrlSaysJpeg()=runBlocking<Unit> {
        // Two 1x1 frames with different palette indices.
        val bytes=("47494638396101000100800000000000ffffff"+
            "21f904000a0000002c0000000001000100000202440100"+
            "21f904000a0000002c00000000010001000002024c01003b")
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val url="https://wx1.sinaimg.cn/large/test-${System.nanoTime()}.jpg?x=1"
        val disk=requireNotNull(context.imageLoader.diskCache)
        val editor=requireNotNull(disk.openEditor(url))
        disk.fileSystem.write(editor.metadata) {}
        disk.fileSystem.write(editor.data) { write(bytes) }
        editor.commit()
        try {
            val send=galleryShareIntent(context,url)
            assertEquals("image/gif",send.type)
            val uri=send.clipData!!.getItemAt(0).uri
            try {
                assertEquals("image/gif",context.contentResolver.getType(uri))
                assertArrayEquals(bytes,context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            } finally { context.contentResolver.delete(uri,null,null) }
        } finally { disk.remove(url) }
    }

    private fun checkCode(bitmap:Bitmap,id:String,full:Boolean=false) {
        val w=if(full) bitmap.width else bitmap.width*3/10
        val h=if(full) bitmap.height else w
        val pixels=IntArray(w*h)
        bitmap.getPixels(pixels,0,w,bitmap.width-w,bitmap.height-h,w,h)
        val scale=bitmap.width/1080f
        val cx=w-(161*scale).toInt()
        val cy=h-(155*scale).toInt()
        val radius=(24*scale).toInt()
        assertTrue("二维码中央应显示微博红色标志",(cy-radius..cy+radius).any { y ->
            (cx-radius..cx+radius).any { x ->
                val pixel=pixels[y*w+x]
                Color.red(pixel)>180 && Color.green(pixel)<90 && Color.blue(pixel)<90
            }
        })
        val link=decodeCode(w,h,pixels)
        assertEquals("https://m.weibo.cn/status/$id",link)
        assertEquals(id,statusId(link!!))
    }

    private fun fixture(color: Int): File {
        val file=File.createTempFile("test-picture-",".png",context.cacheDir)
        val bitmap=Bitmap.createBitmap(128,96,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
        return file
    }

    @Test fun appSourceDoesNotAppearOnPoster()=runBlocking<Unit> {
        val post=JSONObject("""{"id":5380684610012445,"user":{"id":42,"screen_name":"作者"},"text":"正文"}""").asPost()!!
        val clean=renderPostImage(context,post.copy(source=""),emptyList(),originals=false)
        val tagged=renderPostImage(context,post.copy(source="来自 ShareRR"),emptyList(),originals=false)
        try {
            assertTrue(clean.bitmap.sameAs(tagged.bitmap))
            checkCode(tagged.bitmap,post.id)
        } finally { clean.bitmap.recycle();tagged.bitmap.recycle() }
    }

    @Test fun darkPaperChangesTextQuoteAndDividersWithoutMovingContent()=runBlocking<Unit> {
        val post=JSONObject("""{"id":5380684610012445,"user":{"id":42,"screen_name":"作者"},"text":"正文与 #话题# @用户"}""").asPost()!!
        val quoted=post.copy(id="22",html="转发原文")
        val entry=Entry("31","32","评论者","","评论内容",0,"",1,false,false)
        val light=renderPostImage(context,post.copy(repost=quoted),listOf(entry),originals=false)
        val dark=renderPostImage(context,post.copy(repost=quoted),listOf(entry),originals=false,dark=true)
        try {
            assertFalse(light.dark)
            assertTrue(dark.dark)
            assertEquals(light.bitmap.width,dark.bitmap.width)
            assertEquals(light.bitmap.height,dark.bitmap.height)
            assertEquals(Color.WHITE,light.bitmap.getPixel(0,0))
            assertEquals(Color.rgb(33,33,33),dark.bitmap.getPixel(0,0))
            checkCode(light.bitmap,post.id,full=true)
            checkCode(dark.bitmap,post.id,full=true)
            val colors=mutableSetOf<Int>()
            val line=IntArray(dark.bitmap.width)
            for(y in 0 until dark.bitmap.height) {
                dark.bitmap.getPixels(line,0,line.size,0,y,line.size,1)
                for(x in 152 until 1032) colors+=line[x]
            }
            assertTrue("正文",Color.rgb(228,228,228) in colors)
            assertTrue("链接",Color.rgb(81,201,189) in colors)
            assertTrue("引用背景",Color.rgb(48,48,48) in colors)
            assertTrue("分隔线",Color.rgb(69,69,69) in colors)
            assertTrue("辅助文字",Color.rgb(173,173,173) in colors)
        } finally { light.bitmap.recycle();dark.bitmap.recycle() }
    }

    @Test fun longPostCodeSurvivesAutomaticScaling()=runBlocking<Unit> {
        val post=JSONObject("""{"id":5380684610012445,"user":{"id":42,"screen_name":"作者"},"text":"正文"}""").asPost()!!
            .copy(html="测试长微博<br>".repeat(200))
        val result=renderPostImage(context,post,emptyList(),originals=false,dark=true)
        try {
            assertTrue(result.bitmap.width<1080)
            checkCode(result.bitmap,post.id)
            val uri=postImageShareIntent(context,result.bitmap).clipData!!.getItemAt(0).uri
            try {
                assertEquals("https://m.weibo.cn/status/${post.id}",scanPhotoCode(context,uri))
            } finally { context.contentResolver.delete(uri,null,null) }
        } finally { result.bitmap.recycle() }
    }

    @Test fun completeLongBodyQuoteSelectedCommentsAndPngRoundTrip()=runBlocking<Unit> {
        val thumb=fixture(Color.CYAN)
        val original=fixture(Color.MAGENTA)
        val resolver=context.contentResolver
        try {
            val author="""{"id":42,"screen_name":"测试作者","verified":true}"""
            val seed=JSONObject("""{"id":12345,"user":$author,"text":"引用的原文","comments_count":3}""").asPost()!!
            val image=Attachment("1",thumb.path,original.path,width=128,height=96)
            val quoted=seed.copy(media=listOf(image,image.copy(key="2",video=true)))
            val post=seed.copy(id="12346",time=1700000000000L,source="测试来源",avatar=thumb.path,
                html="在 #城市漫步# 记录今天的日落 <img alt='[太阳]'>。<br>"+
                    (1..38).joinToString("<br>") { "第 ${it} 行文字，直到最后一行。" },
                media=listOf(image),repost=quoted)
            val comment=Entry("111","22","评论作者",thumb.path,"选中的评论",0,"",1,false,false,
                photo=thumb.path,fullPhoto=original.path)
            val preview=renderPostImage(context,post,emptyList(),false)
            assertEquals(0,preview.missing)
            assertEquals(Color.WHITE,preview.bitmap.getPixel(0,0))
            val firstHeight=preview.bitmap.height
            assertTrue(firstHeight>2608)
            assertTrue((firstHeight-850 until firstHeight-300).any { preview.bitmap.getPixel(100,it)==Color.CYAN })
            preview.bitmap.recycle()
            val result=renderPostImage(context,post,listOf(comment),originals=true,dark=true)
            val output=result.bitmap
            try {
                assertEquals(1080,output.width)
                assertEquals(Color.rgb(33,33,33),output.getPixel(0,0))
                assertEquals(Color.CYAN,output.getPixel(103,105))
                assertEquals(0,result.missing)
                assertTrue(output.height>firstHeight+280)
                // Verify the original photo in the selected comment near the very bottom.
                assertTrue((output.height-620 until output.height-300).any { output.getPixel(285,it)==Color.MAGENTA })
                val share=postImageShareIntent(context,output)
                assertEquals(Intent.ACTION_SEND,share.action)
                assertEquals("image/png",share.type)
                assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)
                val shared=share.clipData!!.getItemAt(0).uri
                assertEquals(context.packageName+".postimages",shared.authority)
                try {
                    resolver.openInputStream(shared)!!.use {
                        val png=BitmapFactory.decodeStream(it)!!
                        try {
                            assertTrue("分享文件与预览不一致",output.sameAs(png))
                            checkCode(png,post.id)
                        }
                        finally { png.recycle() }
                    }
                } finally { resolver.delete(shared,null,null) }
                if(Build.VERSION.SDK_INT>=29) {
                    val uri=savePostImage(context,output,"ShareRR-test-${System.nanoTime()}.png",SaveTarget(SaveKind.IMAGE,unique=false)).uri
                    try {
                        assertEquals("https://m.weibo.cn/status/${post.id}",scanPhotoCode(context,uri))
                        resolver.openInputStream(uri)!!.use { stream ->
                            val saved=BitmapFactory.decodeStream(stream)!!
                            try {
                                assertTrue("相册图片与预览不一致",output.sameAs(saved))
                                checkCode(saved,post.id)
                            }
                            finally { saved.recycle() }
                        }
                    } finally { resolver.delete(uri,null,null) }
                }
            } finally { output.recycle() }
        } finally {
            thumb.delete()
            original.delete()
        }
    }
}
