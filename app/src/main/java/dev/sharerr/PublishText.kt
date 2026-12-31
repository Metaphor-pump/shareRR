package dev.sharerr

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.text.*
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import android.icu.text.BreakIterator

internal data class Face(val category:String,val text:String,val image:Int=0)

internal class Faces(context:Context) {
    val weibo:Map<String,Face>
    init {
        val names=context.resources.getStringArray(R.array.publish_faces)
        val images=context.resources.obtainTypedArray(R.array.publish_icons)
        try {
            weibo=names.mapIndexed { index,line ->
                Face(line.substringBefore('|'),line.substringAfter('|'),images.getResourceId(index,0))
            }.associateBy { it.text }
        } finally { images.recycle() }
    }
    private val assets=context.applicationContext.assets
    val emoji by lazy { assets.open("publish_emoji.txt").bufferedReader().useLines { lines->
        lines.filter { it.isNotBlank() }.map { Face("emoji",it) }.toList()
    } }
}

private val mentionOrTag=Regex("""@[^\s@#:,，。！？：；、【】\[\]]+|#[^#\n]+#""")
private val brackets=Regex("""\[[^\[\]\n]{1,28}\]""")

// The host uses the platform Material theme (min API 28).
@SuppressLint("ViewConstructor","ClickableViewAccessibility","AppCompatCustomView")
internal class PublishText(context:Context,private val model:PublishModel,private val faces:Faces):EditText(context) {
    var onPick:(String)->Unit={}
    var onTouch:()->Unit={}
    var highlight=0
    private var inserting=false
    private val imm get()=context.getSystemService(InputMethodManager::class.java)

