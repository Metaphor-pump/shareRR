@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable internal fun SearchResults(home: HomeModel,m: SearchModel,preview: (Preview)->Unit) {
    val channels=m.channels
    val pager=rememberPagerState(channels.indexOf(m.selected)) { channels.size }
    val tabs=rememberLazyListState()
    val scope=rememberCoroutineScope()
    val list=m.current
    var editing by remember(list) { mutableStateOf(false) }
    val night=LocalPalette.current.night
    val selectedColor=if(night) Color(0xfffafafa) else BarText
    val inactiveColor=if(night) Color(0xff777777) else BarText.copy(.64f)
    LaunchedEffect(pager.settledPage) {
        val index=pager.settledPage
        m.select(channels[index])
        tabs.animateScrollToItem((index-2).coerceAtLeast(0))
    }
    Row(Modifier.fillMaxWidth().height(48.dp).background(Toolbar),verticalAlignment=Alignment.CenterVertically) {
        LazyRow(state=tabs,modifier=Modifier.weight(1f).fillMaxHeight()) {
            itemsIndexed(channels,key={_,s->s.name}) { i,kind ->
                val active=pager.currentPage==i
                Box(Modifier.fillMaxHeight().width(72.dp).clickable {
                    if(pager.settledPage==i) list.list.requestScrollToItem(0)
                    else scope.launch { pager.animateScrollToPage(i) }
                },contentAlignment=Alignment.Center) {
                    Text(kind.label,color=if(active) selectedColor else inactiveColor,fontSize=14.sp)
                    if(active) Box(Modifier.align(Alignment.BottomCenter).height(2.dp).fillMaxWidth().background(selectedColor))
                }
            }
        }
        if(m.selected!=SearchKind.TOPICS) IconButton(onClick={editing=true},modifier=Modifier.size(44.dp)) {
            Icon(Icons.Default.Tune,"筛选结果",tint=if(list.filter==SearchFilter()) BarText else if(night) Accent else BarText)
        }
    }
    HorizontalPager(pager,Modifier.fillMaxSize(),verticalAlignment=Alignment.Top) { index ->
        val page=m.lists.getValue(channels[index])
        ResultsPage(home,m,page,preview)
    }
    if(editing) FilterSheet(list.kind,list.filter,onClose={editing=false}) {
        list.filter=it
        list.list.requestScrollToItem(0)
        editing=false
    }
}

