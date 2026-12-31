package dev.sharerr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Tabs: Color @Composable get() = if (LocalPalette.current.night) Color(0xff181818) else CardBg
private val DetailTabs = listOf(Section.REPOST,Section.COMMENT,Section.LIKE)

@Composable fun DetailScreen(home: HomeModel, model: DetailModel) {
    val floor=model.floor
    Box(Modifier.fillMaxSize()) {
        Box(if (floor!=null) Modifier.clearAndSetSemantics {} else Modifier) {
            DetailPage(home,model,null)
        }
        if (floor!=null) key(floor) { DetailPage(home,model,floor) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun DetailPage(home: HomeModel, model: DetailModel, floor: ThreadState?) {
    val active=LocalForeground.current && home.current===model && model.floor===floor
    val ctx = LocalContext.current
    val thread = floor ?: model.current
    val list = thread.list
    val post = model.post
    val album=remember(post) { post.album() }
    val saveAlbum=rememberAlbumSave()
    var picking by remember { mutableStateOf(false) }
    if(picking) SelectPhotos(album,post.pics+post.repost?.pics.orEmpty(),{picking=false},saveAlbum)
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Preview?>(null) }
    var menu by remember { mutableStateOf(false) }
    var audience by remember {mutableStateOf(false)}
    var changeTo by remember {mutableStateOf<Audience?>(null)}
    if(audience) AlertDialog(onDismissRequest={audience=false},title={Text("谁可以看")},text={
        Column { Audience.entries.forEach { a ->
            DropdownMenuItem(text={Text(a.label+if(a.code==post.visibleCode) " · 当前" else "")},enabled=a.code!=post.visibleCode,
                onClick={audience=false;changeTo=a})
        } }
    },confirmButton={TextButton(onClick={audience=false}){Text("取消")}})
    changeTo?.let { next ->
        ConfirmAction("确认修改可见范围","将通过微博编辑功能把本条微博修改为「"+next.label+"」。请确认新的可见范围。",{changeTo=null}) {
            model.changeAudience(next)
        }
    }
    var deleting by remember { mutableStateOf(false) }
    var quick by remember { mutableStateOf(false) }
    val menuSite=remember { MotionSite() }
    var commentOrigin by remember {mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)}
    var poster by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<Entry?>(null) }
    var comment by remember { mutableStateOf<Entry?>(null) }
    val visibility=LocalVisibility.current
    val rows = remember(thread.entries,thread.chronological,floor,visibility) {
        if (!thread.chronological) thread.entries
        else if (floor == null) thread.entries.sortedByDescending { it.created }
        else thread.entries.sortedBy { it.created }
    }.let { values -> remember(values,visibility) { values.filterNot { visibility.hide(it) } } }
    val floorHeaderCount = 2
    var markerX by remember(model) {mutableStateOf<Float?>(null)}
    val threshold = with(LocalDensity.current) { 104.dp.toPx() }
    val viewport=remember { MotionSite() }
    val flight=LocalCardFlight.current?.takeIf { floor==null && it.origin===model.origin }
    val motion=flight?.motion ?: remember(model,floor) { DetailMotion(floor?.entered ?: model.entered) }
    val leaving=motion.leaving
    fun expanded() {
        if (floor==null) model.entered=true else floor.entered=true
    }
    LaunchedEffect(motion) {
        if(!motion.leaving && motion.expansion<1f) {
            if(flight!=null) motion.settle(scope,1f,400,CubicBezierEasing(.28f,.06f,.22f,1f),::expanded)
            else motion.settle(scope,1f,if(floor==null) 330 else 270,LinearOutSlowInEasing,::expanded)
        }
    }
    fun restore() {
        if(!motion.leaving) motion.settle(scope,1f,185,LinearOutSlowInEasing,::expanded)
    }
    fun leave(toBody: Boolean=false) {
        if (!active || motion.leaving) return
        motion.leaving=true
        val remaining=motion.expansion
        val duration=if(flight!=null) 360 else 250
        val timing=if(remaining<1f) LinearOutSlowInEasing else FastOutSlowInEasing
        motion.settle(scope,0f,(duration*remaining).toInt().coerceAtLeast(95),timing) {
            if (home.current===model && model.floor===floor) {
                if (floor==null) home.closePost() else {
                    model.closeReplies()
                    if (toBody) model.current.list.requestScrollToItem(0)
                }
            } else {
                motion.leaving=false
                motion.seek(1f)
            }
        }
    }
    fun back() = leave()
    PredictiveBackHandler(enabled=active && !poster && comment==null) { events ->
        val start=motion.expansion
        try {
            events.collect { event -> motion.seek(start*(1f-event.progress)) }
            back()
        } catch (cancelled: CancellationException) {
            restore()
            throw cancelled
        }
    }
    fun goToUser(id: String) { if (id.matches(digits)) home.showPerson(id) }
    fun share() {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT,"@${post.author}：${plain(post.html).take(100)} ${HOME}detail/${post.id}")
        },"分享微博"))
    }
    fun copy(value: String) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("微博",value))
        model.notice = "已复制"
    }
    fun switch(section: Section) {
        if (section == model.selected) {
            scope.launch { list.animateScrollToItem(1) }
            return
        }
        val pinned = list.firstVisibleItemIndex > 0
        val offset = list.firstVisibleItemScrollOffset
        model.select(section)
        val destination = model.current.list
        if (!pinned || destination.firstVisibleItemIndex == 0)
            destination.requestScrollToItem(if (pinned) 1 else 0,if (pinned) 0 else offset)
    }
    val reached by remember(thread) { derivedStateOf {
        list.canScrollBackward && list.layoutInfo.totalItemsCount > 0 &&
            (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount-3 &&
            (list.layoutInfo.totalItemsCount > 4 || !list.canScrollForward)
    } }
    LaunchedEffect(reached,thread,thread.loading,active) {
        if (active && reached && !thread.loading && thread.error == null && rows.isNotEmpty()) thread.fetch()
    }
    LaunchedEffect(thread,thread.loading) {
        if (floor != null && !floor.loading && !floor.anchored && floor.highlight != null) {
            val idx = rows.indexOfFirst { it.id == floor.highlight }
            if (idx > 1) list.scrollToItem(idx+floorHeaderCount)
            floor.anchored = true
        }
    }
    LaunchedEffect(active,model.notice) {
        if (!active) return@LaunchedEffect
        model.notice?.let { Toast.makeText(ctx,it,Toast.LENGTH_SHORT).show();model.notice=null }
    }
    val blockTouches=if(leaving) Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while(true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                .changes.forEach { it.consume() }
        }
    } else Modifier
    val sites=LocalLaunchSites.current
    val origin=remember(model,floor) {
        if(flight!=null) null else floor?.origin?.center ?: sites.source(floor ?: model)
    }
    val transform=if(flight!=null) Modifier.transformCard(flight,viewport,Back)
        else if(origin!=null) Modifier.revealPage(motion,viewport,origin,floor?.origin)
        else Modifier.graphicsLayer { translationX=(1f-motion.expansion)*size.width }
    Column(Modifier.fillMaxSize().onSizeChanged { motion.width=it.width.toFloat() }.track(viewport)
        .clipToBounds().then(blockTouches).then(transform).background(Back)
        .then(if(poster || comment!=null) Modifier.clearAndSetSemantics {} else Modifier)
        .draggable(enabled=active && !poster && comment==null && !leaving && LocalPrefs.current[Option.SWIPE_BACK],
            orientation=Orientation.Horizontal,state=rememberDraggableState(motion::drag),
            onDragStopped={ velocity ->
                val distance=(1f-motion.expansion)*motion.width
                if(velocity >= -1300f && (distance>threshold || (distance>threshold*.22f && velocity>1300f))) back()
                else restore()
            })) {
        Box(Modifier.background(Back)) {
            if (floor != null) TitleBar("共${floor.total ?: rows.size}条回复",::back) {
                TextButton(onClick={model.compose(Draft(Section.CHILD,floor.parent))}) {
                    Text("回复评论",fontSize=15.sp,color=BarText)
                }
            } else TitleBar("微博正文",::back) {
                ToolIcon(Icons.Default.Share,"分享微博",::share)
                Box(Modifier.track(menuSite)) {
                    ToolIcon(Icons.Default.MoreVert,"更多"){menu=true}
                    DropdownMenu(menu,{menu=false}) {
                        DropdownMenuItem(text={Text(if(post.favorited) "取消收藏" else "收藏微博")},onClick={menu=false;home.favorite(post)})
                        DropdownMenuItem(text={Text("复制正文")},onClick={menu=false;copy(plain(post.html))})
                        DropdownMenuItem(text={Text("复制链接")},onClick={menu=false;copy("${HOME}detail/${post.id}")})
                        if(album.isNotEmpty()) DropdownMenuItem(text={Text("保存全部原图（${album.size}）")},onClick={menu=false;saveAlbum(album)})
                        if(album.size>1) DropdownMenuItem(text={Text("选择图片保存")},onClick={menu=false;picking=true})
                        DropdownMenuItem(text={Text("生成长图")},onClick={menu=false;poster=true})
                        if(LocalPrefs.current[Option.QUICK_REPOST]) DropdownMenuItem(text={Text("快转")},onClick={menu=false;quick=true})
                        if(post.canEdit && post.authorId==home.user?.uid) DropdownMenuItem(text={Text("编辑微博")},onClick={menu=false;model.editPost()})
                        if(post.authorId==home.user?.uid) {
                            if(post.canEdit && !post.video && post.repost==null && post.editableText.isNotBlank() &&
                                post.visibleCode in Audience.entries.map {it.code})
                                DropdownMenuItem(text={Text("修改可见范围")},onClick={menu=false;audience=true})
                            DropdownMenuItem(text={Text(if(home.flags.pinned==post.id)"取消本机置顶" else "本机主页置顶")},
                                onClick={menu=false;home.pinLocal(post)})
                            DropdownMenuItem(text={Text("在微博管理置顶和权限")},onClick={
                                menu=false;home.openFeature("https://weibo.com/detail/"+post.id,"微博管理",WebSync.POST,menuSite.frame())
                            })
                        }
                        if(post.authorId==home.user?.uid) DropdownMenuItem(text={Text("删除微博")},onClick={menu=false;deleting=true})
                        DropdownMenuItem(text={Text("编辑记录")},onClick={menu=false;home.library(Shelf.EDITS,post.id)})
                        DropdownMenuItem(text={Text("刷新")},onClick={menu=false;model.reloadBody();thread.fetch(true)})
                        DropdownMenuItem(text={Text("在微博网页版打开")},onClick={menu=false;home.open("detail/${post.id}","微博正文")})
                    }
                }
            }
        }
        var pulling by remember(thread) { mutableStateOf(false) }
        LaunchedEffect(thread.loading,pulling) { if (!thread.loading) pulling=false }
        PullToRefreshBox(isRefreshing=pulling && thread.loading,onRefresh={
            pulling=true
            if (floor == null) model.reloadBody()
            thread.fetch(true)
        },modifier=Modifier.weight(1f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val available = (maxHeight - 48.dp - if (thread.section == Section.COMMENT) 40.dp else 0.dp)
                    .coerceAtLeast(0.dp)
                LazyColumn(state=list,modifier=Modifier.fillMaxSize()) {
                    if (floor == null) {
                        item("body") {
                            Body(home,model,::goToUser,{preview=it},{copy(plain(post.html))})
                        }
                        stickyHeader("tabs") {
                            Box(Modifier.fillMaxWidth().height(48.dp).background(Tabs)) {
                            Row(Modifier.fillMaxSize()) {
                                DetailTabs.forEach { s ->
                                    val selected = model.selected == s
                                    Box(Modifier.fillMaxHeight().widthIn(min=79.dp).onPlaced { node ->
                                        if(selected) markerX=node.positionInParent().x+node.size.width*.5f
                                    }.clickable { switch(s) },
                                        contentAlignment=Alignment.Center) {
                                        Text("${s.title} (${model.count(s)})",Modifier.padding(horizontal=12.dp),
                                            color=if(selected) Strong else Muted,fontSize=14.sp,maxLines=1)
                                    }
                                }
                            }
                            markerX?.let { end ->
                                val point by androidx.compose.animation.core.animateFloatAsState(end,tween(260,easing=FastOutSlowInEasing),label="分类指示")
                                Box(Modifier.align(Alignment.BottomStart).width(79.dp).height(2.dp)
                                    .graphicsLayer { translationX=point-size.width/2 }.background(Strong))
                            }
                            }
                        }
                    } else {
                        item("root") {
                            floor.parent?.let(model::resolved)?.let { root ->
                                Interaction(root,model,home,Section.CHILD,false,root=true,
                                    onClick={commentOrigin=it;comment=root},more={commentOrigin=it;options=root},
                                    viewPost={leave(toBody=true)},preview={preview=it})
                            }
                        }
                    }
                    if (thread.section == Section.COMMENT || floor != null) {
                        item("sort") {
                            Row(Modifier.fillMaxWidth().height(40.dp).background(Back),
                                horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically) {
                                Row(Modifier.fillMaxHeight().clickable {thread.sort()}
                                    .padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Text(if(thread.localOrder) "本地按时间" else if(thread.chronological) "按时间" else "按热度",fontSize=13.sp,color=Ink)
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.AutoMirrored.Filled.Sort,"切换排序",Modifier.size(17.dp),tint=Strong)
                                }
                            }
                        }
                    }
                    val render: @Composable (Entry) -> Unit = { entry ->
                        val row=model.resolved(entry)
                        val card=row.repost?.let { remember(row.id) { CardSite(post.id,"repost-"+row.id) } }
                        Interaction(row,model,home,thread.section,thread.highlight == row.id,
                            modifier=if(card!=null) Modifier.cardSource(card) else Modifier,
                            onClick={
                                when(thread.section) {
                                    Section.REPOST -> row.repost?.let { home.showPost(it,origin=card?.origin()) }
                                    Section.LIKE -> goToUser(row.uid)
                                    Section.COMMENT,Section.CHILD -> {commentOrigin=it;comment=row}
                                }
                            },more={commentOrigin=it;options=row},preview={preview=it})
                    }
                    val footer: @Composable () -> Unit = {
                        Box(Modifier.fillMaxWidth().padding(vertical=20.dp),contentAlignment=Alignment.Center) {
                            when {
                                thread.loading -> CircularProgressIndicator(Modifier.size(24.dp),color=Accent,strokeWidth=2.dp)
                                thread.error != null -> TextButton(onClick=thread::retry) {
                                    Text("${thread.error} · 重试",fontSize=13.sp)
                                }
                                thread.next != null -> TextButton(onClick={thread.fetch()}) { Text("加载更多") }
                                rows.isEmpty() -> Text(if(thread.entries.isNotEmpty()) "已按本地规则过滤"
                                    else "暂无${thread.section.title}",color=Muted,fontSize=13.sp)
                            }
                        }
                    }
                    // Keep the sticky tabs at the same height through loading and short pages.
                    // Longer discussions and all anchored threads retain individual lazy items.
                    if (floor == null && 55.dp * rows.size < available) {
                        item("short") {
                            Column(Modifier.fillMaxWidth().heightIn(min=available)) {
                                rows.forEach { entry -> key(entry.id) { render(entry) } }
                                footer()
                            }
                        }
                    } else {
                        items(rows,key={ it.id }) { render(it) }
                        item("end") { footer() }
                    }
                }
            }
        }
        if (floor == null) Row(Modifier.fillMaxWidth().height(48.dp).background(CardBg),
            verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().clickable {model.compose(Draft(Section.COMMENT))}
                .padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Default.Edit,null,Modifier.size(14.dp),tint=Muted)
                Text(" 说点什么吧……",fontSize=14.sp,color=Muted)
            }
            Heart(post.liked,model.pending || model.updating) { model.heart() }
            IconButton(onClick={model.compose(Draft(Section.REPOST))}) {
                Icon(Icons.Default.Repeat,"转发微博",tint=Muted)
            }
        }
    }
    if (!active) return
    if(deleting) ConfirmAction("删除微博","确定删除这条微博？操作无法撤销。\n\n"+plain(post.html),{deleting=false}) { home.deletePost(post) }
    if(quick) ConfirmAction("快转","以当前账号直接转发这条微博？",{quick=false}) { model.quickRepost() }
    if (poster) PostImageDialog(home,model,menuSite.frame()) { poster=false }
    preview?.let { Gallery(it) {preview=null} }
    comment?.let { row ->
        CommentMenu(home,model,row,floor?.parent,commentOrigin,::copy) { comment=null }
    }
    options?.let { row ->
        AlertDialog(onDismissRequest={options=null},confirmButton={},title={Text(row.name)},
            text={
                Column {
                    if (thread.section == Section.COMMENT || floor != null)
                        DropdownMenuItem(text={Text("回复评论")},onClick={options=null;model.compose(Draft(Section.CHILD,row),origin=commentOrigin)})
                    if (thread.section == Section.COMMENT)
                        DropdownMenuItem(text={Text("查看回复")},onClick={options=null;model.showReplies(row,source=commentOrigin)})
                    DropdownMenuItem(text={Text("复制内容")},onClick={options=null;copy(plain(row.text))})
                    DropdownMenuItem(text={Text("查看个人主页")},onClick={options=null;goToUser(row.uid)})
                }
            })
    }
}

