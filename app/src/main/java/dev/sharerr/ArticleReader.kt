package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import kotlinx.coroutines.*

@Composable internal fun ArticleReader(home:HomeModel,destination:FeaturePage) = key(destination.page) {
    val page=destination.page
    val prefs=LocalPrefs.current
    val font=destination.font.takeIf {it>0} ?: (prefs.font+2).coerceAtMost(28)
    val parsed by produceState<ArticleContent?>(null,page) {
        value=withContext(Dispatchers.Default) {articleContent(page.body.ifBlank {page.text},page.cover)}
    }
    val content=parsed
    val list=destination.list
    val scope=rememberCoroutineScope()
    val keyboard=LocalSoftwareKeyboardController.current
    val target=readingTarget(page.link,"")
    var zoom by remember {mutableStateOf(false)}
    var find by remember {mutableStateOf(false)}
    var term by remember {mutableStateOf("")}
    var index by remember {mutableIntStateOf(0)}
    val matches=remember(content,term) {content?.find(term).orEmpty()}
    var sections by remember {mutableStateOf(false)}
    var translate by remember {mutableStateOf(false)}
    var gallery by remember {mutableStateOf<Preview?>(null)}
    val sites=remember(content) { List(content?.images?.size ?: 0) {MotionSite()} }
    fun go(i:Int) {
        keyboard?.hide()
        scope.launch {list.animateScrollToItem(i+1)}
    }
    fun move(by:Int) {
        if(matches.isEmpty()) return
        index=(index+by+matches.size)%matches.size
        go(matches[index])
    }
    fun preview(i:Int) {
        if(content!=null) gallery=Preview(content.images,i,
            frames=sites.mapIndexedNotNull { at,site ->site.frame()?.let {at to it} }.toMap())
    }
    fun original() {
        if(target==null) return
        if(trusted(page.link.toUri())) home.openFeature(page.link,page.kind) else home.followLink(target)
    }
    Column(Modifier.fillMaxSize().background(CardBg)) {
        TitleBar(page.kind,LocalExit.current) {
            if(!content?.headings.isNullOrEmpty()) Box {
                ToolIcon(Icons.AutoMirrored.Filled.FormatListBulleted,"文章目录") {sections=true}
                DropdownMenu(sections,{sections=false},Modifier.heightIn(max=380.dp)) {
                    content.let { c -> c.headings.forEach { i ->
                        DropdownMenuItem(text={ Text(c.parts[i].text,maxLines=1,overflow=TextOverflow.Ellipsis) },onClick={
                            sections=false
                            go(i)
                        })
                    } }
                }
            }
            ToolIcon(Icons.Default.Search,"文内搜索") {
                find=!find;zoom=false
                if(!find) {term="";keyboard?.hide()}
            }
            ToolIcon(Icons.Default.TextFields,"阅读字号") {zoom=!zoom;find=false;term="";keyboard?.hide()}
            ToolIcon(Icons.Default.Translate,"翻译") {translate=true}
        }
        androidx.compose.animation.AnimatedVisibility(zoom,enter=androidx.compose.animation.expandVertically(),
            exit=androidx.compose.animation.shrinkVertically()) {
            Row(Modifier.fillMaxWidth().background(Tile).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={destination.font=(font-1).coerceAtLeast(12)}) {Icon(Icons.Default.TextDecrease,"缩小字号")}
                Slider(font.toFloat(),{destination.font=it.toInt()},Modifier.weight(1f),valueRange=12f..28f,steps=15)
                IconButton(onClick={destination.font=(font+1).coerceAtMost(28)}) {Icon(Icons.Default.TextIncrease,"放大字号")}
                TextButton(onClick={destination.font=0}) {Text("默认")}
            }
        }
        if(find) Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically) {
            OutlinedTextField(term,{term=it.take(64);index=0},Modifier.weight(1f),singleLine=true,placeholder={ Text("查找段落") })
            Text(if(matches.isEmpty()) "0" else "${index+1}/${matches.size}",Modifier.padding(start=8.dp),color=Muted,fontSize=12.sp)
            IconButton(enabled=matches.isNotEmpty(),onClick={move(-1)}) {Icon(Icons.Default.KeyboardArrowUp,"上一处")}
            IconButton(enabled=matches.isNotEmpty(),onClick={move(1)}) {Icon(Icons.Default.KeyboardArrowDown,"下一处")}
        }
        LaunchedEffect(matches) {if(matches.isNotEmpty()) list.scrollToItem(matches.first()+1)}
        if(content==null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LazyColumn(Modifier.fillMaxSize(),state=list,contentPadding=PaddingValues(18.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item("header") {
                SelectionContainer {
                    Text(plain(page.title),color=Strong,fontWeight=FontWeight.Bold,fontSize=(font+6).sp,lineHeight=(font+16).sp)
                }
                if(destination.author.isNotBlank()) Text(destination.author,Modifier.padding(vertical=12.dp),color=Muted,fontSize=14.sp)
                if(page.cover.isNotEmpty() && content.images.firstOrNull()==page.cover)
                    ArticlePicture(page.cover,"封面",sites[0]) {preview(0)}
            }
            itemsIndexed(content.parts,key={i,_->i}) { i,block ->
                val highlighted=find && matches.getOrNull(index)==i
                val bg=if(highlighted) Modifier.background(Accent.copy(.15f)) else Modifier
                when(block.type) {
                    ParagraphType.IMAGE -> ArticlePicture(content.images[block.image],block.text.ifBlank {"插图 ${block.image+1}"},
                        sites[block.image]) {preview(block.image)}
                    ParagraphType.HEADING -> Text(block.text,bg.padding(top=8.dp),color=Strong,fontWeight=FontWeight.Bold,
                        fontSize=(font+3).sp,lineHeight=(font+12).sp)
                    ParagraphType.CAPTION -> Text(block.text,bg,fontSize=(font-3).sp,lineHeight=(font+5).sp,color=Muted)
                    else -> {
                        val quoted=block.type==ParagraphType.QUOTE
                        val style=if(quoted) Modifier.background(Tile).padding(12.dp) else Modifier
                        CompositionLocalProvider(LocalPrefs provides prefs.copy(font=if(quoted) font-1 else font),
                            LocalSearchHighlight provides term.trim()) {
                            SelectionContainer { Rich(block.html,home,bg.then(style),body=true) }
                        }
                    }
                }
            }
            if(target!=null) item("original") {
                if(page.body.isBlank() && isArticleLink(page.link))
                    Text("这里只收到摘要。打开原文后，可在顶部选择阅读模式。",fontSize=13.sp,lineHeight=20.sp,color=Muted)
                OutlinedButton(onClick=::original,modifier=Modifier.fillMaxWidth().padding(top=8.dp)) {
                    Text(if(page.kind=="文章") "阅读原文" else "查看完整问答")
                }
            }
        }
    }
    if(translate) TranslationPanel(plain(page.title+"<br>"+page.body.ifBlank {page.text})) {translate=false}
    gallery?.let {Gallery(it) {gallery=null}}
}

@Composable private fun ArticlePicture(url:String,label:String,site:MotionSite,open:()->Unit) {
    AsyncImage(url,label,Modifier.fillMaxWidth().heightIn(min=68.dp,max=620.dp).track(site).background(Tile)
        .clickable(onClick=open),contentScale=ContentScale.FillWidth)
}
