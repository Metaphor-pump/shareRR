package dev.sharerr

import android.app.ActivityManager
import android.content.Context
import android.graphics.*
import android.text.*
import android.text.style.ForegroundColorSpan
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class PostImage(val bitmap: Bitmap,val missing: Int,val dark: Boolean)
internal class PostImageTooTall : Exception()

// Measure text and media at a fixed print width, independent of screen density and scroll
// position. Keep only drawing commands until the full height and memory budget are known.
private const val WIDTH=1080
private const val MARGIN=48
private const val BODY=WIDTH-2*MARGIN
private const val QR_SIDE=226
private const val FOOTER_BOTTOM=42
// Export colors belong to the document and don't depend on the current screen theme.
private enum class Paper(val background:Int,val ink:Int,val muted:Int,val link:Int,val tile:Int,val divider:Int) {
    LIGHT(Color.WHITE,Color.rgb(33,40,47),Color.rgb(108,120,132),
        Color.rgb(16,120,117),Color.rgb(244,246,248),Color.rgb(229,233,236)),
    DARK(Color.rgb(33,33,33),Color.rgb(228,228,228),Color.rgb(173,173,173),
        Color.rgb(81,201,189),Color.rgb(48,48,48),Color.rgb(69,69,69))
}
private val stamp=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
private val highlights=Regex("""#[^#\n]{1,80}#|@[\p{L}\p{N}_-]+|https?://\S+""")

internal suspend fun renderPostImage(
    context: Context,post: Post,comments: List<Entry>,originals: Boolean,dark: Boolean=false
): PostImage=withContext(Dispatchers.Default) {
    val page=PostCanvas(context.applicationContext,originals,if(dark) Paper.DARK else Paper.LIGHT,
        HOME+"status/"+post.id)
    page.layout(post,comments)
    page.render()
}

