package dev.sharerr

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private data class Suggestion(val label:String,val detail:String="",val avatar:String="")

@Composable internal fun PublishPicker(
    home:HomeModel,model:PublishModel,store:PublishStore,topics:Boolean,back:()->Unit,choose:(String)->Unit
) {
    val api=remember { home.editorSearch() }
    DisposableEffect(api) { onDispose { if(home.live) api?.close() } }
    val focus=remember { FocusRequester() }
    var following by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val follows=remember { if(topics || (api !is LibraryApi && home.collections==null)) null else lazy {
        LibraryModel(LibraryQuery(Shelf.FOLLOWS,model.account.uid),model.account,home.history,
            api as? LibraryApi ?: home.collections,scope,home.flags)
    } }
    val followPage=if(following) follows?.value else null
    DisposableEffect(follows) { onDispose { if(follows?.isInitialized()==true) follows.value.close() } }
    val history=if(topics) "topics" else "mentions"
    val recent=remember { store.recent(history).map { Suggestion(it) } }
    val contacts=remember {
        buildList {
            model.draft?.target?.let { add(Suggestion(it.name,it.source,it.avatar)) }
            val list=listOfNotNull(model.post)+home.timeline.posts
            list.flatMap { listOfNotNull(it,it.repost) }.forEach {
                if(it.author.isNotBlank()) add(Suggestion(it.author,avatar=it.avatar))
            }
            (home.detail?.comments?.entries.orEmpty()+home.detail?.floor?.entries.orEmpty()).forEach {
                add(Suggestion(it.name,avatar=it.avatar))
            }
        }.distinctBy { it.label }
    }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var remote by remember { mutableStateOf<List<Suggestion>>(emptyList()) }
    val term=searchTerm(query.trim().trim(if(topics) '#' else '@'))
    val keyboard=LocalSoftwareKeyboardController.current
    fun pick(name:String) {
        val clean=name.trim().trim(if(topics) '#' else '@').trim()
        if(clean.isEmpty()) return
        store.record(history,clean)
        keyboard?.hide()
        choose(if(topics) "#$clean#" else "@$clean ")
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(term,generation,following) {
        failed=false
        remote=emptyList()
        loading=!following && api!=null && (topics || term.isNotEmpty())
        if(!loading || api==null) return@LaunchedEffect
        try {
            delay(260)
            remote=when {
                term.isEmpty() -> api.hot(model.account).flatMap { it.words }.map {
                    Suggestion(it.word.trim('#'),it.heat)
                }
                topics -> api.results(model.account,SearchRequest(term,SearchKind.TOPICS)).rows
                    .filterIsInstance<FoundTopic>().map { Suggestion(it.title.trim('#'),it.detail) }
                else -> api.results(model.account,SearchRequest(term,SearchKind.USERS)).rows
                    .filterIsInstance<FoundUser>().map { Suggestion(it.name,it.bio,it.avatar) }
            }
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { failed=true }
        finally { loading=false }
    }
    BackHandler(onBack=back)
    val local=if(topics) emptyList() else contacts.filter { it.label.contains(term,true) }
    val hits=followPage?.rows?.filterIsInstance<FoundUser>()?.filter { it.name.contains(term,true) || it.id.contains(term) }?.map {Suggestion(it.name,it.bio,it.avatar)} ?: (remote+local).filter { it.label.isNotBlank() }.distinctBy { it.label }
    var multiple by remember { mutableStateOf(false) }
    val chosen=remember { mutableStateListOf<String>() }
    fun select(name:String) {
        if(!multiple) pick(name)
        else if(!chosen.remove(name)) chosen.add(name)
    }
    val hint=if(topics) "话题、电影、书、歌曲、地点、股票" else "选择用户"
    Column(Modifier.fillMaxSize().background(CardBg).imePadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).background(Toolbar),verticalAlignment=Alignment.CenterVertically) {
            ToolIcon(Icons.AutoMirrored.Filled.ArrowBack,"返回",back)
            BasicTextField(query,{query=it.take(120)},Modifier.weight(1f).focusRequester(focus),
                singleLine=true,textStyle=TextStyle(color=BarText,fontSize=17.sp),cursorBrush=SolidColor(BarText),
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={
                    if(topics && term.isNotBlank()) pick(term) else { keyboard?.hide();generation++ }
                }),decorationBox={ input ->
                    Box { if(query.isEmpty()) Text(hint,color=BarText.copy(alpha=.62f),fontSize=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        input() }
                })
            if(query.isNotEmpty()) ToolIcon(Icons.Default.Close,"清空") { query="" }
            if(!topics) TextButton(onClick={
                if(multiple && chosen.isNotEmpty()) {
                    chosen.forEach { store.record(history,it) }
                    keyboard?.hide()
                    choose(chosen.joinToString(" ",postfix=" ") { "@$it" })
                } else multiple=!multiple
            }) {
                Text(if(!multiple) "多选" else if(chosen.isEmpty()) "取消" else "完成 (${chosen.size})",color=BarText)
            }
        }
        if(follows!=null) Row(Modifier.fillMaxWidth().height(42.dp)) {
            listOf("最近和搜索","我的关注").forEachIndexed { i,label ->
                TextButton(modifier=Modifier.weight(1f),onClick={ following=i==1;keyboard?.hide() }) {
                    Text(label,color=if(following==(i==1)) Aqua else Muted)
                }
            }
        }
        if(loading || followPage?.loading==true) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp),color=Accent)
        LazyColumn(Modifier.weight(1f)) {
            if(!following && term.isEmpty() && recent.isNotEmpty()) {
                item { PickerHeading(if(topics) "最近使用的话题" else "最近联系人") }
                items(recent.take(8)) { row -> PickerRow(row,topics,if(multiple) row.label in chosen else null) { select(row.label) } }
            }
            if(!following && term.isNotEmpty()) {
                item { PickerRow(Suggestion(term,if(topics) "插入话题" else "按昵称插入"),topics,
                    if(multiple) term in chosen else null) { select(term) } }
            }
            if(!following && hits.isNotEmpty()) item {
                PickerHeading(if(term.isNotEmpty()) "搜索结果" else if(topics) "热门话题" else "时间线与评论中的用户")
            }
            items(hits) { row -> PickerRow(row,topics,if(multiple) row.label in chosen else null) { select(row.label) } }
            if(followPage!=null && !followPage.loading) item {
                when {
                    followPage.error!=null -> TextButton(onClick={followPage.fetch()}) {Text("加载失败，点击重试")}
                    followPage.more -> TextButton(onClick={followPage.fetch()},modifier=Modifier.fillMaxWidth()) {Text("加载更多关注")}
                    hits.isEmpty() -> Text("没有匹配的关注",Modifier.padding(16.dp),color=Muted)
                }
            }
            if(failed) item {
                TextButton(onClick={generation++},modifier=Modifier.fillMaxWidth()) { Text("加载失败，点击重试") }
            }
        }
    }
}

@Composable private fun PickerHeading(label:String) {
    Text(label,Modifier.fillMaxWidth().background(Back).padding(horizontal=16.dp,vertical=8.dp),fontSize=13.sp,color=Muted)
}
@Composable private fun PickerRow(row:Suggestion,topic:Boolean,checked:Boolean?,pick:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick=pick).heightIn(min=56.dp).padding(horizontal=16.dp,vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically) {
        if(topic) Icon(Icons.Default.Tag,null,Modifier.size(30.dp),tint=Aqua)
        else Avatar(row.avatar,row.label,Modifier.size(36.dp))
        Column(Modifier.weight(1f).padding(start=12.dp)) {
            Text(if(topic) "#${row.label}#" else row.label,color=Strong,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(row.detail.isNotBlank()) Text(plain(row.detail),color=Muted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        if(checked!=null) Checkbox(checked,null)
    }
    HorizontalDivider(Modifier.padding(start=64.dp),color=Back)
}
