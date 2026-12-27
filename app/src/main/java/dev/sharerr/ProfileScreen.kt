package dev.sharerr

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

internal fun shortCount(value: String): String {
    val n=value.toLongOrNull() ?: return value.ifEmpty { "—" }
    return if (n>=10000) "${n/10000}" + (if (n%10000<1000) "" else ".${n%10000/1000}") + "万" else n.toString()
}

private val profileTabHeight=48.dp
private val coverTail=46.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ProfileScreen(home: HomeModel,model: ProfileModel,target: MotionSite,inHome:Boolean=false) {
    val p=model.person
    val prefs=LocalPrefs.current
    val visibility=LocalVisibility.current
    val header=model.header
    val scope=rememberCoroutineScope()
    val pager=rememberPagerState(model.tab.ordinal) { ProfileTab.entries.size }
    val tab=ProfileTab.entries[pager.settledPage]
    val list=model.lists.getValue(tab)
    LaunchedEffect(tab) { model.tab=tab }
    val inset=if(inHome) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bar=inset+56.dp
    val collapse=with(LocalDensity.current) { coverTail.toPx() }
    val pinned by remember(header,collapse) { derivedStateOf { header.value>=collapse } }
    val selected=model.panel(tab)
    val active=LocalForeground.current
    LaunchedEffect(tab,model.initialLoading,p.sections,active) {
        if(active && !model.initialLoading && tab!=ProfileTab.POSTS && tab!=ProfileTab.ABOUT &&
            selected?.source!=(p.sections[tab] ?: p.container)) model.loadPanel(tab)
    }
    var preview by remember { mutableStateOf<Preview?>(null) }
    var menu by remember { mutableStateOf(false) }
    var remark by remember { mutableStateOf(false) }
    if(remark) TextPrompt("编辑备注",allowEmpty=true,limit=16,close={remark=false}) { name ->
        home.applyChange("remark-"+p.uid,Submission("/friendships/remarkUpdate",mapOf("uid" to p.uid,"remark" to name))) {
            home.notify("备注已更新")
            model.fetch(true)
        }
    }
    var filter by remember { mutableStateOf(false) }
    val leave=LocalExit.current
    val coverSite=remember { MotionSite() }
    fun web() = home.open("u/${p.uid}","个人主页",WebSync.PROFILE)
    fun top() {
        list.requestScrollToItem(0)
        scope.launch { header.animateScrollTo(0,tween(220)) }
    }
    fun select(next: ProfileTab) {
        if (next==tab && !pager.isScrollInProgress) top()
        else scope.launch { pager.animateScrollToPage(next.ordinal,animationSpec=tween(270)) }
    }
    // Collapse the shared profile before scrolling a page. On the way down
    // verticalScroll receives only the delta left over after that page reaches the top.
    val collapseFirst=remember(header) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y>=0f || !header.canScrollForward) return Offset.Zero
                return Offset(0f,-header.dispatchRawDelta(-available.y))
            }
        }
    }
    val near by remember(list) { derivedStateOf {
        val info=list.layoutInfo
        list.canScrollBackward && info.totalItemsCount>2 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0)>=info.totalItemsCount-2
    } }
    LaunchedEffect(near,model.busy,tab,selected?.loading,active) {
        val available=if(selected!=null) !selected.loading && selected.more && selected.error==null else model.error==null && model.more && !model.busy
        if (active && prefs[Option.PRELOAD] && tab!=ProfileTab.ABOUT && near && available) model.loadPanel(tab)
    }
    Box(Modifier.fillMaxSize().background(Back)) {
        Box(Modifier.fillMaxWidth().height(bar+coverTail)
            .graphicsLayer { translationY=-header.value.toFloat() }
            .background(Color(0xff33555a))) {
            if (p.cover.isNotBlank()) AsyncImage(p.cover,null,Modifier.fillMaxSize().track(coverSite),contentScale=ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(.30f),Color.Transparent))))
        }
        PullToRefreshBox(isRefreshing=selected?.refreshing ?: model.refreshing,onRefresh={model.loadPanel(tab,true)},
            modifier=Modifier.fillMaxSize().padding(top=bar)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Once the header scrolls offscreen, exactly the tab bar and one page fit.
                val pageHeight=(maxHeight-profileTabHeight).coerceAtLeast(1.dp)
                Column(Modifier.fillMaxWidth().verticalScroll(header,overscrollEffect=null)) {
                    ProfileHeader(home,model,target,coverSite,::web) { preview=it }
                    if (model.initialLoading) {
                        CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(top=32.dp)
                            .size(26.dp),strokeWidth=3.dp,color=Accent)
                    } else {
                        ProfileTabs(pager,p.count,::select)
                        HorizontalPager(pager,Modifier.fillMaxWidth().height(pageHeight).nestedScroll(collapseFirst),
                            verticalAlignment=Alignment.Top) { index ->
                            val page=ProfileTab.entries[index]
                            val source=model.panel(page)?.rows ?: model.posts
                            val visible=remember(source,visibility) {source.filterNot { visibility.hide(it,true) }}
                            ProfileBody(home,model,page,visible,::web) { preview=it }
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(bar).background(if (pinned) Toolbar else Color.Transparent).padding(top=inset)) {
            CompositionLocalProvider(LocalPalette provides if(pinned) LocalPalette.current else Palette()) {
                Row(Modifier.fillMaxSize().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    ToolIcon(Icons.AutoMirrored.Filled.ArrowBack,"返回",leave)
                    Text(if(pinned)p.name else "",Modifier.weight(1f).padding(start=10.dp),color=BarText,
                        fontSize=19.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    val menuSite=remember { MotionSite() }
                    Box(Modifier.track(menuSite)) {
                        ToolIcon(Icons.Default.MoreVert,"主页选项"){menu=true}
                        DropdownMenu(menu,{menu=false}) {
                            DropdownMenuItem(text={Text("搜索微博")},onClick={menu=false;home.library(Shelf.USER_SEARCH,p.uid,"搜索 "+p.name+" 的微博")})
                            if(p.uid==model.account.uid) DropdownMenuItem(text={Text("编辑资料和头像（微博）")},onClick={menu=false;home.open("users/"+p.uid+"?set=1","编辑资料",WebSync.PROFILE,menuSite.frame())})
                            DropdownMenuItem(text={Text("微博个人页（桌面站）")},onClick={menu=false;home.openFeature("https://weibo.com/u/"+p.uid,"微博个人页",WebSync.PROFILE,menuSite.frame())})
                            if(p.uid!=model.account.uid && p.likesContainer.isNotBlank())
                                DropdownMenuItem(text={Text("赞过的微博")},onClick={menu=false;home.library(Shelf.LIKES,p.uid,"赞过的微博",p.likesContainer)})
                            if(p.uid==model.account.uid) DropdownMenuItem(text={Text("我的点赞")},onClick={menu=false;home.library(Shelf.LIKES)})
                            if(p.uid!=model.account.uid) DropdownMenuItem(text={Text(if(p.uid in home.flags.special) "取消特别关注（本机）" else "设为特别关注（本机）")},
                                onClick={menu=false;home.flags.toggle(p.uid)})
                            DropdownMenuItem(text={Text("刷新")},onClick={menu=false;model.fetch(true)})
                            DropdownMenuItem(text={Text("在微博网页版打开")},onClick={menu=false;web()})
                            if(p.uid!=model.account.uid) {
                                if(p.following) {
                                    DropdownMenuItem(text={Text("设置分组")},onClick={menu=false;home.manageGroups(p,menuSite.frame())})
                                    DropdownMenuItem(text={Text("编辑备注")},onClick={menu=false;remark=true})
                                }
                                DropdownMenuItem(text={Text("微博账号屏蔽设置")},onClick={menu=false;home.open("setting?tab=block","微博屏蔽设置",WebSync.PROFILE,menuSite.frame())})
                                val rule=home.settings.rules.find {it.kind==Kind.USER && it.value==p.uid}
                                DropdownMenuItem(text={Text(if(rule==null)"本地屏蔽该用户" else "取消本地屏蔽")},onClick={
                                    menu=false
                                    val rules=home.settings.rules
                                    home.settings.updateRules(if(rule==null) rules+Rule(Kind.USER,p.uid) else rules-rule)
                                })
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(!model.initialLoading && tab==ProfileTab.POSTS,
            modifier=Modifier.align(if(prefs[Option.FAB_LEFT])Alignment.BottomStart else Alignment.BottomEnd).padding(16.dp),
            enter=scaleIn(tween(170)),exit=scaleOut(tween(110))) {
            FloatingActionButton(onClick={filter=true},shape=CircleShape,containerColor=Accent,contentColor=Color.White) {
                Icon(Icons.Default.Tune,"筛选微博")
            }
            DropdownMenu(filter,{filter=false}) {
                Group.entries.filter { it!=Group.MUTUAL }.forEach { g ->
                    DropdownMenuItem(text={Text(g.title,color=if (model.group==g) Aqua else Ink)},
                        onClick={model.group=g;filter=false;top()})
                }
            }
        }
    }
    preview?.let { Gallery(it){preview=null} }
}

@Composable private fun ProfileHeader(home: HomeModel,model: ProfileModel,target: MotionSite,
    coverSite: MotionSite,web: ()->Unit,preview: (Preview)->Unit) {
    val p=model.person
    val progress=LocalProfileProgress.current
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.matchParentSize().padding(top=coverTail).background(CardBg))
        Box(Modifier.fillMaxWidth().height(coverTail)
            .clickable(enabled=p.cover.isNotBlank()) { preview(Preview(listOf(p.cover),0,frames=coverSite.single())) })
        Column(Modifier.fillMaxWidth()
            .padding(start=16.dp,end=16.dp,top=19.dp,bottom=12.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Bottom) {
                Avatar(p.face,p.name,Modifier.size(80.dp).track(target)
                    .graphicsLayer { alpha=if(progress<1f) 0f else 1f }.border(3.dp,CardBg,CircleShape)
                    .clickable(enabled=p.face.isNotBlank()){preview(Preview(listOf(p.face),0,frames=target.single(),round=true))},p.uid)
                Spacer(Modifier.weight(1f))
                if(!model.initialLoading && p.uid!=model.account.uid) {
                    IconButton(onClick={home.chat(ChatPeer(p.uid,p.name,p.face))},modifier=Modifier
                        .size(36.dp).background(Accent,CircleShape)) {
                        Icon(Icons.Default.MailOutline,"消息",tint=Color.White,modifier=Modifier.size(21.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    var ask by remember { mutableStateOf(false) }
                    if(ask) ConfirmAction(if(p.following)"取消关注" else "关注","确认"+(if(p.following)"不再关注" else "关注")+" @"+p.name+"？",{ask=false}) {
                        home.follow(p)
                    }
                    Row(Modifier.clip(CircleShape).background(Accent).clickable { if(model.loaded) ask=true else web() }.height(36.dp)
                        .padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(when { !model.loaded -> "主页"; p.following && p.mutual -> "相互关注"
                            p.following -> "已关注"; else -> "关注" },color=Color.White,fontSize=14.sp)
                        Icon(Icons.Default.ArrowDropDown,null,tint=Color.White)
                    }
                }
            }
            Row(Modifier.padding(top=13.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(p.name,Modifier.weight(1f,fill=false),color=Strong,fontSize=18.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                IdentityBadges(p.identity)
            }
            if (model.initialLoading) return@Column
            Row(Modifier.padding(top=9.dp),verticalAlignment=Alignment.CenterVertically) {
                Row(Modifier.clickable { home.library(Shelf.FOLLOWS,p.uid) }.padding(vertical=4.dp)) {
                    Text("关注 ",color=Muted,fontSize=14.sp)
                    Text(shortCount(p.followingCount),color=Strong,fontSize=14.sp)
                }
                Row(Modifier.clickable { home.library(Shelf.FANS,p.uid) }.padding(vertical=4.dp)) {
                    Text("  |  粉丝 ",color=Muted,fontSize=14.sp)
                    Text(shortCount(p.followers),color=Strong,fontSize=14.sp)
                }
            }
            if (p.bio.isNotBlank()) Text(plain(p.bio),color=Ink,fontSize=14.sp,lineHeight=20.sp,
                modifier=Modifier.padding(top=14.dp),maxLines=5,overflow=TextOverflow.Ellipsis)
            if (p.verified.isNotEmpty()) Text("微博认证  "+p.verified,modifier=Modifier.padding(top=12.dp)
                .background(Color(0xffffe8da),RoundedCornerShape(13.dp)).padding(horizontal=11.dp,vertical=5.dp),
                color=Color(0xffb35416),fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun ProfileTabs(pager: PagerState,count: String,select: (ProfileTab)->Unit) {
    val ink=Strong
    val tabs=ProfileTab.entries
    // Use the same weighted edges for text and underline. Interpolate both edges
    // because the count makes the posts tab wider than its neighbours.
    val edges=remember { tabs.runningFold(0f) { x,tab -> x+if(tab==ProfileTab.POSTS) 1.55f else 1f } }
    Row(Modifier.fillMaxWidth().height(profileTabHeight).background(CardBg).drawBehind {
        val position=(pager.currentPage+pager.currentPageOffsetFraction).coerceIn(0f,tabs.lastIndex.toFloat())
        val i=position.toInt()
        val fraction=position-i
        fun edge(n: Int): Float {
            val delta=edges.getOrElse(n+1) { edges[n] }-edges[n]
            return (edges[n]+fraction*delta)*size.width/edges.last()
        }
        val left=edge(i)
        val right=edge(i+1)
        val h=2.dp.toPx()
        drawRect(ink,Offset(if(layoutDirection==LayoutDirection.Ltr) left else size.width-right,size.height-h),
            Size(right-left,h))
    }) {
        tabs.forEachIndexed { index,section ->
            Box(Modifier.weight(edges[index+1]-edges[index]).fillMaxHeight().clickable { select(section) },
                contentAlignment=Alignment.Center) {
                Text(if(section==ProfileTab.POSTS && count.isNotBlank()) "微博(${shortCount(count)})" else section.label,
                    color=if (pager.currentPage==index) Strong else Ink,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable private fun ProfileBody(home: HomeModel,model: ProfileModel,tab: ProfileTab,visible: List<Post>,
    web: ()->Unit,preview: (Preview)->Unit) {
    val p=model.person
    val side=if (LocalPrefs.current[Option.CARDS]) 12.dp else 0.dp
    val panel=model.panel(tab)
    val dedicated=panel?.dedicated==true
    val busy=panel?.loading ?: model.busy
    val problem=if(panel==null) model.error else panel.error
    val pinned=model.pinned?.takeUnless { LocalVisibility.current.hide(it,true) }
    val rows=remember(visible,tab,model.group,dedicated,pinned) {
        when(tab) {
            ProfileTab.ABOUT, ProfileTab.ALBUM -> emptyList()
            ProfileTab.VIDEO -> visible.filter(Group.VIDEO::accepts)
            ProfileTab.POPULAR -> if(dedicated) visible else visible.sortedByDescending { it.likes.toLong()+it.comments+it.shares }
            ProfileTab.POSTS -> (listOfNotNull(pinned)+visible).distinctBy {it.id}.filter(model.group::accepts)
        }
    }
    val photos=remember(visible,tab,panel?.images) {
        if (tab!=ProfileTab.ALBUM) return@remember emptyList<Attachment>()
        (panel?.images.orEmpty()+visible.flatMap { listOfNotNull(it,it.repost) }.flatMap { it.media }.filterNot { it.video })
            .distinctBy { it.large }
    }
    val albumSites=remember(photos) { List(photos.size) { MotionSite() } }
    LazyColumn(state=model.lists.getValue(tab),modifier=Modifier.fillMaxSize()) {
        if (problem!=null) item("warn") {
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(problem,Modifier.weight(1f),color=Muted,fontSize=12.sp)
                TextButton(onClick={if(panel==null) model.retry() else model.loadPanel(tab)},enabled=!busy) { Text("重试") }
                TextButton(onClick=web) { Text("网页版") }
            }
        }
        if (tab==ProfileTab.ABOUT) item("about") {
            Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp)) {
                listOf("昵称" to p.name,"性别" to p.gender,"微博认证" to p.verified,"简介" to p.bio,
                    "微博数" to p.count,"微博 UID" to p.uid).forEach { (label,text) ->
                    if(text.isNotBlank()) {
                        Text(label,Modifier.padding(top=14.dp),color=Muted,fontSize=13.sp)
                        Text(plain(text),Modifier.padding(vertical=8.dp),color=Ink,fontSize=15.sp)
                    }
                }
                TextButton(onClick=web) { Text("更多资料") }
            }
        } else {
            if (!dedicated && tab==ProfileTab.POPULAR) item("popular") {
                Text("按已加载微博的赞、评论和转发总数排序",Modifier.padding(12.dp),color=Muted,fontSize=12.sp)
            }
            if (tab==ProfileTab.ALBUM) {
                items((photos.size+2)/3) { line ->
                    Row(Modifier.fillMaxWidth().padding(top=2.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                        repeat(3) { col ->
                            val i=line*3+col
                            if(i<photos.size) AsyncImage(photos[i].small,"第${i+1}张照片",
                                modifier=Modifier.weight(1f).aspectRatio(1f).track(albumSites[i]).clickable {
                                    preview(Preview(photos.map {it.large},i,photos.map {it.small},albumSites.mapIndexedNotNull { n, site -> site.frame()?.let { n to it } }.toMap()))
                                },contentScale=ContentScale.Crop)
                            else Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else itemsIndexed(rows,key={ _,post -> post.id }) { index,post ->
                Column(Modifier.padding(start=side,end=side,top=side)) {
                    if(index>0) PostSeparator()
                    if(tab==ProfileTab.POSTS && post.id==pinned?.id) Text("本机置顶",Modifier.padding(6.dp),fontSize=12.sp,color=Aqua)
                    TimelineCard(home,post,preview)
                }
            }
            item("footer") {
                Column(Modifier.fillMaxWidth().padding(vertical=22.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    if (busy && !(panel?.refreshing ?: model.refreshing)) CircularProgressIndicator(Modifier.size(26.dp),strokeWidth=3.dp,color=Accent)
                    else if (problem==null && !busy) {
                        if (if(tab==ProfileTab.ALBUM) photos.isEmpty() else rows.isEmpty())
                            Text("暂无匹配内容",fontSize=13.sp,color=Muted)
                        if (panel?.more ?: model.more)
                            TextButton(onClick={model.loadPanel(tab)}) { Text("加载更多") }
                    }
                }
            }
        }
    }
}
