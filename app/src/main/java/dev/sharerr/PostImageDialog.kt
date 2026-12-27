package dev.sharerr

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Rect
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class Stage { OPTIONS, COMMENTS, BUILDING, PREVIEW, FAILED }

private data class ImageContent(val post:Post,val comments:List<Entry>,val originals:Boolean)

@Composable private fun ImageOption(label:String,checked:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp)
        .toggleable(checked,role=Role.Checkbox,onValueChange=change)
        .padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
        Checkbox(checked,null,colors=CheckboxDefaults.colors(checkedColor=Accent))
        Text(label,Modifier.padding(start=12.dp),fontSize=14.sp,color=Ink)
    }
}

@Composable internal fun PostImageDialog(home: HomeModel,model: DetailModel,source:Rect?,close: ()->Unit) {
    val context=LocalContext.current
    val post=model.post
    val prefs=LocalPrefs.current
    val photos=listOfNotNull(post,post.repost).any { p -> p.pics.isNotEmpty() || p.media.any { !it.video } }
    val incomplete=post.longText || post.repost?.longText==true ||
        (post.html.isBlank() && post.authorId.isBlank() && post.media.isEmpty())
    var stage by remember { mutableStateOf(Stage.OPTIONS) }
    var commentIds by remember { mutableStateOf(emptySet<String>()) }
    var content by remember { mutableStateOf<ImageContent?>(null) }
    var result by remember { mutableStateOf<PostImage?>(null) }
    var failure by remember { mutableStateOf("") }
    fun generate(comments: List<Entry>) {
        content=ImageContent(post,comments,prefs[Option.POSTER_ORIGINAL])
        stage=Stage.BUILDING
    }
    suspend fun render(dark:Boolean):PostImage {
        val input=requireNotNull(content)
        return renderPostImage(context,input.post,input.comments,input.originals,dark)
    }
    fun choose() {
        result=null
        content=null
        stage=Stage.OPTIONS
    }
    val origin=remember {source}
    if(stage==Stage.COMMENTS || (stage==Stage.BUILDING && !content?.comments.isNullOrEmpty()))
        SelectComments(model.comments,commentIds,{commentIds=it},origin,::choose,::generate)
    when(stage) {
        Stage.OPTIONS -> AlertDialog(onDismissRequest=close,containerColor=CardBg,
            title={ Text("生成长图",fontSize=19.sp,color=Strong) },
            text={
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when {
                        model.updating -> LinearProgressIndicator(Modifier.fillMaxWidth(),color=Accent)
                        incomplete -> TextButton(onClick=model::reloadBody) { Text("全文尚未加载，点此重试",color=Aqua) }
                        else -> {
                            DropdownMenuItem(text={Text("不包括评论",color=Ink)},onClick={ generate(emptyList()) },
                                leadingIcon={Icon(Icons.AutoMirrored.Filled.Article,null,tint=Aqua)})
                            DropdownMenuItem(text={Text("包括评论",color=Ink)},onClick={ stage=Stage.COMMENTS },
                                leadingIcon={Icon(Icons.Default.Forum,null,tint=Aqua)})
                        }
                    }
                    HorizontalDivider(color=Tile)
                    ImageOption("深色模式",prefs[Option.POSTER_DARK]) {
                        home.settings.change(home.settings.config.with(Option.POSTER_DARK,it))
                    }
                    if (photos) ImageOption("微博图片使用原图",prefs[Option.POSTER_ORIGINAL]) {
                        home.settings.change(home.settings.config.with(Option.POSTER_ORIGINAL,it))
                    }
                }
            },confirmButton={ TextButton(onClick=close) { Text("取消",color=Aqua) } })
        Stage.COMMENTS -> Unit
        Stage.BUILDING -> {
            LaunchedEffect(Unit) {
                try {
                    result=render(prefs[Option.POSTER_DARK])
                    stage=Stage.PREVIEW
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: PostImageTooTall) {
                    failure="内容太长，请减少所选评论后重试"
                    stage=Stage.FAILED
                } catch (_: OutOfMemoryError) {
                    failure="可用内存不足，请关闭原图选项或减少评论后重试"
                    stage=Stage.FAILED
                } catch (_: Exception) {
                    failure="长图生成失败，请稍后重试"
                    stage=Stage.FAILED
                }
            }
            AlertDialog(onDismissRequest=close,containerColor=CardBg,
                text={ Row(verticalAlignment=Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp,color=Accent)
                    Text("正在生成长图…",Modifier.padding(start=16.dp),color=Ink)
                } },confirmButton={ TextButton(onClick=close) { Text("取消",color=Aqua) } })
        }
        Stage.FAILED -> AlertDialog(onDismissRequest=close,text={ Text(failure) },
            confirmButton={ TextButton(onClick=::choose) { Text("重新选择") } },
            dismissButton={ TextButton(onClick=close) { Text("取消") } })
        Stage.PREVIEW -> ImagePreview(requireNotNull(result),origin,::choose,close) { dark ->
            // Replace the displayed bitmap only once the new one is ready.
            result=render(dark)
            home.settings.change(home.settings.config.with(Option.POSTER_DARK,dark))
        }
    }
}

