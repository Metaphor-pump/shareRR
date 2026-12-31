package dev.sharerr

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val feedRefreshThreshold=56.dp

internal class FeedArrival(val rows:List<Post>,val start:Int)

internal fun feedArrival(old:List<Post>,first:Int,updated:List<Post>,visible:Int):FeedArrival {
    val id=old.getOrNull(first)?.id ?: return FeedArrival(updated,0)
    val index=updated.indexOfFirst { it.id==id }
    val limit=maxOf(8,visible+1)
    if (index in 0..limit) return FeedArrival(updated,index)

    // Bound the animated distance even when the new page replaces the entire range.
    // Only the real merged timeline is saved. Keep the outgoing viewport until we land.
    val head=updated.take(limit)
    val tail=old.subList(first,minOf(old.size,first+visible+1))
    return FeedArrival((head+tail).distinctBy(Post::id),head.size)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun FeedContent(m: HomeModel,a: Account,images:FeedImages?) {
    var menu by remember { mutableStateOf(Menu.NONE) }
    val scope = rememberCoroutineScope()
    val center=m.messages
    val onFeed=m.homeTab=="时间线"
    val active=LocalForeground.current && onFeed
    val sites=LocalLaunchSites.current
    val group = m.group
    val prefs=LocalPrefs.current
    val visibility=LocalVisibility.current
    fun visiblePosts(timeline:Timeline)=timeline.posts.filter { group.accepts(it) && !visibility.hide(it) }
    var arrival by remember(a.uid,group,visibility) { mutableStateOf<FeedArrival?>(null) }
    val updated=remember(m.timeline,group,visibility) { visiblePosts(m.timeline) }
    val posts=arrival?.rows ?: updated
    val barText=BarText
    val inset=if (prefs[Option.CARDS]) 12.dp else 0.dp
    var photo by remember { mutableStateOf<Preview?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    // Start on the saved row. Scrolling there in a LaunchedEffect would first
    // draw the beginning of the new group for a frame.
    val list=remember(group.name,posts.isNotEmpty()) {
        val saved=m.anchor(a.uid,group)
        val index=posts.indexOfFirst { it.id==saved.id }
        if (index<0) LazyListState() else LazyListState(index,saved.offset.coerceAtLeast(0))
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val checking=lifecycle==Lifecycle.State.RESUMED && active && images==null && m.firstFeed.presented && photo==null && prefs[Option.FEED_UPDATES]
    WhileReading(group,checking,60_000,immediate=false) { m.checkFeed() }
    LaunchedEffect(checking,group) { if(checking) m.checkFeed(savedOnly=true) }
    val pendingPage=m.newPage
    val count=remember(pendingPage,m.timeline,visibility,group) {
        pendingPage?.let { m.timeline.unseen(it).count { row -> group.accepts(row) && !visibility.hide(row) } } ?: 0
    }
    fun anchor() = Anchor(posts.getOrNull(list.firstVisibleItemIndex)?.id.orEmpty(),list.firstVisibleItemScrollOffset)
    LaunchedEffect(list,arrival) {
        val current=arrival ?: return@LaunchedEffect
        try {
            // Let LazyColumn measure the new keys at the outgoing pixel offset first.
            withFrameNanos { }
            list.animateScrollToItem(0)
        } finally {
            if (arrival===current) arrival=null
        }
    }
    LaunchedEffect(list,posts,images,arrival) {
        if (arrival!=null) return@LaunchedEffect
        if (images==null && m.firstFeed.presented && posts.isNotEmpty()) {
            snapshotFlow { list.isScrollInProgress to anchor() }.collect { (busy,pos) ->
                if (!busy) m.rememberPosition(a.uid,group,pos)
            }
        }
    }
    val pending=m.switchingTo
    var waiting by remember(pending) { mutableStateOf(false) }
    LaunchedEffect(pending) {
        if (pending!=null) {
            kotlinx.coroutines.delay(180)
            waiting=true
        }
    }
    LaunchedEffect(m.loading) { if (!m.loading) refreshing = false }
    LaunchedEffect(list,images,prefs[Option.PRELOAD],arrival) {
        if (arrival!=null) return@LaunchedEffect
        if (images==null && m.firstFeed.presented && prefs[Option.PRELOAD]) {
            // Restoring an anchor near the footer must not immediately fetch another page.
            snapshotFlow {
                val info=list.layoutInfo
                list.isScrollInProgress && list.lastScrolledForward && list.canScrollBackward &&
                    info.totalItemsCount>2 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0)>=info.totalItemsCount-3
            }.collect { nearEnd ->
                if (nearEnd && !m.loading && m.issue==null && m.group.name==group.name) m.refresh(true)
            }
        }
    }
    fun revealLatest() {
        // Both refresh paths publish the merged timeline before the next layout.
        // The list still describes the outgoing viewport at this point.
        val transition=feedArrival(posts,list.firstVisibleItemIndex,visiblePosts(m.timeline),
            list.layoutInfo.visibleItemsInfo.size)
        val offset=list.firstVisibleItemScrollOffset
        if (transition.start==0 && offset==0) return
        arrival=transition
        list.requestScrollToItem(transition.start,offset)
    }
    fun refresh() {
        if (m.loading || arrival!=null) return
        refreshing = true
        m.refresh(onRefreshed=::revealLatest)
    }
    fun tab() {
        if (menu != Menu.NONE) { menu=Menu.NONE; return }
        if (list.canScrollBackward) scope.launch { list.animateScrollToItem(0) }
        else refresh()
    }
    fun pick(g: Group) {
        menu = Menu.NONE
        if (g==group && pending==null && m.failedGroup==null) tab()
        else {
            if (posts.isNotEmpty()) m.rememberPosition(a.uid,group,anchor())
            refreshing=false
            m.choose(g)
        }
    }
    val tabs=remember(prefs) { prefs.navigation(true) }
    val hideOnScroll=prefs[Option.HIDE_NAV]
    val threshold=with(LocalDensity.current) { 10.dp.toPx() }
    val barScroll=remember(list,onFeed,hideOnScroll,threshold) { FeedBarScroll(threshold) }
    val hideBars=arrival==null && hideOnScroll && onFeed && menu==Menu.NONE && barScroll.hidden && list.canScrollBackward
    val slide=animateFloatAsState(if(hideBars) 1f else 0f,tween(300),label="时间线上下栏")
    val first=homePages(tabs).first()
    HomeDrawer(enabled=LocalForeground.current && menu==Menu.NONE && photo==null,
        swipeToOpen=onFeed,edgeOnly=first!="时间线",drawerContent={
        ModalDrawerSheet(Modifier.fillMaxWidth(.70f),drawerContainerColor=Back,drawerShape=androidx.compose.ui.graphics.RectangleShape,
            windowInsets=WindowInsets(0)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().height(134.dp).background(androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(Back,androidx.compose.ui.graphics.lerp(Back,Color.Black,.48f))))
                    .padding(start=16.dp,end=12.dp,top=14.dp)) {
                    Avatar(a.avatar,a.name,Modifier.size(44.dp).clickable(onClickLabel="查看个人主页") {
                        sites.fromDrawer()
                        m.showPerson(a.uid,a.name,a.avatar)
                    },a.uid)
                    Row(Modifier.fillMaxWidth().height(52.dp).clickable { sites.fromDrawer();m.managing=true },
                        verticalAlignment=Alignment.CenterVertically) {
                        Text(a.name,Modifier.weight(1f),color=Strong,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Icon(Icons.Default.ArrowDropDown,"账号管理",tint=Strong)
                    }
                }
                Spacer(Modifier.height(8.dp))
                prefs.navigation(false).forEach { title ->
                    NavItem(navIcon(title),title) { sites.fromDrawer();m.goTo(title,a) }
                }
            }
            Column {
                HorizontalDivider(color=Tile)
                NavItem(Icons.Default.Palette,"主题风格") { m.settingsPage=SettingsPage.THEME }
                val night=LocalPalette.current.night
                Row(Modifier.fillMaxWidth().height(48.dp).clickable {
                    m.settings.change(prefs.copy(mode=if(night)"日间" else "夜间"))
                }.padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Default.NightsStay,null,tint=Muted)
                    Text("夜间模式",Modifier.weight(1f).padding(start=16.dp),fontSize=15.sp)
                    Switch(checked=night,onCheckedChange=null,colors=preferenceSwitch())
                }
                NavItem(Icons.Default.Settings,"设置") { m.settingsPage=SettingsPage.MAIN }
            }
        }
    }) { closed,openDrawer ->
        Box(Modifier.fillMaxSize().clipToBounds()) {
            HomePages(m,tabs,menu==Menu.NONE && closed && photo==null,drawer=openDrawer) {
                CompositionLocalProvider(LocalFeedImages provides images) { HomeWallpaper() }
                Column(Modifier.fillMaxSize()) {
                    // Keep the controls at full size while giving the list each pixel the toolbar vacates.
                    Row(Modifier.fillMaxWidth().zIndex(1f).clipToBounds().layout { measurable,constraints ->
                        val bar=measurable.measure(constraints)
                        val offset=(bar.height*slide.value).roundToInt()
                        layout(bar.width,bar.height-offset) { bar.placeRelative(0,-offset) }
                    }.height(56.dp).background(Toolbar).padding(horizontal=4.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        ToolIcon(Icons.Default.Menu,"打开侧栏") {menu=Menu.NONE;openDrawer()}
                        key(group.name) {
                            GroupTitle(group.title,waiting,enabled=active && closed && photo==null,
                                toggle={menu=if(menu==Menu.GROUPS) Menu.NONE else Menu.GROUPS},
                                refresh={menu=Menu.NONE;refresh()})
                        }
                        ToolIcon(Icons.Default.Edit,"发微博") { menu=Menu.NONE;m.writePost() }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        Column(Modifier.fillMaxSize()) {
                            val problem = m.issue
                            if (problem != null) Row(Modifier.fillMaxWidth().background(Tile).padding(start=12.dp),
                                verticalAlignment=Alignment.CenterVertically) {
                                val failed=m.failedGroup
                                val message=if (failed!=null) "切换到「${failed.title}」失败 · "+problem.message.orEmpty()
                                    else problem.message.orEmpty() + if(posts.isEmpty()) "" else " · 正在显示缓存"
                                Text(message,Modifier.weight(1f),
                                    color=Ink,fontSize=13.sp,lineHeight=18.sp)
                                when (problem.kind) {
                                    RemoteIssue.Kind.EXPIRED -> TextButton(onClick=m::login){ Text("登录") }
                                    RemoteIssue.Kind.WEB,RemoteIssue.Kind.FORMAT -> TextButton(onClick={m.open("","微博")}){Text("网页版")}
                                    else -> TextButton(onClick=m::retryFeed){ Text("重试") }
                                }
                            }
                            val pull=rememberPullToRefreshState()
                            val spinning=refreshing && m.loading
                            PullToRefreshBox(isRefreshing=spinning,onRefresh=::refresh,modifier=Modifier.weight(1f),
                                state=pull,threshold=feedRefreshThreshold,indicator={
                                    PullToRefreshDefaults.Indicator(pull,spinning,Modifier.align(Alignment.TopCenter),
                                        maxDistance=feedRefreshThreshold)
                                }) {
                                val bottomInset=with(LocalDensity.current) { homeBarHeight.toPx() }
                                val measured=if(images==null) Modifier else Modifier.onGloballyPositioned {
                                    images.layout(it.boundsInWindow(),bottomInset)
                                }
                                LazyColumn(Modifier.fillMaxSize().then(measured).nestedScroll(barScroll),state=list,
                                    // Matching the first inset to the gap avoids exposing the previous
                                    // card's rounded bottom when restoring a non-first row at offset 0.
                                    contentPadding=PaddingValues(start=inset,end=inset,top=inset,bottom=inset+homeBarHeight),
                                    verticalArrangement=Arrangement.spacedBy(inset)) {
                                    itemsIndexed(posts,key={_,post -> post.id}) { index,post ->
                                        if(index>0) PostSeparator()
                                        CompositionLocalProvider(LocalFeedImages provides images) {
                                            TimelineCard(m,post) { photo=it }
                                        }
                                    }
                                    item("footer") {
                                        Column(Modifier.fillMaxWidth().padding(vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                            when {
                                                m.loading && (pending==null || posts.isEmpty()) -> CircularProgressIndicator(Modifier.size(24.dp),color=Accent,strokeWidth=2.dp)
                                                problem != null -> TextButton(onClick=m::retryFeed){Text("重新加载")}
                                                posts.isEmpty() && m.timeline.posts.isEmpty() -> Text("暂时没有微博",color=Muted)
                                                m.timeline.end -> Text("没有更多微博了",fontSize=13.sp,color=Muted)
                                                else -> TextButton(onClick={m.refresh(true)}) {
                                                    Text(if (posts.isEmpty()) "当前页没有匹配的微博，继续加载" else "加载更多")
                                                }
                                            }
                                        }
                                    }
                                }
                                androidx.compose.animation.AnimatedContent(
                                    targetState=count.takeIf { checking && !m.loading && menu==Menu.NONE && it>0 && pendingPage!=null },
                                    modifier=Modifier.align(Alignment.TopCenter).padding(top=8.dp),
                                    contentAlignment=Alignment.TopCenter,
                                    transitionSpec={ (fadeIn(tween(150)) togetherWith
                                        (fadeOut(tween(120))+slideOutVertically(tween(120)) { -it/2 })).using(null) },
                                    label="新微博提示"
                                ) { label ->
                                    if(label!=null) Button(onClick={
                                        if(pendingPage==null || m.newPage!==pendingPage || m.loading) return@Button
                                        m.acceptFeed(m.timeline.merge(pendingPage,false))
                                        revealLatest()
                                    }) { Text("有 ${label} 条新微博") }
                                }
                            }
                        }
                        androidx.compose.animation.AnimatedVisibility(menu==Menu.NONE,
                            modifier=Modifier.align(if(prefs[Option.FAB_LEFT]) Alignment.BottomStart else Alignment.BottomEnd)
                                .graphicsLayer { translationY=size.height*slide.value }
                                .padding(bottom=homeBarHeight).padding(16.dp),
                            enter=scaleIn(tween(180),initialScale=.6f),exit=scaleOut(tween(140),targetScale=.6f)) {
                            FloatingActionButton(onClick={menu=Menu.QUICK},modifier=Modifier.size(56.dp),
                                shape=CircleShape,containerColor=Accent,contentColor=Color.White) {
                                Icon(Icons.AutoMirrored.Filled.FormatListBulleted,"分组列表")
                            }
                        }
                    }
                }
            }
            // Keep the full width opaque to taps, including the margins above the list.
            Surface(Modifier.align(Alignment.BottomCenter).height(homeBarHeight).fillMaxWidth()
                .graphicsLayer { translationY=size.height*slide.value },color=Toolbar) {
                Row(Modifier.fillMaxSize().padding(horizontal=if(tabs.size<=3)32.dp else 4.dp)) {
                    for(title in tabs) {
                        val selected=title==m.homeTab
                        Box(Modifier.weight(1f).fillMaxHeight().selectable(selected,role=Role.Tab) {
                            if(title!="时间线") menu=Menu.NONE
                            when {
                                title=="发微博" -> { sites.fromDrawer();m.writePost() }
                                !selected -> m.selectTab(title)
                                title=="时间线" -> tab()
                                title=="消息" -> {
                                    center?.chats?.list?.requestScrollToItem(0)
                                    m.selectTab(title)
                                }
                                title=="搜索" -> (m.tabPage(title) as? SearchModel)?.edit()
                                else -> (m.tabPage(title) as? LibraryModel)?.list?.requestScrollToItem(0)
                            }
                        },contentAlignment=Alignment.Center) {
                            Box {
                                Icon(navIcon(title),title,tint=if(selected) barText else barText.copy(alpha=.56f))
                                if(title=="消息") Counter(center?.unread?.filtered(prefs)?.total ?: 0,
                                    Modifier.align(Alignment.TopEnd).offset(12.dp,(-6).dp))
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxSize().padding(top=56.dp).clipToBounds()) {
                GroupMenus(menu,m,a,prefs[Option.FAB_LEFT],{menu=Menu.NONE},::pick)
            }
        }
    }
    BackHandler(menu != Menu.NONE) { menu=Menu.NONE }
    photo?.let { Gallery(it) { photo = null } }
}

// Only adjacent posts get a separator. Keeping it in the same lazy item preserves indices.
@Composable internal fun PostSeparator() {
    if(!LocalPrefs.current[Option.CARDS]) HorizontalDivider(color=Muted.copy(alpha=.32f))
}

private fun navIcon(title:String)=with(Icons.Default) {
    when(title) {
        "我的微博" -> Person
        "收藏" -> Star
        "草稿箱" -> Drafts
        "浏览历史" -> History
        "我的评论和赞" -> ThumbUp
        "分组管理" -> GroupWork
        "我的好友" -> People
        "经常访问" -> RecentActors
        "热门微博" -> LocalFireDepartment
        "超话社区" -> Tag
        "附近的微博" -> LocationOn
        "视频专题" -> VideoLibrary
        "故事" -> Collections
        "扫一扫" -> QrCodeScanner
        "账号管理" -> ManageAccounts
        "微博网页版" -> Language
        "重新登录" -> Refresh
        "发微博" -> Edit
        "消息" -> Mail
        "搜索" -> Search
        "特别关注" -> Stars
        else -> Timeline
    }
}
private fun HomeModel.goTo(title:String,a:Account) {
    when(title) {
        "我的微博" -> showPerson(a.uid,a.name,a.avatar)
        "收藏" -> library(Shelf.FAVORITES)
        "草稿箱" -> drafts()
        "浏览历史" -> library(Shelf.HISTORY)
        "我的评论和赞" -> library(Shelf.LIKES)
        "分组管理" -> manageGroups()
        "我的好友" -> library(Shelf.FOLLOWS,a.uid,"我的关注")
        "经常访问" -> library(Shelf.VISITORS)
        "热门微博" -> library(Shelf.HOT)
        "超话社区" -> library(Shelf.SUPER)
        "附近的微博" -> library(Shelf.NEARBY)
        "视频专题" -> stories(true)
        "故事" -> stories(false)
        "扫一扫" -> scan()
        "账号管理" -> managing=true
        "微博网页版" -> open("","微博")
        "重新登录" -> login()
        "搜索" -> search()
        "特别关注" -> library(Shelf.SPECIAL)
    }
}

@Composable private fun NavItem(icon: ImageVector,title: String,click: ()->Unit) {
    Row(Modifier.fillMaxWidth().height(50.dp).clickable(onClick=click).padding(horizontal=20.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,Modifier.size(21.dp),tint=Muted)
        Text(title,Modifier.padding(start=19.dp),fontSize=15.sp)
    }
}

internal fun date(time: Long): String {
    if(time <= 0) return ""
    val now=ZonedDateTime.now()
    val then=Instant.ofEpochMilli(time).atZone(now.zone)
    val diff=Duration.between(then,now).toMinutes()
    return when {
        diff < 1 -> "刚刚"
        diff < 60 -> "${diff}分钟前"
        then.toLocalDate() == now.toLocalDate() -> then.format(DateTimeFormatter.ofPattern("今天 HH:mm"))
        then.toLocalDate() == now.toLocalDate().minusDays(1) -> then.format(DateTimeFormatter.ofPattern("昨天 HH:mm"))
        else -> then.format(DateTimeFormatter.ofPattern(if(then.year == now.year) "MM-dd HH:mm" else "yyyy-MM-dd HH:mm"))
    }
}

internal fun plain(html: String) = decodedText(html).toString().replace("\uFFFC","").trim()

// Track and tap the entire quote, including both edges. Only its contents are inset.
@Composable internal fun QuoteBlock(modifier: Modifier, open: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(Tile).clickable(onClick=open)
        .padding(horizontal=16.dp,vertical=7.dp),content=content)
}

@Composable internal fun TimelineCard(m: HomeModel,post: Post,preview: (Preview)->Unit) {
    // Stable keys also find the same card after a nested page recreated the list.
    val site=remember(post.id) { CardSite(post.id) }
    val quote=remember(post.id,post.repost?.id) { CardSite(post.id,post.repost?.id) }
    fun open(section: Section=Section.COMMENT) = m.showPost(post,section,site.origin())
    PostCard(post,home=m,open={open()},original={m.showPost(it,origin=quote.origin())},
        modifier=Modifier.cardSource(site),quoteModifier=Modifier.cardSource(quote),
        author={m.showPerson(post.authorId,post.author,post.avatar,it)},preview=preview,play=m::play,
        repost={open(Section.REPOST)},comment={open()},likes={open(Section.LIKE)},block={
            m.settings.updateRules(m.settings.rules+Rule(Kind.USER,post.authorId.ifEmpty { post.author }))
        })
}

@Composable internal fun PostCard(
    p: Post, open: () -> Unit, author: (androidx.compose.ui.geometry.Rect?) -> Unit, preview: (Preview) -> Unit, play: (Post,Int) -> Unit,
    original: (Post) -> Unit, repost: () -> Unit, comment: () -> Unit, likes: () -> Unit,
    modifier: Modifier=Modifier, quoteModifier: Modifier=Modifier, block: (() -> Unit)? = null, home:HomeModel?=null
) {
    val prefs=LocalPrefs.current
    var more by remember { mutableStateOf(false) }
    val authorSite=remember { MotionSite() }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(if (prefs[Option.CARDS]) 8.dp else 0.dp)).background(CardBg).clickable(onClick=open)
        .padding(top=10.dp)) {
        Row(Modifier.padding(horizontal=11.dp).heightIn(min=41.dp).clickable { author(authorSite.frame()) },
            verticalAlignment=Alignment.CenterVertically) {
            if (prefs[Option.AVATARS]) Avatar(p.avatar,p.author,Modifier.size(36.dp).track(authorSite),p.authorId)
            Column(Modifier.padding(start=if (prefs[Option.AVATARS]) 8.dp else 0.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(p.author,color=if (prefs[Option.THEMED_NAMES]) Aqua else Strong,
                        fontWeight=androidx.compose.ui.text.font.FontWeight.Bold,fontSize=14.sp,lineHeight=19.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                        modifier=Modifier.weight(1f,fill=false))
                    IdentityBadges(p.identity)
                }
                Text(date(p.time)+if(p.source.isBlank() || !prefs[Option.SOURCE]) "" else "  来自 "+plain(p.source),
                    fontSize=11.sp,lineHeight=16.sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        Column(Modifier.padding(start=11.dp,end=11.dp,top=7.dp)) {
            Rich(p.html,home,Modifier.fillMaxWidth(),body=true,maxLines=18,card=true,singleVideo=p.singleVideo,place=p.place)
            MediaPanel(p,false,preview,play)
            FeatureCard(home,p)
        }
        p.repost?.let { inner ->
            Spacer(Modifier.height(6.dp))
            QuoteBlock(quoteModifier,open={original(inner)}) {
                Rich(inner.html,home,Modifier.fillMaxWidth(),"@${inner.author}：",true,inner.authorId,18,true,singleVideo=inner.singleVideo,place=inner.place)
                MediaPanel(inner,false,preview,play)
                FeatureCard(home,inner)
            }
        }
        if (prefs[Option.ACTIONS]) Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
            Stat(Icons.Default.Repeat,p.shares,"转发",repost)
            Stat(Icons.AutoMirrored.Outlined.Chat,p.comments,"评论",comment)
            Stat(Icons.Outlined.FavoriteBorder,p.likes,"赞",likes)
            Box {
                IconButton(onClick={more=true},modifier=Modifier.size(44.dp)){
                    Icon(Icons.Default.MoreHoriz,"更多",Modifier.size(20.dp),tint=Muted)
                }
                DropdownMenu(expanded=more,onDismissRequest={more=false}) {
                    DropdownMenuItem(text={Text("查看微博正文")},onClick={more=false;open()})
                    DropdownMenuItem(text={Text("查看个人主页")},onClick={more=false;author(authorSite.frame())})
                    if(home!=null) DropdownMenuItem(text={Text(if(p.favorited) "取消收藏" else "收藏微博")},
                        onClick={more=false;home.favorite(p)})
                    if (block!=null) DropdownMenuItem(text={Text("本地屏蔽该用户")},onClick={more=false;block()})
                }
            }
        } else Spacer(Modifier.height(12.dp))
    }
}
@Composable private fun RowScope.Stat(icon: ImageVector,count: Int,label: String,open: ()->Unit) {
    Row(Modifier.weight(1f).fillMaxHeight().clickable(onClick=open),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.Center) {
        Icon(icon,label,Modifier.size(20.dp),tint=Muted)
        if(count > 0) Text(if(count>=10000) "%.1f万".format(count/10000.0) else count.toString(),
            Modifier.padding(start=5.dp),fontSize=13.sp,color=Muted)
    }
}