    init {
        gravity=Gravity.START or Gravity.TOP
        inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions=EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setBackgroundColor(AndroidColor.TRANSPARENT)
        val gap=(10*resources.displayMetrics.density).toInt()
        setPadding(gap,gap,gap,gap)
        setLineSpacing(gap*.4f,1f)
        setText(model.text)
        setSelection(model.cursor.coerceIn(0,length()))
        addTextChangedListener(object:TextWatcher {
            private var trigger:String?=null
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(value:CharSequence,start:Int,before:Int,count:Int) {
                trigger=if(!inserting && count==1 && before==0) when(value[start]) {
                    '@' -> "@"
                    '#' -> if(value.subSequence(0,start).count { it=='#' }%2==0) "#" else null
                    else -> null
                } else null
            }
            override fun afterTextChanged(value:Editable) {
                model.text=value.toString()
                model.cursor=selectionStart.coerceAtLeast(0)
                decorate()
                val marker=trigger ?: return
                post { if(isAttachedToWindow && !model.pending) onPick(marker) }
            }
        })
    }
    fun decorate() {
        val e=text
        e.getSpans(0,e.length,ImageSpan::class.java).forEach(e::removeSpan)
        e.getSpans(0,e.length,ForegroundColorSpan::class.java).forEach(e::removeSpan)
        mentionOrTag.findAll(e).forEach {
            e.setSpan(ForegroundColorSpan(highlight),it.range.first,it.range.last+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val size=(textSize*1.18f).toInt()
        brackets.findAll(e).forEach { token ->
            val face=faces.weibo[token.value] ?: return@forEach
            val drawable=androidx.core.content.ContextCompat.getDrawable(context,face.image)?.mutate() ?: return@forEach
            drawable.setBounds(0,0,size,size)
            e.setSpan(ImageSpan(drawable,ImageSpan.ALIGN_BOTTOM),token.range.first,token.range.last+1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    fun insert(value:String,marker:String="") {
        if(model.pending) return
        val lo=minOf(selectionStart,selectionEnd).coerceAtLeast(0)
        val hi=maxOf(selectionStart,selectionEnd).coerceAtLeast(0)
        val start=if(marker.isNotEmpty() && lo>0 && text[lo-1]==marker[0]) lo-1 else lo
        inserting=true
        try {
            android.view.inputmethod.BaseInputConnection.removeComposingSpans(text)
            text.replace(start,hi,value)
            setSelection(start+value.length)
            model.cursor=selectionStart
        } finally { inserting=false }
    }
    fun erase(onlyFace:Boolean=false):Boolean {
        if(model.pending) return false
        val pos=selectionStart
        if(pos!=selectionEnd && !onlyFace) { insert("");return true }
        if(pos<1 || pos!=selectionEnd) return false
        val image=text.getSpans(pos-1,pos,ImageSpan::class.java).firstOrNull { text.getSpanEnd(it)==pos }
        if(image==null && onlyFace) return false
        val from=if(image!=null) text.getSpanStart(image) else {
            val boundaries=BreakIterator.getCharacterInstance()
            boundaries.setText(text.toString())
            boundaries.preceding(pos)
        }
        if(from<0) return false
        text.delete(from,pos)
        return true
    }
    override fun onCreateInputConnection(info:EditorInfo):InputConnection? {
        val original=super.onCreateInputConnection(info) ?: return null
        return object:InputConnectionWrapper(original,false) {
            override fun deleteSurroundingText(beforeLength:Int,afterLength:Int):Boolean =
                (beforeLength==1 && afterLength==0 && erase(true)) || super.deleteSurroundingText(beforeLength,afterLength)
        }
    }
    override fun onKeyDown(code:Int,event:KeyEvent):Boolean =
        (code==KeyEvent.KEYCODE_DEL && erase(true)) || super.onKeyDown(code,event)
    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN) onTouch()
        return super.onTouchEvent(event)
    }
    fun keyboard(show:Boolean) {
        showSoftInputOnFocus=show
        if(show) {
            requestFocus()
            post { if(isAttachedToWindow && hasFocus() && showSoftInputOnFocus) imm.showSoftInput(this,0) }
        } else imm.hideSoftInputFromWindow(windowToken,0)
    }
}

@Composable internal fun PublishField(
    field:PublishText,model:PublishModel,modifier:Modifier,onTouch:()->Unit,onPick:(String)->Unit
) {
    val ink=Ink.toArgb()
    val muted=Muted.toArgb()
    val accent=Aqua.toArgb()
    val size=LocalPrefs.current.font+1f
    AndroidView(factory={field},modifier=modifier,update={ view ->
        view.onTouch=onTouch
        view.onPick=onPick
        view.isEnabled=!model.pending
        view.hint=if(model.kind==PublishKind.REPLY) "回复 @${model.draft?.target?.name}" else "说点什么吧……"
        view.setTextColor(ink)
        view.setHintTextColor(muted)
        view.textSize=size
        if(view.highlight!=accent) { view.highlight=accent;view.decorate() }
    })
}

@Composable internal fun FacePanel(faces:Faces,store:PublishStore,field:PublishText,modifier:Modifier) {
    FaceGrid(faces,store,modifier,{field.insert(it)},{field.erase()})
}

@Composable internal fun FaceGrid(faces:Faces,store:PublishStore,modifier:Modifier,insert:(String)->Unit,erase:()->Unit) {
    val categories=listOf("最近","微博表情","Emoji","其他表情","浪小花")
    val scope=rememberCoroutineScope()
    var recent by remember { mutableStateOf(store.recent("faces")) }
    val pager=rememberPagerState(initialPage=if(recent.isEmpty()) 1 else 0) { categories.size }
    Column(modifier.background(CardBg)) {
        HorizontalDivider(color=Back)
        HorizontalPager(pager,Modifier.fillMaxWidth().weight(1f),verticalAlignment=Alignment.Top) { page ->
            val rows=remember(page,recent) { when(page) {
                0 -> recent.map { faces.weibo[it] ?: Face("emoji",it) }
                2 -> faces.emoji
                else -> faces.weibo.values.filter { it.category==when(page) {
                    1 -> "weibo"
                    3 -> "custom"
                    else -> "lxh"
                } }.distinctBy { it.image }
            } }
            if(rows.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) { Text("暂无最近使用",color=Muted) }
            else LazyVerticalGrid(GridCells.Adaptive(50.dp),Modifier.fillMaxSize()) {
                items(rows,key={it.text}) { face ->
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clickable {
                        insert(face.text)
                        store.record("faces",face.text)
                        recent=store.recent("faces")
                    },contentAlignment=Alignment.Center) {
                        if(face.image!=0) Image(painterResource(face.image),face.text,Modifier.size(31.dp))
                        else Text(face.text,fontSize=25.sp,maxLines=1)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Back),verticalAlignment=Alignment.CenterVertically) {
            categories.forEachIndexed { index,label ->
                val current=index==pager.currentPage
                Box(Modifier.weight(if(index==1 || index==3) 1.32f else 1f).height(44.dp)
                    .background(if(current) CardBg else Back).clickable { scope.launch { pager.animateScrollToPage(index) } },
                    contentAlignment=Alignment.Center) {
                    Text(label,color=if(current) Aqua else Ink,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick=erase) {
                Icon(Icons.AutoMirrored.Outlined.Backspace,"退格",tint=Ink)
            }
        }
    }
}