@Composable private fun Modifier.likeAction(enabled:Boolean,action:()->Unit):Modifier {
    if(!LocalPrefs.current[Option.HOLD_LIKE]) return clickable(enabled=enabled,onClick=action)
    val context=LocalContext.current
    return combinedClickable(enabled=enabled,onLongClickLabel="长按点赞或取消",onLongClick=action,
        onClick={ Toast.makeText(context,"请长按点赞或取消",Toast.LENGTH_SHORT).show() })
}

@Composable private fun Heart(liked: Boolean,disabled: Boolean,action: ()->Unit) {
    Box(Modifier.size(48.dp).likeAction(!disabled,action),contentAlignment=Alignment.Center) {
        Icon(if(liked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
            if(liked) "取消赞" else "赞",tint=if(liked) Color(0xffef6464) else Muted)
    }
}

private val stamp = DateTimeFormatter.ofPattern("MM月dd日 HH:mm").withZone(ZoneId.systemDefault())
@Composable private fun Body(home: HomeModel,model: DetailModel,user: (String)->Unit,preview: (Preview)->Unit,copy: ()->Unit) {
    val post = model.post
    Column(Modifier.fillMaxWidth().background(CardBg)) {
        Column(Modifier.padding(start=16.dp,end=16.dp,top=10.dp,bottom=6.dp)) {
            Row(Modifier.heightIn(min=40.dp).clickable {user(post.authorId)},verticalAlignment=Alignment.CenterVertically) {
                AuthorAvatar(home,post.authorId,post.author,post.avatar,Modifier.size(36.dp))
                Column(Modifier.padding(start=8.dp)) {
                    Name(post.author,post.identity,false,bright=true)
                    val at=if(post.time>0) stamp.format(Instant.ofEpochMilli(post.time)) else ""
                    Text(at+if(post.source.isBlank()) "" else "  来自 "+plain(post.source),
                        color=Muted,fontSize=11.sp,lineHeight=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(7.dp))
            Rich(post.html,home,body=true,modifier=Modifier.combinedClickable(onClick={},onLongClick=copy),singleVideo=post.singleVideo,place=post.place)
            MediaPanel(post,true,preview,home::play)
            FeatureCard(home,post)
        }
        post.repost?.let { original ->
            val quote=remember(post.id,original.id) { CardSite(post.id,"quote-"+original.id) }
            QuoteBlock(Modifier.cardSource(quote),open={home.showPost(original,origin=quote.origin())}) {
                Rich(original.html,home,prefix="@${original.author}: ",body=true,prefixUid=original.authorId,singleVideo=original.singleVideo,place=original.place)
                Text("转发${original.shares} | 评论${original.comments} | 点赞${original.likes}",
                    color=Muted,fontSize=12.sp,modifier=Modifier.padding(top=4.dp))
                MediaPanel(original,true,preview,home::play)
                FeatureCard(home,original)
            }
        }
        model.bodyError?.let { msg ->
            Text(msg,Modifier.fillMaxWidth().clickable {model.reloadBody()}.padding(horizontal=16.dp,vertical=6.dp),
                color=Aqua,fontSize=12.sp)
        }
    }
}

@Composable private fun Name(name: String,identity:Identity,author: Boolean,fan:FanBadge?=null,bright: Boolean=false) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f,fill=false),color=if(bright) Strong else Ink,fontSize=14.sp,
            lineHeight=19.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        IdentityBadges(identity,fan,author)
    }
}


