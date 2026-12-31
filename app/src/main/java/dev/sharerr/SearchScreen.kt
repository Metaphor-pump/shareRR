@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.sharerr

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

internal val LocalSearchHighlight=compositionLocalOf { "" }

@Composable internal fun SearchScreen(home: HomeModel,model: SearchModel,asTab:Boolean=false) {
    val keyboard=LocalSoftwareKeyboardController.current
    var gallery by remember { mutableStateOf<Preview?>(null) }
    val exit=LocalExit.current
    fun back() {
        keyboard?.hide()
        if(!model.back()) exit()
    }
    @Composable fun results(backAction:()->Unit) {
        Column(Modifier.fillMaxSize().background(Back)) {
            SearchHeader(model,backAction)
            key(model.searchId,model.channels) { SearchResults(home,model) { gallery=it } }
        }
    }
    val editing=model.mode==SearchMode.EDIT
    BackHandler(enabled=LocalForeground.current && editing && !model.atRoot,onBack=::back)
    val background=if(editing) Modifier else Modifier.clearAndSetSemantics {}
    Box(Modifier.fillMaxSize()) {
        if(!model.directResults) Column(Modifier.fillMaxSize().then(background)) {
            SearchHeader(model,::back,asTab)
            SearchLanding(home,model,editing)
        }
        if(model.mode==SearchMode.RANKING || model.rankingBehind) {
            val selected=model.mode==SearchMode.RANKING
            PageMotion(model.hotLists,enabled=selected,back=::back) {
                val input=if(selected) Modifier else Modifier.clearAndSetSemantics {}
                Box(Modifier.fillMaxSize().background(Back).then(input)) { Ranking(home,model,LocalExit.current) }
            }
        }
        if(model.mode==SearchMode.RESULTS) {
            if(model.directResults) results(exit)
            else PageMotion(model.currentPageKey,back=::back) { results(LocalExit.current) }
        }
    }
    gallery?.let { Gallery(it) { gallery=null } }
}