private class PostCanvas(val context: Context,val originals: Boolean,val paper:Paper,val permalink:String) {
    private val commands=mutableListOf<suspend (Canvas)->Unit>()
    private var y=0
    private var missing=0
    private fun paint(color: Int)=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.color=color }

    private fun text(value: String,x: Int,width: Int,size: Int,color: Int=paper.ink,bold: Boolean=false,
                     single: Boolean=false,rich: Boolean=false) {
        if (value.isBlank()) return
        val styled=if (rich) SpannableString(value).apply {
            for (match in highlights.findAll(value)) {
                setSpan(ForegroundColorSpan(paper.link),match.range.first,match.range.last+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        } else value
        val brush=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize=size.toFloat()
            this.color=color
            if (bold) typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        }
        val builder=StaticLayout.Builder.obtain(styled,0,styled.length,brush,width)
            .setIncludePad(false).setLineSpacing(size*.22f,1f)
        if (single) builder.setMaxLines(1).setEllipsize(TextUtils.TruncateAt.END)
        val layout=builder.build()
        val top=y
        commands+={ canvas ->
            canvas.withTranslation(x.toFloat(),top.toFloat()) { layout.draw(this) }
        }
        y+=layout.height
    }

    private fun rule() {
        val top=y.toFloat()
        commands+={ it.drawRect(MARGIN.toFloat(),top,(WIDTH-MARGIN).toFloat(),top+2,paint(paper.divider)) }
        y+=2
    }

    private suspend fun decode(url: String,w: Int,h: Int): Bitmap? {
        if (url.isBlank()) return null
        val request=ImageRequest.Builder(context).data(url).allowHardware(false)
            .size(w.coerceAtMost(WIDTH),h.coerceAtMost(2600)).scale(Scale.FIT).build()
        val result=withTimeoutOrNull(12_000) { context.imageLoader.execute(request) }
        return (result as? SuccessResult)?.image?.toBitmap()
    }

    private fun image(part: Attachment,left: Int,top: Int,w: Int,h: Int,avatar: String?=null,fit: Boolean=false) {
        val rect=RectF(left.toFloat(),top.toFloat(),(left+w).toFloat(),(top+h).toFloat())
        val urls=if (originals && !part.video) listOf(part.large,part.small) else listOf(part.small,part.large)
        commands+={ canvas ->
            var photo: Bitmap?=null
            for (url in urls.distinct()) {
                photo=decode(url,w,h)
                if (photo!=null) break
            }
            val round=if (avatar!=null) w/2f else 10f
            val cx=rect.centerX()
            val cy=rect.centerY()
            canvas.withClip(Path().apply { addRoundRect(rect,round,round,Path.Direction.CW) }) {
                // Keep the initials legible in white even when the link color is light.
                canvas.drawColor(if (avatar!=null) Paper.LIGHT.link else paper.tile)
                if (photo!=null) {
                    val rw=w.toFloat()/photo.width
                    val rh=h.toFloat()/photo.height
                    val scale=if(fit) minOf(rw,rh) else maxOf(rw,rh)
                    val dx=photo.width*scale/2
                    val dy=photo.height*scale/2
                    canvas.drawBitmap(photo,null,RectF(cx-dx,cy-dy,cx+dx,cy+dy),paint(Color.WHITE))
                } else {
                    if (avatar==null) missing++
                    if (!part.video) {
                        val brush=paint(if (avatar!=null) Color.WHITE else paper.muted).apply {
                            textSize=if(avatar!=null) w*.44f else 30f
                            textAlign=Paint.Align.CENTER
                        }
                        canvas.drawText(avatar?.take(1) ?: "图片未加载",cx,cy-(brush.ascent()+brush.descent())/2,brush)
                    }
                }
                if (part.video) {
                    val r=minOf(w,h)*.12f
                    canvas.drawCircle(cx,cy,r,paint(0x99000000.toInt()))
                    canvas.drawPath(Path().apply {
                        moveTo(cx-r*.28f,cy-r*.43f)
                        lineTo(cx+r*.48f,cy)
                        lineTo(cx-r*.28f,cy+r*.43f)
                        close()
                    },paint(Color.WHITE))
                }
            }
        }
    }

    private fun media(post: Post,x: Int,width: Int) {
        val parts=post.media.ifEmpty {
            post.pics.mapIndexed { i,url -> Attachment(i.toString(),url,post.fullPics.getOrNull(i) ?: url,post.video) }
        }
        if (parts.isEmpty()) return
        val cols=when(parts.size) { 1->1; 2,4->2; else->3 }
        val gap=8
        val w=(width-gap*(cols-1))/cols
        val first=parts.first()
        val h=when {
            cols>1 -> w
            first.width>0 && first.height>0 -> (w*(first.height.toFloat()/first.width).coerceIn(.25f,6f)).roundToInt()
            first.video -> w*9/16
            else -> w
        }
        y+=24
        parts.forEachIndexed { i,part ->
            image(part,x+i%cols*(w+gap),y+i/cols*(h+gap),w,h,fit=cols==1)
        }
        y+=((parts.size+cols-1)/cols)*(h+gap)-gap
    }

    private fun author(name: String,face: String,at: Long,source: String,verified: Boolean) {
        val top=y
        image(Attachment("avatar",face,face),MARGIN,y,110,110,avatar=name)
        val x=MARGIN+136
        val origin=plain(source).trim().takeUnless {
            it.removePrefix("来自").trim().equals("ShareRR",ignoreCase=true)
        }
        val details=listOf(if(at>0) stamp.format(Instant.ofEpochMilli(at)) else "",origin.orEmpty())
            .filter(String::isNotBlank).joinToString("  ·  ")
        y+=if (details.isBlank()) 24 else 1
        text(name,x,WIDTH-MARGIN-x,44,bold=true,single=true)
        y+=6
        text(details,x,WIDTH-MARGIN-x,30,paper.muted,single=true)
        if (verified) commands+={ canvas ->
            val cx=MARGIN+98f
            val cy=top+96f
            canvas.drawCircle(cx,cy,25f,paint(paper.background))
            canvas.drawCircle(cx,cy,21f,paint(0xfff4982b.toInt()))
            canvas.drawText("V",cx,cy+11f,paint(Color.WHITE).apply {
                textSize=30f; textAlign=Paint.Align.CENTER; typeface=Typeface.DEFAULT_BOLD
            })
        }
        y=maxOf(y,top+110)+32
    }

    private fun quote(p: Post) {
        y+=26
        val block=RectF(MARGIN.toFloat(),y.toFloat(),(WIDTH-MARGIN).toFloat(),0f)
        commands+={ it.drawRoundRect(block,16f,16f,paint(paper.tile)) }
        y+=25
        text("@"+p.author,MARGIN+26,BODY-52,39,paper.link,bold=true,single=true)
        y+=12
        text(plain(p.html),MARGIN+26,BODY-52,39,rich=true)
        media(p,MARGIN+26,BODY-52)
        y+=26
        block.bottom=y.toFloat()
    }

    private fun comment(c: Entry) {
        y+=32
        val top=y
        image(Attachment("avatar",c.avatar,c.avatar),MARGIN,y,80,80,avatar=c.name)
        val x=MARGIN+104
        val w=BODY-104
        text(c.name,x,w,35,paper.link,bold=true,single=true)
        y+=8
        text(plain(c.text),x,w,38,rich=true)
        if(c.photo.isNotBlank()) {
            y+=16
            image(Attachment(c.id,c.photo,c.fullPhoto),x,y,280,280,fit=true)
            y+=280
        }
        y=maxOf(y,top+80)+28
        rule()
    }

    fun layout(post: Post,comments: List<Entry>) {
        y=50
        author(post.author,post.avatar,post.time,post.source,post.verified)
        text(plain(post.html),MARGIN,BODY,44,rich=true)
        media(post,MARGIN,BODY)
        post.repost?.let(::quote)
        y+=32
        text("转发 ${post.shares}      评论 ${post.comments}      赞 ${post.likes}",MARGIN,BODY,33,paper.muted)
        y+=34
        rule()
        if(comments.isNotEmpty()) {
            y+=34
            text("评论  ·  ${comments.size}",MARGIN,BODY,39,bold=true)
            comments.forEach(::comment)
        }
        y+=34
        val footer=y
        val left=BODY-QR_SIDE-32
        y+=52
        text("扫码查看微博",MARGIN,left,38,paper.link,bold=true,single=true)
        y+=18
        text(permalink.removePrefix("https://"),MARGIN,left,30,paper.muted,single=true)
        y=footer+QR_SIDE+FOOTER_BOTTOM
    }

    // Encode at the final pixel size so even a scaled long post has square,
    // sharp modules and a white quiet zone independent of the paper color.
    private fun stampCode(output:Bitmap,scale:Float) {
        val side=(QR_SIDE*scale).roundToInt()
        val code=QRCodeWriter().encode(permalink,BarcodeFormat.QR_CODE,side,side,
            mapOf(EncodeHintType.MARGIN to 4,EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H))
        val pixels=IntArray(side*side) { if(code[it%side,it/side]) Color.BLACK else Color.WHITE }
        val left=output.width-(MARGIN*scale).roundToInt()-side
        val top=output.height-(FOOTER_BOTTOM*scale).roundToInt()-side
        output.setPixels(pixels,0,side,left,top,side,side)

        // Size the badge against the actual symbol, excluding the quiet zone and pixel padding.
        val symbol=code.enclosingRectangle
        val cx=left+symbol[0]+symbol[2]/2f
        val cy=top+symbol[1]+symbol[3]/2f
        val radius=symbol[2]*.12f
        val canvas=Canvas(output)
        canvas.drawRoundRect(cx-radius,cy-radius,cx+radius,cy+radius,radius*.3f,radius*.3f,paint(Color.WHITE))
        val logo=BitmapFactory.decodeResource(context.resources,R.drawable.weibo_qr_logo)
        val half=radius*.84f
        canvas.drawBitmap(logo,null,RectF(cx-half,cy-half,cx+half,cy+half),paint(Color.WHITE))
    }

    suspend fun render(): PostImage {
        val low=context.getSystemService(ActivityManager::class.java).isLowRamDevice
        val pixels=if(low) 5_000_000f else 10_000_000f
        val scale=minOf(1f,sqrt(pixels/(WIDTH.toFloat()*y)),15_000f/y)
        if (scale<.42f) throw PostImageTooTall()
        val output=createBitmap((WIDTH*scale).roundToInt(),(y*scale).roundToInt())
        try {
            val canvas=Canvas(output)
            canvas.drawColor(paper.background)
            canvas.scale(scale,scale)
            for (draw in commands) {
                currentCoroutineContext().ensureActive()
                draw(canvas)
            }
            stampCode(output,scale)
            return PostImage(output,missing,paper==Paper.DARK)
        } catch (failure: Throwable) {
            output.recycle()
            throw failure
        }
    }
}