@Composable private fun CommentBody(row:Entry,model:DetailModel,home:HomeModel,modifier:Modifier,
                                    prefix:String="",parentId:String=row.id) {
    val more=row.expansion
    val preview=prefix.isNotEmpty()
    Rich(more?.preview ?: row.text,home,modifier,prefix=prefix,prefixUid=if(preview) row.uid else "",
        maxLines=if(preview && more!=null) 3 else Int.MAX_VALUE)
    if(more==null) return
    val loading=row.id in model.expanding
    val failed=row.id in model.expansionFailed
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(when { loading -> "加载中…"; failed -> "重试全文"; else -> "全文" },
            Modifier.clickable(enabled=!loading) { model.expandComment(row) }.padding(top=6.dp,bottom=6.dp,end=16.dp),
            color=TealText,fontSize=14.sp)
        if(failed) Text("在网页查看",Modifier.clickable {
            val target=readingTarget(more.href,"")
            if(target is ReadingTarget.Web && target.local && target.href.isNotEmpty())
                home.followLink(target)
            else home.open("detail/${model.post.id}?cid=$parentId","评论详情")
        }.padding(vertical=6.dp),color=TealText,fontSize=14.sp)
    }
}

@Composable private fun Interaction(
    row: Entry, model: DetailModel, home: HomeModel, section: Section, highlighted: Boolean,
    modifier: Modifier=Modifier, root: Boolean=false, onClick: (androidx.compose.ui.geometry.Rect?)->Unit, more: (androidx.compose.ui.geometry.Rect?)->Unit, viewPost: ()->Unit={}, preview: (Preview)->Unit
) {
    val rowBounds=remember(row.id) {MotionSite()}
    val bg=CardBg
    val accent=Accent
    val tint = remember(bg,accent) { androidx.compose.animation.Animatable(if(highlighted) androidx.compose.ui.graphics.lerp(bg,accent,.48f) else bg) }
    LaunchedEffect(highlighted) { if(highlighted) { delay(1150); tint.animateTo(bg,tween(650)) } }
    Row(modifier.fillMaxWidth().track(rowBounds).background(tint.value).combinedClickable(onClick={onClick(rowBounds.frame())},onLongClick={more(rowBounds.frame())})
        .padding(start=16.dp,end=16.dp,top=10.dp)) {
        AuthorAvatar(home,row.uid,row.name,row.avatar,Modifier.size(36.dp))
        Column(Modifier.weight(1f).padding(start=8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Name(row.name,row.identity,row.uid.isNotBlank() && row.uid == model.post.authorId,row.fan)
                    val place = plain(row.source)
                    if (row.created > 0 || place.isNotEmpty()) {
                        Text(date(row.created)+when {
                            place.isEmpty() -> ""
                            place.startsWith("来自") || place.startsWith("发布于") -> " $place"
                            else -> " 来自 $place"
                        },fontSize=11.sp,lineHeight=16.sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                if (section == Section.COMMENT || section == Section.CHILD) {
                    // Reserve the full touch target so it can't extend over the last badge.
                    Row(Modifier.height(29.dp).widthIn(min=48.dp).likeAction(!model.pending && !model.updating) {model.heart(row)}
                        .padding(start=10.dp),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically) {
                        if (row.likes>0) Text("${row.likes} ",fontSize=13.sp,color=Muted)
                        Icon(if(row.liked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                            "赞评论",Modifier.size(17.dp),tint=if(row.liked) Color(0xffef6464) else Muted)
                    }
                }
            }
            if (row.text.isNotEmpty() || row.expansion!=null) CommentBody(row,model,home,Modifier.padding(top=4.dp))
            val site=remember { MotionSite() }
            if (row.photo.isNotBlank() && LocalPrefs.current[Option.SHOW_COMMENT_PHOTO]) AsyncImage(if(originalQuality("commentQuality",false)) row.fullPhoto.ifEmpty { row.photo } else row.photo,"评论配图",Modifier.padding(top=5.dp).size(112.dp)
                .background(Tile).track(site).clickable { preview(Preview(listOf(row.fullPhoto),0,listOf(row.photo),site.single())) },
                contentScale=ContentScale.Crop)
            if (root) Text("查看原微博",color=TealText,fontSize=14.sp,modifier=Modifier.clickable(onClick=viewPost)
                .padding(vertical=7.dp))
            if (section == Section.COMMENT && row.replyCount > 0) {
                Column(Modifier.padding(top=6.dp).fillMaxWidth().background(Tile)
                    .clickable { model.showReplies(row,source=rowBounds.frame()) }.padding(horizontal=8.dp,vertical=6.dp)) {
                    row.replies.filterNot(LocalVisibility.current::hide).take(2).forEach { child ->
                        val author=if(child.uid.isNotBlank() && child.uid==model.post.authorId) " 博主" else ""
                        val reply=model.resolved(child)
                        val modifier=Modifier.fillMaxWidth().clickable {model.showReplies(row,reply,rowBounds.frame())}
                        val prefix=child.name+author+" : "
                        if(child.expansion==null) Rich(child.text,home,modifier,prefix=prefix,prefixUid=child.uid,maxLines=3)
                        else CommentBody(reply,model,home,modifier,prefix,row.id)
                    }
                    if (row.replyCount>minOf(2,row.replies.size))
                        Text("共${row.replyCount}条回复  ›",fontSize=13.sp,color=TealText)
                }
            }
            Spacer(Modifier.height(if(root) 12.dp else 9.dp))
            if (!root) HorizontalDivider(color=Back)
        }
    }
}