@Composable private fun SearchHeader(m: SearchModel,back: ()->Unit,asTab:Boolean=false) {
    val active=m.mode==SearchMode.EDIT
    val focus=remember { FocusRequester() }
    val keyboard=LocalSoftwareKeyboardController.current
    var field by remember { mutableStateOf(TextFieldValue(m.input,TextRange(m.input.length))) }
    LaunchedEffect(m.input) {
        if(field.text!=m.input) field=TextFieldValue(m.input,TextRange(m.input.length))
    }
    fun send() {
        if(m.input.isNotBlank()) {
            keyboard?.hide()
            m.submit()
        }
    }
    val foreground=LocalForeground.current
    val manager=LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    // The landing tab should settle at full height, including on a swipe.
    // Opening the field or tapping Search again is an explicit request to type.
    LaunchedEffect(active,foreground,m.focusRequested) {
        if(active && foreground) {
            if(!asTab || m.focusRequested) {
                focus.requestFocus()
                keyboard?.show()
                m.focusRequested=false
            }
        } else if(focused) {
            manager.clearFocus()
            keyboard?.hide()
        }
    }
    val palette=LocalPalette.current
    val fieldColor=when {
        !palette.night || palette.black -> CardBg
        palette.blue -> androidx.compose.ui.graphics.lerp(Toolbar,Color.Black,.27f)
        else -> Color(0xff181818)
    }
    val hintColor=if(palette.night) Color(0xff888888) else Muted
    Box(Modifier.fillMaxWidth().height(56.dp).background(Toolbar).padding(start=8.dp,end=8.dp,top=4.dp,bottom=8.dp)) {
        Row(Modifier.fillMaxSize().clip(RoundedCornerShape(2.dp))
            .background(fieldColor),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=back,modifier=Modifier.size(44.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回",Modifier.size(22.dp),tint=hintColor)
            }
            if(active) {
                BasicTextField(field,{ next ->
                    if(next.text.length<=120) {
                        field=next
                        if(next.text!=m.input) m.type(next.text)
                    }
                },Modifier.weight(1f).focusRequester(focus).onFocusChanged { focused=it.isFocused },singleLine=true,
                    textStyle=TextStyle(color=Strong,fontSize=15.sp),cursorBrush=SolidColor(Aqua),
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                    keyboardActions=KeyboardActions(onSearch={send()}),
                    decorationBox={inner->
                        Box(Modifier.height(44.dp).fillMaxWidth(),contentAlignment=Alignment.CenterStart) {
                            if(field.text.isEmpty()) Text("搜索用户和微博",fontSize=15.sp,color=hintColor)
                            inner()
                        }
                    })
            } else Box(Modifier.weight(1f).fillMaxHeight().clickable { m.edit() },contentAlignment=Alignment.CenterStart) {
                Text(m.keyword,fontSize=15.sp,color=Strong,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if(m.input.isNotEmpty()) IconButton(onClick={
                if(!active) m.edit()
                m.type("")
                if(active) { focus.requestFocus();keyboard?.show() }
            },modifier=Modifier.size(39.dp)) { Icon(Icons.Default.Close,"清空输入",Modifier.size(20.dp),tint=hintColor) }
            if(active && m.input.isNotBlank()) IconButton(onClick=::send,modifier=Modifier.size(42.dp)) {
                Icon(Icons.Default.Search,"提交搜索",tint=Aqua)
            }
        }
    }
}

@Composable private fun shownBoards(m: SearchModel): List<HotBoard> {
    val visibility=LocalVisibility.current
    val prefs=LocalPrefs.current
    return remember(m.boards,visibility,prefs) {
        if(!prefs[Option.FILTER] || !prefs[Option.FILTER_HOT_SEARCH]) m.boards
        else m.boards.map { board ->
            board.copy(words=board.words.filterNot { word ->
                visibility.rules.any { it.kind==Kind.WORD && it.matches("","",word.word,"") }
            })
        }
    }
}

@Composable private fun SearchLanding(home: HomeModel,m: SearchModel,editing:Boolean) {
    val prefs=LocalPrefs.current
    val history=m.history
    val term=if(editing) searchTerm(m.input) else ""
    val words=shownBoards(m).firstOrNull()?.words.orEmpty().take(8)
    val keyboard=LocalSoftwareKeyboardController.current
    var clear by remember { mutableStateOf(false) }
    val list=rememberLazyListState()
    LaunchedEffect(term) { list.scrollToItem(0) }
    LaunchedEffect(list.isScrollInProgress) { if(list.isScrollInProgress) keyboard?.hide() }
    LazyColumn(Modifier.fillMaxSize(),state=list) {
        if(term.isEmpty()) {
            val entries=if(m.expanded) history else history.take(2)
            itemsIndexed(entries,key={_,s->"history-$s"}) { index,word ->
                Row(Modifier.fillMaxWidth().height(56.dp).clickable { m.submit(word) },
                    verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(56.dp),contentAlignment=Alignment.Center) {
                        Icon(Icons.Default.History,null,Modifier.size(23.dp),tint=Muted)
                    }
                    Text(word,Modifier.weight(1f),fontSize=15.sp,color=Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                    IconButton(onClick={m.remove(word)},modifier=Modifier.size(56.dp)) {
                        Icon(Icons.Default.Close,"删除第 ${index+1} 条搜索记录",Modifier.size(22.dp),tint=Strong)
                    }
                }
            }
            if(history.isNotEmpty()) item("expand") {
                val expand=history.size>2 && !m.expanded
                Box(Modifier.fillMaxWidth().height(46.dp).clickable { if(expand) m.expanded=true else clear=true },
                    contentAlignment=Alignment.Center) {
                    Text(if(expand) "展开全部搜索历史" else "清除全部搜索历史",fontSize=14.sp,color=Ink)
                }
            }
            if(!prefs[Option.HIDE_HOT_SEARCH]) {
                item("hot") {
                    if(history.isNotEmpty()) HorizontalDivider(color=Tile,thickness=8.dp)
                    Row(Modifier.fillMaxWidth().height(52.dp).clickable { keyboard?.hide();m.showRanking() }
                        .padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("热门搜索",Modifier.weight(1f),color=Ink,fontSize=15.sp)
                        Text("实时热搜",color=Muted,fontSize=13.sp)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,tint=Muted,modifier=Modifier.size(19.dp))
                    }
                    if(m.hotLoading && words.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Accent)
                    if(m.hotError!=null) HotFailure(home,m)
                }
                items(words.chunked(2)) { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp)) {
                        row.forEach { word ->
                            Row(Modifier.weight(1f).height(47.dp).clickable { m.submit(word.word) }
                                .padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
                                RankNumber(word)
                                Text(word.word,Modifier.weight(1f),fontSize=14.sp,color=Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        }
                        if(row.size==1) Spacer(Modifier.weight(1f))
                    }
                }
                if(!m.hotLoading && m.hotError==null && words.isEmpty())
                    item { CenterText("暂无匹配的热搜") }
            }
        } else {
            item("search") {
                QueryRow(term,"搜索微博") { m.submit(term) }
                QueryRow(term,"搜索用户") { m.submit(term,SearchKind.USERS) }
                if(m.suggesting) LinearProgressIndicator(Modifier.fillMaxWidth().height(1.dp),color=Accent)
            }
            items(m.hints.users,key={it.key}) { person -> UserResult(home,person,true) }
            val matching=history.filter { it.contains(term,true) && it!=term }
            items((matching+m.hints.words).distinct().filterNot { it==term },key={"s-$it"}) { hint ->
                Row(Modifier.fillMaxWidth().height(51.dp).clickable { m.submit(hint) },verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(51.dp),contentAlignment=Alignment.Center) {
                        Icon(if(hint in matching) Icons.Default.History else Icons.Default.Search,null,Modifier.size(20.dp),tint=Muted)
                    }
                    Text(hint,Modifier.weight(1f),fontSize=14.sp,color=Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                    IconButton(onClick={m.type(hint)}) { Icon(Icons.Default.NorthWest,"填入搜索框",tint=Muted,modifier=Modifier.size(17.dp)) }
                }
            }
            if(m.hintError) item { CenterText("联想暂不可用，仍可直接搜索") }
        }
    }
    if(clear) AlertDialog(onDismissRequest={clear=false},title={Text("清除全部搜索历史")},
        text={Text("清除当前账号在 ShareRR 中的全部搜索记录？")},
        dismissButton={TextButton(onClick={clear=false}) { Text("取消") }},
        confirmButton={TextButton(onClick={m.clearHistory();clear=false}) { Text("清除") }})
}

@Composable private fun QueryRow(term: String,title: String,click: ()->Unit) {
    Row(Modifier.fillMaxWidth().height(54.dp).clickable(onClick=click).padding(horizontal=16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(if(title=="搜索用户") Icons.Default.PersonOutline else Icons.Default.Search,null,Modifier.size(22.dp),tint=Aqua)
        Text(title,Modifier.padding(horizontal=12.dp),fontSize=14.sp,color=Ink)
        Text("“$term”",color=Aqua,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
@Composable private fun RankNumber(word: HotWord) {
    val image=word.rankImage
    var failed by remember(image) { mutableStateOf(false) }
    Box(Modifier.padding(end=12.dp).size(24.dp),contentAlignment=Alignment.Center) {
        if(image.isNotBlank() && !failed) {
            AsyncImage(model=image,contentDescription=if(word.pinned) "置顶" else "第${word.rank}名",
                modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Fit,onError={ failed=true })
        } else if(word.pinned) Icon(Icons.Default.ArrowUpward,"置顶",Modifier.size(18.dp),tint=Color(0xffee664e))
        else Text(word.rank.toString(),color=when(word.rank) {
            1->Color(0xffed574d)
            2->Color(0xfff08347)
            3->Color(0xffe7a332)
            else->Muted
        },fontSize=13.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.Medium)
    }
}
@Composable private fun CenterText(value: String) {
    Box(Modifier.fillMaxWidth().padding(18.dp),contentAlignment=Alignment.Center) {
        Text(value,color=Muted,fontSize=14.sp)
    }
}
@Composable private fun HotFailure(home: HomeModel,m: SearchModel) {
    Row(Modifier.fillMaxWidth().padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(if(m.boards.isEmpty()) "热搜加载失败" else "更新失败，显示上次热搜",Modifier.weight(1f),fontSize=13.sp,color=Muted)
        TextButton(onClick={m.refreshHot()}) { Text("重试") }
        TextButton(onClick={home.open(hotWeb(),"实时热搜")}) { Text("网页版") }
    }
}

@Composable private fun Ranking(home: HomeModel,m: SearchModel,back: ()->Unit) {
    val boards=shownBoards(m)
    val board=boards.getOrNull(m.ranking)
    Column(Modifier.fillMaxSize()) {
        TitleBar("实时热搜",back) { ToolIcon(Icons.Default.Refresh,"刷新热搜") {m.refreshHot()} }
        if(boards.size>1) Row(Modifier.fillMaxWidth().height(44.dp).background(Toolbar)) {
            boards.forEachIndexed { i,b ->
                Box(Modifier.weight(1f).fillMaxHeight().clickable { m.ranking=i },contentAlignment=Alignment.Center) {
                    Text(if(b.rising) "上升热点" else "热搜榜",fontSize=14.sp,
                        color=if(m.ranking==i) BarText else BarText.copy(.65f))
                    if(m.ranking==i) Box(Modifier.align(Alignment.BottomCenter).width(68.dp).height(2.dp)
                        .background(if(LocalPalette.current.night) Accent else BarText))
                }
            }
        }
        if(m.hotError!=null) HotFailure(home,m)
        PullToRefreshBox(m.hotLoading,{m.refreshHot()},Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Divide in whole pixels so the fourteenth divider stays inside the viewport.
                val rowHeight=with(LocalDensity.current) {
                    (constraints.maxHeight / 14).toDp().coerceIn(44.dp,48.dp)
                }
                LazyColumn(Modifier.fillMaxSize(),state=m.hotLists[m.ranking]) {
                    val rows=board?.words.orEmpty()
                    if(rows.isEmpty() && !m.hotLoading && m.hotError==null) item { CenterText("暂无匹配的热搜") }
                    items(rows,key={it.word}) { word ->
                        Box(Modifier.fillMaxWidth().background(CardBg).clickable { m.submit(word.word) }) {
                            Row(Modifier.fillMaxWidth().heightIn(min=rowHeight).padding(horizontal=16.dp,vertical=2.dp),
                                verticalAlignment=Alignment.CenterVertically) {
                                RankNumber(word)
                                Text(word.word,Modifier.weight(1f),fontSize=14.sp,lineHeight=19.sp,color=Ink)
                                Text(word.heat,Modifier.padding(start=10.dp),color=Muted,fontSize=12.sp)
                                if(word.icon.isNotBlank()) AsyncImage(model=word.icon,contentDescription=null,
                                    modifier=Modifier.padding(start=8.dp).sizeIn(maxWidth=24.dp,maxHeight=24.dp),
                                    contentScale=ContentScale.Fit)
                            }
                            HorizontalDivider(Modifier.align(Alignment.BottomStart).padding(start=52.dp),color=Tile)
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun UserResult(home: HomeModel,user: FoundUser,compact: Boolean=false,followActions:Boolean=false) {
    val site=remember { MotionSite() }
    val keyboard=LocalSoftwareKeyboardController.current
    Row(Modifier.fillMaxWidth().background(if(compact) Back else CardBg)
        .clickable {
            keyboard?.hide()
            home.showPerson(user.id,user.name,user.avatar,site.frame())
        }.padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Avatar(user.avatar,user.name,Modifier.size(if(compact) 38.dp else 48.dp).track(site),user.id)
        Column(Modifier.weight(1f).padding(start=12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(user.name,Modifier.weight(1f,false),fontSize=16.sp,color=Strong,maxLines=1,overflow=TextOverflow.Ellipsis)
                IdentityBadges(user.identity)
            }
            if(user.bio.isNotBlank() && !compact) Text(plain(user.bio),fontSize=14.sp,color=Ink,maxLines=2,
                overflow=TextOverflow.Ellipsis,lineHeight=19.sp,modifier=Modifier.padding(top=4.dp))
            if(user.followers.isNotBlank()) Text("粉丝 ${shortCount(user.followers)}",fontSize=12.sp,color=Muted)
        }
        if(followActions) {
            val groupSite=remember {MotionSite()}
            val person=Person(user.id,user.name,user.avatar,following=true)
            val busy="${home.user?.uid}:follow-${user.id}" in home.operations
            var ask by remember(user.id) { mutableStateOf(false) }
            if(ask) ConfirmAction("取消关注","确认不再关注 @${user.name}？",{ask=false}) {
                home.follow(person)
            }
            Column(horizontalAlignment=Alignment.CenterHorizontally) {
                TextButton(enabled=!busy,modifier=Modifier.track(groupSite),onClick={
                    keyboard?.hide()
                    home.manageGroups(person,groupSite.frame())
                }) {Text("设置分组",fontSize=14.sp)}
                TextButton(enabled=!busy,onClick={
                    keyboard?.hide()
                    ask=true
                },colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error)) {
                    Text("取消关注",fontSize=14.sp)
                }
            }
        } else if(user.following) Text("已关注",color=Muted,fontSize=13.sp,modifier=Modifier.padding(start=8.dp))
    }
    HorizontalDivider(Modifier.padding(start=if(compact) 66.dp else 76.dp),color=Tile)
}