@Composable private fun ResultsPage(home: HomeModel,m: SearchModel,page: SearchList,preview: (Preview)->Unit) {
    val prefs=LocalPrefs.current
    val visibility=LocalVisibility.current
    val filter=page.filter
    val rows=remember(page.rows,filter,visibility) { filter.apply(page.rows,visibility) }
    val scroll=page.list
    val active=LocalForeground.current && home.current===m && page.kind==m.selected
    val near by remember(scroll) { derivedStateOf {
        val info=scroll.layoutInfo
        scroll.canScrollBackward && (info.visibleItemsInfo.lastOrNull()?.index ?: -1)>=info.totalItemsCount-3
    } }
    LaunchedEffect(active,near,rows.size,page.loading,prefs[Option.PRELOAD]) {
        if(active && prefs[Option.PRELOAD] && near && !page.loading && page.error==null && page.next!=null &&
            page.loaded && rows.isNotEmpty()) m.load(true)
    }
    val inset=if(prefs[Option.CARDS]) 12.dp else 0.dp
    Column(Modifier.fillMaxSize()) {
        if(page.facets.isNotEmpty()) LazyRow(Modifier.fillMaxWidth().background(Tile)) {
            items(listOf<SearchFacet?>(null)+page.facets) { facet ->
                TextButton(enabled=active && !page.loading,onClick={m.refine(facet)}) {
                    Text(facet?.label ?: "全部",color=if(page.facet==facet) Aqua else Ink,fontSize=13.sp)
                }
            }
        }
        if(filter!=SearchFilter()) {
            val labels=listOfNotNull(
                filter.content.takeUnless { it==ContentChoice.ANY }?.label,
                filter.age.takeUnless { it==SearchAge.ANY }?.label,
                filter.accounts.takeUnless { it==AccountChoice.ANY }?.label,
                if(filter.followedOnly) "已关注" else null,
                filter.order.takeUnless { it==SearchOrder.DEFAULT }?.label
            )
            Row(Modifier.fillMaxWidth().background(Tile).padding(start=14.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(labels.joinToString(" · "),Modifier.weight(1f),fontSize=13.sp,color=Aqua,maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton(onClick={page.filter=SearchFilter();scroll.requestScrollToItem(0)}) { Text("清除筛选") }
            }
        }
        PullToRefreshBox(page.loading && page.loaded && !page.retryOlder,{if(active) m.load()},Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(),state=scroll,contentPadding=PaddingValues(bottom=16.dp)) {
                itemsIndexed(rows,key={_,row -> row.key},contentType={ _,row -> row::class }) { index,row ->
                    when(row) {
                        is FoundUser -> UserResult(home,row)
                        is FoundPost -> Column(Modifier.padding(start=inset,end=inset,top=inset)) {
                            if(rows.getOrNull(index-1) is FoundPost) PostSeparator()
                            CompositionLocalProvider(LocalSearchHighlight provides m.keyword.trim('#')) {
                                TimelineCard(home,row.post,preview)
                            }
                        }
                        is FoundTopic -> TopicRow(row) { home.library(Shelf.TOPIC,title=row.title,container=row.container) }
                    }
                }
                item("footer") {
                    Column(Modifier.fillMaxWidth().padding(top=23.dp,bottom=18.dp,start=15.dp,end=15.dp),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        val issue=page.error
                        when {
                            page.loading -> CircularProgressIndicator(Modifier.size(24.dp),color=Accent,strokeWidth=2.dp)
                            issue!=null -> {
                                Text(issue.message ?: "加载失败",color=Muted,fontSize=14.sp)
                                Row {
                                    TextButton(onClick={m.load(page.retryOlder)}) { Text("重试") }
                                    if(issue.kind==RemoteIssue.Kind.EXPIRED) TextButton(onClick=home::login) { Text("登录") }
                                    TextButton(onClick={home.open(SearchRequest(m.keyword,page.kind).web(),"搜索")}) { Text("网页版") }
                                }
                            }
                            page.loaded -> {
                                if(rows.isEmpty()) Text(if(page.rows.isEmpty()) "没有找到相关结果" else "已加载的结果中没有符合条件的内容",
                                    fontSize=14.sp,color=Muted)
                                if(page.next!=null) TextButton(onClick={m.load(true)}) { Text("加载更多") }
                                else if(rows.isNotEmpty()) Text("没有更多了",fontSize=13.sp,color=Muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun TopicRow(topic: FoundTopic,click: ()->Unit) {
    Row(Modifier.fillMaxWidth().background(CardBg).clickable(onClick=click).padding(13.dp),
        verticalAlignment=Alignment.CenterVertically) {
        if(topic.image.isNotBlank()) AsyncImage(topic.image,null,Modifier.size(64.dp)
            .clip(RoundedCornerShape(3.dp)),contentScale=ContentScale.Crop)
        Column(Modifier.weight(1f).padding(start=10.dp)) {
            Text(topic.title,fontSize=15.sp,color=Aqua,maxLines=1,overflow=TextOverflow.Ellipsis)
            for(value in listOf(topic.detail,topic.summary)) if(value.isNotBlank())
                Text(plain(value),fontSize=13.sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(color=Tile)
}

@Composable private fun FilterSheet(kind: SearchKind,initial: SearchFilter,onClose: ()->Unit,apply: (SearchFilter)->Unit) {
    var value by remember { mutableStateOf(initial) }
    ModalBottomSheet(onDismissRequest=onClose,containerColor=CardBg,
        sheetState=rememberBottomSheetState(SheetValue.Hidden,setOf(SheetValue.Hidden,SheetValue.Expanded))) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=18.dp)) {
            Text("筛选结果",fontSize=19.sp,color=Strong)
            Text("仅筛选和排序当前频道已加载的结果",color=Muted,fontSize=13.sp,modifier=Modifier.padding(top=5.dp))
            if(kind!=SearchKind.USERS) {
                Choices("微博类型",ContentChoice.entries,value.content,{it.label}) {value=value.copy(content=it)}
                Choices("发布时间",SearchAge.entries,value.age,{it.label}) {value=value.copy(age=it)}
                Choices("排序方式",SearchOrder.entries,value.order,{it.label}) {value=value.copy(order=it)}
            }
            Choices("认证状态",AccountChoice.entries,value.accounts,{it.label}) {value=value.copy(accounts=it)}
            if(kind==SearchKind.USERS) Row(Modifier.fillMaxWidth().clickable {
                value=value.copy(followedOnly=!value.followedOnly)
            },verticalAlignment=Alignment.CenterVertically) {
                Text("仅看我关注的人",Modifier.weight(1f),fontSize=15.sp,color=Ink)
                Switch(value.followedOnly,null,colors=preferenceSwitch())
            }
            Row(Modifier.fillMaxWidth().padding(top=12.dp,bottom=18.dp),verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={value=SearchFilter()}) { Text("重置") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick=onClose) { Text("取消") }
                Button(onClick={apply(value)},colors=ButtonDefaults.buttonColors(containerColor=Accent,contentColor=Color.White)) {
                    Text("确定")
                }
            }
        }
    }
}

@Composable private fun <T> Choices(title: String,values: List<T>,selected: T,label:(T)->String,choose:(T)->Unit) {
    Text(title,Modifier.padding(top=14.dp,bottom=6.dp),color=Muted,fontSize=14.sp)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        values.forEach { item ->
            val chosen=item==selected
            Box(Modifier.clip(RoundedCornerShape(5.dp)).background(if(chosen) Accent.copy(.2f) else Back)
                .clickable { choose(item) }.padding(horizontal=12.dp,vertical=9.dp)) {
                Text(label(item),color=if(chosen) Aqua else Ink,fontSize=14.sp)
            }
        }
    }
}