@Composable private fun SelectComments(thread: ThreadState,ids: Set<String>,change: (Set<String>)->Unit,
                                      source:Rect?,back: ()->Unit,generate: (List<Entry>)->Unit) {
    val visibility=LocalVisibility.current
    val rows=remember(thread.entries,thread.chronological,visibility) {
        thread.entries.filterNot(visibility::hide).let { if(thread.chronological) it.sortedByDescending(Entry::created) else it }
    }
    val selected=rows.filter { it.id in ids }
    LaunchedEffect(thread) { if (!thread.started) thread.fetch() }
    PageMotion(remember { Any() },back=back,source=source) {
        Surface(Modifier.fillMaxSize(),color=Back) {
            Column {
                TitleBar("选择评论",LocalExit.current) {
                    TextButton(onClick={generate(selected)},enabled=selected.isNotEmpty()) {
                        Text("生成 (${selected.size})",color=if(selected.isEmpty()) BarText.copy(.5f) else BarText)
                    }
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(rows,key={it.id}) { entry ->
                        val checked=entry.id in ids
                        Row(Modifier.fillMaxWidth().background(CardBg).toggleable(checked,role=Role.Checkbox) {
                            change(if(it) ids+entry.id else ids-entry.id)
                        }.padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                            Avatar(entry.avatar,entry.name,Modifier.size(36.dp),entry.uid)
                            Column(Modifier.padding(horizontal=12.dp).weight(1f)) {
                                Text(entry.name,color=Aqua,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(plain(entry.text).ifBlank { "图片评论" },color=Ink,fontSize=14.sp,lineHeight=21.sp,
                                    maxLines=5,overflow=TextOverflow.Ellipsis)
                            }
                            Checkbox(checked,null,colors=CheckboxDefaults.colors(checkedColor=Accent))
                        }
                        HorizontalDivider(color=Back)
                    }
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp),contentAlignment=Alignment.Center) {
                            when {
                                thread.loading -> CircularProgressIndicator(Modifier.size(24.dp),color=Accent,strokeWidth=2.dp)
                                thread.error!=null -> TextButton(onClick=thread::retry) { Text("加载失败，重试") }
                                thread.next!=null -> TextButton(onClick={thread.fetch()}) { Text("加载更多评论") }
                                rows.isEmpty() -> Text("暂无可选评论",color=Muted,fontSize=14.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ImagePreview(image: PostImage,source:Rect?,again: ()->Unit,close: ()->Unit,
                                    changeMode:suspend (Boolean)->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val name=remember { "ShareRR-${System.currentTimeMillis()}.png" }
    var exporting by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    val busy=exporting || switching
    val bitmap=image.bitmap
    fun toast(text: String)=Toast.makeText(context,text,Toast.LENGTH_SHORT).show()
    fun export(share: Boolean,document: Uri?=null) {
        if (busy) return
        exporting=true
        scope.launch {
            try {
                if (share) context.startActivity(Intent.createChooser(postImageShareIntent(context,bitmap),"分享图片"))
                else {
                    savePostImage(context,bitmap,name,document)
                    toast(if(document==null) "已保存到相册 ShareRR" else "图片已保存")
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { toast(if(share) "无法分享图片" else "保存失败，请检查存储空间") }
            finally { exporting=false }
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri!=null) export(false,uri)
    }
    var repeat by remember {mutableStateOf(false)}
    PageMotion(remember {Any()},back={if(repeat) again() else close()},source=source,enabled=!exporting) {
        val leave=LocalExit.current
        BackHandler(exporting) {}
        Surface(Modifier.fillMaxSize(),color=Back) {
            Column {
                TitleBar("长图预览",{ if(!exporting) leave() }) {
                    IconButton(enabled=!busy,onClick={
                        switching=true
                        scope.launch {
                            try { changeMode(!image.dark) }
                            catch(cancel:CancellationException) { throw cancel }
                            catch(_:OutOfMemoryError) { toast("内存不足，已保留原长图") }
                            catch(_:Exception) { toast("切换失败，已保留原长图") }
                            finally { switching=false }
                        }
                    }) {
                        Icon(if(image.dark) Icons.Default.LightMode else Icons.Default.DarkMode,
                            if(image.dark) "切换为浅色长图" else "切换为深色长图",tint=BarText)
                    }
                    TextButton(enabled=!busy,onClick={repeat=true;leave()}) { Text("重新生成",color=BarText) }
                }
                if(image.missing>0) Text("有 ${image.missing} 张配图未加载，可重新生成",Modifier.padding(12.dp),color=Ink,fontSize=13.sp)
                Box(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
                    Image(bitmap.asImageBitmap(),"微博长图",modifier=Modifier.fillMaxWidth()
                        .aspectRatio(bitmap.width.toFloat()/bitmap.height),contentScale=ContentScale.FillBounds)
                }
                Box(Modifier.fillMaxWidth().height(4.dp)) {
                    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Accent)
                }
                Row(Modifier.fillMaxWidth().background(CardBg).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
                    TextButton(enabled=!busy,modifier=Modifier.weight(1f),onClick={
                        if(Build.VERSION.SDK_INT>=29) export(false) else picker.launch(name)
                    }) {
                        Icon(Icons.Default.SaveAlt,null,Modifier.size(20.dp),tint=Aqua)
                        Text("保存图片",Modifier.padding(start=8.dp),color=Aqua)
                    }
                    TextButton(enabled=!busy,modifier=Modifier.weight(1f),onClick={export(true)}) {
                        Icon(Icons.Default.Share,null,Modifier.size(20.dp),tint=Aqua)
                        Text("分享图片",Modifier.padding(start=8.dp),color=Aqua)
                    }
                }
            }
        }
    }
}
