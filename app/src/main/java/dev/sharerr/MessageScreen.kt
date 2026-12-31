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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable internal fun Counter(n: Int,modifier: Modifier=Modifier) {
    if(n<=0) return
    Box(modifier.defaultMinSize(18.dp,18.dp).background(Color(0xffe14a44),CircleShape)
        .padding(horizontal=4.dp),contentAlignment=Alignment.Center) {
        Text(if(n>99) "99+" else n.toString(),fontSize=11.sp,lineHeight=14.sp,color=Color.White)
    }
}

@Composable private fun Category(label: String, icon: ImageVector, count: Int, click: ()->Unit) {
    Row(Modifier.fillMaxWidth().height(68.dp).clickable(onClick=click).padding(horizontal=16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(Accent,CircleShape),contentAlignment=Alignment.Center) {
            Icon(icon,null,tint=Color.White,modifier=Modifier.size(28.dp))
        }
        Text(label,Modifier.weight(1f).padding(start=8.dp),fontSize=16.sp,lineHeight=22.sp,color=Strong,maxLines=1,overflow=TextOverflow.Ellipsis)
        Counter(count)
    }
}

@Composable internal fun MessageHome(home: HomeModel, center: MessageCenter, modifier: Modifier, drawer: ()->Unit) {
    val options=center.options
    var mode by remember {mutableStateOf("消息")}
    val groups=mode=="群聊列表"
    val list=if(groups) center.rooms else center.chats
    LaunchedEffect(center,groups) { if(groups) center.fetchRooms() }
    var popup by remember {mutableStateOf<InboxItem?>(null)}
    popup?.let { ChatOptions(home,it) {popup=null} }
    val prefs=LocalPrefs.current
    val unread=center.unread.filtered(prefs)
    val subscriptions=center.chats.rows.filter { options?.subscribed(it)==true && !options.removed(it) }
    val folded=prefs[Option.FOLD_SUBSCRIPTIONS]
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val query=search.trim()
    val focus=remember { FocusRequester() }
    fun endSearch() { searching=false; search="" }
    fun startSearch() { searching=true; list.list.requestScrollToItem(0) }
    fun refresh() { if(groups) center.fetchRooms() else center.fetch(InboxKind.CHATS); if(prefs[Option.UNREAD]) center.poll() }
    // The pager may compose this page during a cancelled swipe. Only selecting the tab
    // starts the first request after a tap or a committed page change.
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(56.dp).background(Toolbar).padding(horizontal=4.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if (searching) ToolIcon(Icons.AutoMirrored.Filled.ArrowBack,"结束搜索",::endSearch)
            else ToolIcon(Icons.Default.Menu,"打开侧栏",drawer)
            Box {
                Row(Modifier.fillMaxHeight().clickable { menu=true }.padding(start=8.dp,end=16.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text("消息",color=BarText,fontSize=18.sp,lineHeight=24.sp)
                    Icon(Icons.Default.CleaningServices,"消息选项",Modifier.size(18.dp),tint=BarText)
                }
                DropdownMenu(menu,{menu=false}) {
                    DropdownMenuItem(text={Text("核对微博未读")},onClick={menu=false;home.receipts()})
                    DropdownMenuItem(text={Text("清除本地未读提示")},onClick={menu=false;center.dismiss()})
                    DropdownMenuItem(text={Text("我发出的评论")},onClick={menu=false;home.notice(InboxKind.SENT)})
                    DropdownMenuItem(text={Text("我点过的赞")},onClick={menu=false;home.library(Shelf.LIKES)})
                    DropdownMenuItem(text={Text("新关注")},onClick={
                        menu=false;center.seenFollows();home.library(Shelf.FANS,center.account.uid,"我的粉丝")
                    })
                    for(label in listOf("消息","群聊列表","订阅消息","已屏蔽和删除的会话")) if(label!=mode)
                        DropdownMenuItem(text={Text(label)},onClick={menu=false;mode=label;if(label!="群聊列表") center.chats.list.requestScrollToItem(0)})
                    DropdownMenuItem(text={Text("消息设置")},onClick={menu=false;home.settingsPage=SettingsPage.MESSAGES})
                    DropdownMenuItem(text={Text("在微博网页版打开")},onClick={menu=false;home.open("message","消息")})
                }
            }
            Spacer(Modifier.weight(1f))
            ToolIcon(Icons.Default.Edit,"发微博") { home.writePost() }
            ToolIcon(Icons.Default.Search,"搜索消息",::startSearch)
        }
        PullToRefreshBox(list.loading && list.loaded && !list.list.canScrollBackward,::refresh,
            modifier=Modifier.weight(1f).fillMaxWidth().background(CardBg)) {
            LazyColumn(state=list.list,modifier=Modifier.fillMaxSize()) {
                item("search") {
                    Box(Modifier.padding(start=16.dp,end=16.dp,top=12.dp,bottom=8.dp)
                        .fillMaxWidth().height(32.dp).clip(CircleShape)
                        .background(if(LocalPalette.current.night) Color.Black.copy(.55f) else Back),
                        contentAlignment=Alignment.Center) {
                        if (searching) {
                            LaunchedEffect(Unit) { focus.requestFocus() }
                            BasicTextField(search,{search=it},Modifier.fillMaxWidth().padding(horizontal=13.dp).focusRequester(focus),
                                singleLine=true,textStyle=TextStyle(color=Strong,fontSize=13.sp,lineHeight=18.sp),cursorBrush=SolidColor(Aqua),
                                decorationBox={ content ->
                                    if(search.isBlank()) Text("搜索已加载的私信",fontSize=13.sp,lineHeight=18.sp,color=Muted)
                                    content()
                                })
                        } else Row(Modifier.fillMaxSize().clickable(onClick=::startSearch),horizontalArrangement=Arrangement.Center,
                            verticalAlignment=Alignment.CenterVertically) {
                            Icon(Icons.Default.Search,null,Modifier.size(16.dp),tint=Ink)
                            Text("搜索",color=Ink,fontSize=13.sp,lineHeight=18.sp)
                        }
                    }
                }
                if(mode!="消息") item("scope") {
                    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(mode,Modifier.weight(1f),color=Aqua,fontSize=15.sp)
                        TextButton(onClick={mode="消息"}) {Text("全部会话")}
                    }
                    if(mode=="订阅消息") Text("长按会话可移回普通私信或屏蔽。分类仅保存在本机。",Modifier.padding(12.dp),fontSize=12.sp,color=Muted)
                    if(mode=="已屏蔽和删除的会话") Text("本机屏蔽只影响列表，微博返回的总未读数仍会包含这些会话。长按可恢复。",Modifier.padding(12.dp),fontSize=12.sp,color=Muted)
                }
                if (!searching && mode=="消息") item("actions") {
                    Category("@我的微博和评论",Icons.Default.AlternateEmail,unread.mentions) {
                        home.notice(if(unread[InboxKind.MENTION]==0 && unread[InboxKind.MENTION_COMMENT]>0)
                            InboxKind.MENTION_COMMENT else InboxKind.MENTION)
                    }
                    Category("收到的评论",Icons.Default.Sms,unread[InboxKind.COMMENTS]) { home.notice(InboxKind.COMMENTS) }
                    Category("收到的赞",Icons.Default.Favorite,unread[InboxKind.LIKES]) { home.notice(InboxKind.LIKES) }
                    if(unread.includeFollows && unread.follows>0) Category("新关注",Icons.Default.PersonAdd,unread.follows) {
                        center.seenFollows();home.library(Shelf.FANS,center.account.uid,"我的粉丝")
                    }
                    if(center.countError && prefs[Option.UNREAD]) Text("未读数更新失败，点此重试",
                        Modifier.fillMaxWidth().clickable { center.poll() }.padding(16.dp),color=Muted,fontSize=13.sp)
                }
                if(!searching && (groups || mode=="消息")) item("group-notifications") {
                    Category("群通知",Icons.Default.People,0,home::groupNotifications)
                }
                if(!searching && mode=="消息" && folded && subscriptions.isNotEmpty()) item("subscriptions") {
                    Category("订阅消息",Icons.Default.Mail,if(prefs[Option.UNREAD] && prefs[Option.DIRECT])
                        subscriptions.sumOf {it.unread} else 0) {mode="订阅消息";list.list.requestScrollToItem(0)}
                }
                val source=when {
                    !groups -> list.rows
                    !list.loaded && list.error!=null -> center.chats.rows.filter { it.peer?.group==true }
                    else -> groupDirectory(list.rows,center.chats.rows)
                }
                val results=source.filter {
                    val removed=options?.removed(it)==true
                    val include=when(mode) {
                        "消息" -> !removed && (!folded || searching || options?.subscribed(it)!=true)
                        "订阅消息" -> !removed && options?.subscribed(it)==true
                        "群聊列表" -> it.peer?.group==true && !removed
                        else -> removed
                    }
                    include && (query.isEmpty() || it.actor.name.contains(query,true) || plain(it.actor.text).contains(query,true))
                }.sortedByDescending {it.key in options?.pinned.orEmpty()}
                items(results,key={it.key}) { row -> ConversationRow(home,row) {popup=row} }
                if(!searching && mode=="消息") item("strangers") {
                    Category("未关注人消息",Icons.Default.PersonOutline,unread[InboxKind.STRANGERS]) { home.notice(InboxKind.STRANGERS) }
                }
                item("more") {
                    InboxFooter(home,center,list,when {
                        searching -> "没有匹配的会话"
                        groups -> "暂无已加入的群聊"
                        mode=="订阅消息" -> "暂无订阅消息，长按私信可移入"
                        else -> "暂无私信"
                    },results.isEmpty())
                }
            }
        }
    }
    val active=LocalForeground.current
    WhileReading(center,active && home.homeTab=="消息" && home.current==null && home.page==null &&
        !searching && mode=="消息" && list.loaded,20_000,immediate=false) {
        if(!list.list.isScrollInProgress && !list.list.canScrollBackward) center.fetch(InboxKind.CHATS,background=true)
    }
    BackHandler(active && mode!="消息") {mode="消息";center.chats.list.requestScrollToItem(0)}
    BackHandler(active && searching) { endSearch() }
}

@Composable private fun ConversationRow(home: HomeModel,item: InboxItem,options:(()->Unit)?=null) {
    val peer=item.peer ?: return
    val a=item.actor
    val site=remember(item.key) {MotionSite()}
    val pinned=item.key in home.conversations?.pinned.orEmpty()
    Row(Modifier.fillMaxWidth().height(68.dp).track(site).background(if(pinned) Tile else Color.Transparent)
        .combinedClickable(onClick={home.chat(peer,site.frame())},onLongClick=options).padding(horizontal=16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        if(peer.group) Avatar(a.avatar,a.name,Modifier.size(48.dp))
        else AuthorAvatar(home,a.uid,a.name,a.avatar,Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(start=8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(a.name,Modifier.weight(1f),color=Strong,fontSize=15.sp,lineHeight=21.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(a.created>0) Text(date(a.created),color=Muted,fontSize=11.sp,lineHeight=16.sp)
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(plain(a.text),Modifier.weight(1f),fontSize=13.sp,lineHeight=18.sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
                if (LocalPrefs.current[Option.UNREAD] && LocalPrefs.current[Option.DIRECT]) Counter(item.unread)
            }
        }
    }
}

@Composable private fun InboxFooter(home: HomeModel,center: MessageCenter,list: InboxList,empty: String,noRows: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical=20.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        if(noRows && list.loaded && !list.loading && list.error==null) Text(empty,color=Muted,fontSize=13.sp,lineHeight=18.sp)
        when {
            list.loading -> CircularProgressIndicator(Modifier.size(23.dp),color=Accent,strokeWidth=2.dp)
            list.error!=null -> {
                Text(list.error.orEmpty(),color=Muted,fontSize=13.sp,lineHeight=18.sp)
                Row {
                    TextButton(onClick={ if(list===center.rooms) center.fetchRooms() else center.fetch(list.kind,list.retryOlder) }) { Text("重试") }
                    TextButton(onClick={ home.open("message/"+list.kind.web,list.kind.label) }) { Text("网页版") }
                }
            }
            list.loaded && list.next!=0 -> TextButton(onClick={center.fetch(list.kind,true)}) { Text("加载更多") }
        }
    }
}

@Composable internal fun NoticeScreen(home: HomeModel,dest: NoticeDestination) {
    val center=dest.center
    val tabs=dest.categories
    val pager=rememberPagerState(tabs.indexOf(dest.selected)) { tabs.size }
    val scope=rememberCoroutineScope()
    val counts=center.unread.filtered(LocalPrefs.current)
    var gallery by remember { mutableStateOf<Preview?>(null) }
    val visibility=LocalVisibility.current
    val activated=remember { mutableSetOf<InboxKind>() }
    LaunchedEffect(pager.settledPage) {
        val selected=tabs[pager.settledPage]
        dest.selected=selected
        if (activated.add(selected) && (!center.lists.getValue(selected).loaded || center.unread[selected]>0 || center.server[selected]>0))
            center.fetch(selected)
    }
    Column(Modifier.fillMaxSize()) {
        TitleBar(if(tabs.size==1) tabs[0].label else "消息",LocalExit.current) {
            ToolIcon(Icons.Default.Refresh,"刷新") { center.fetch(dest.selected) }
            ToolIcon(Icons.Default.Settings,"消息设置") { home.settingsPage=SettingsPage.MESSAGES }
        }
        if (tabs.size>1) Row(Modifier.fillMaxWidth().height(46.dp).background(Toolbar)) {
            tabs.forEachIndexed { index,kind ->
                val chosen=pager.currentPage==index
                Box(Modifier.fillMaxHeight().weight(1f).clickable {
                    if(chosen) center.lists.getValue(kind).list.requestScrollToItem(0)
                    else scope.launch { pager.animateScrollToPage(index) }
                },contentAlignment=Alignment.Center) {
                    Text(kind.label,fontSize=13.sp,lineHeight=18.sp,color=if(chosen) BarText else BarText.copy(.64f),maxLines=1)
                    Counter(counts[kind],Modifier.align(Alignment.TopEnd))
                    if(chosen) Box(Modifier.fillMaxWidth(.78f).height(2.dp).align(Alignment.BottomCenter)
                        .background(if(LocalPalette.current.night) Accent else BarText))
                }
            }
        }
        HorizontalPager(pager,Modifier.weight(1f)) { i ->
            val kind=tabs[i]
            val list=center.lists.getValue(kind)
            val rows=remember(list.rows,visibility) { list.rows.filterNot {
                !kind.conversations && visibility.hide(it.actor)
            } }
            PullToRefreshBox(list.loading && list.loaded && !list.list.canScrollBackward,
                {center.fetch(kind)},modifier=Modifier.fillMaxSize()) {
                LazyColumn(state=list.list,modifier=Modifier.fillMaxSize()) {
                    itemsIndexed(rows,key={ _,row -> row.key }) { index,row ->
                        when {
                            row.peer!=null -> Box(Modifier.background(CardBg)) { ConversationRow(home,row) }
                            kind==InboxKind.MENTION && row.post!=null -> Column(Modifier.padding(if(LocalPrefs.current[Option.CARDS]) 10.dp else 0.dp)) {
                                if(rows.getOrNull(index-1)?.post!=null) PostSeparator()
                                TimelineCard(home,row.post) { gallery=it }
                            }
                            else -> ActivityRow(home,kind,row) { gallery=it }
                        }
                    }
                    item { InboxFooter(home,center,list,"暂无${kind.label}",rows.isEmpty()) }
                }
            }
        }
    }
    gallery?.let { Gallery(it) { gallery=null } }
}

@Composable private fun ActivityRow(home: HomeModel,kind: InboxKind,row: InboxItem,preview: (Preview)->Unit) {
    val a=row.actor
    val post=row.post
    val like=kind==InboxKind.LIKES
    val card=remember(row.key,post?.id) { CardSite(post?.id.orEmpty(),"notice-"+row.key) }
    fun open() {
        if (post!=null) home.showPost(post,origin=card.origin())
        else home.open("message/"+kind.web,kind.label)
    }
    Column(Modifier.fillMaxWidth().padding(top=1.dp).cardSource(card).background(CardBg).clickable { open() }.padding(14.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            AuthorAvatar(home,a.uid,a.name,a.avatar,Modifier.size(40.dp))
            Column(Modifier.weight(1f).padding(start=9.dp)) {
                Text(a.name,fontSize=14.sp,lineHeight=20.sp,color=Strong,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(listOf(date(a.created),plain(a.source)).filter(String::isNotBlank).joinToString("  "),
                    fontSize=11.sp,lineHeight=16.sp,color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if (!like && kind!=InboxKind.SENT && post!=null) TextButton(onClick={
                home.showPost(post,origin=card.origin())
                home.detail?.compose(Draft(Section.CHILD,a),origin=card.origin()?.visible)
            }) { Text("回复") }
        }
        Text(if(like) "赞了你的微博" else plain(a.text),Modifier.padding(top=9.dp),fontSize=(LocalPrefs.current.font-1).coerceAtLeast(12).sp,
            lineHeight=(LocalPrefs.current.font+6).sp,color=Ink)
        if(a.photo.isNotBlank() && LocalPrefs.current[Option.SHOW_COMMENT_PHOTO])
            SmallPhoto(a.photo,a.fullPhoto,preview)
        if(post!=null) Row(Modifier.fillMaxWidth().padding(top=8.dp).background(Tile,RoundedCornerShape(3.dp)),
            verticalAlignment=Alignment.CenterVertically) {
            post.media.firstOrNull()?.let { part ->
                AsyncImage(part.small,null,Modifier.size(62.dp),contentScale=ContentScale.Crop)
            }
            Text("@${post.author}  ${plain(post.html)}",Modifier.padding(10.dp),fontSize=13.sp,lineHeight=18.sp,color=Ink,
                maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun SmallPhoto(small: String,full: String,preview: (Preview)->Unit,hold:(()->Unit)?=null) {
    val site=remember { MotionSite() }
    AsyncImage(small,"消息图片",Modifier.size(116.dp).track(site).clip(RoundedCornerShape(5.dp))
        .combinedClickable(onLongClick=hold,onClick={ preview(Preview(listOf(full),0,listOf(small),site.single())) }),contentScale=ContentScale.Crop)
}

@Composable private fun SharedMessage(home:HomeModel,card:ChatShare,hold:()->Unit) {
    val target=remember(card) { card.target } ?: return
    val summary=remember(card) { plain(card.summary).ifBlank { card.url } }
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp).clip(RoundedCornerShape(10.dp)).background(CardBg)
        .combinedClickable(onClick={home.followLink(target)},onLongClick=hold).padding(10.dp),
        verticalAlignment=Alignment.CenterVertically) {
        if(card.cover.isNotBlank()) {
            AsyncImage(card.cover,null,Modifier.size(58.dp).clip(RoundedCornerShape(6.dp)),contentScale=ContentScale.Crop)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(card.title,color=Aqua,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(summary,color=Ink,fontSize=13.sp,lineHeight=18.sp,maxLines=4,overflow=TextOverflow.Ellipsis)
            if(target is ReadingTarget.Web && !target.local && summary!=card.url)
                Text(java.net.URI(target.href).host.orEmpty(),color=Muted,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun ChatPhotos(photos:List<ChatPicture>,preview:(Preview)->Unit,hold:()->Unit) {
    val sites=remember(photos) { photos.map { MotionSite() } }
    val cols=if(photos.size<=2 || photos.size==4) 2 else 3
    for(row in photos.indices.chunked(cols)) {
        Row(Modifier.padding(vertical=2.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            for(i in row) {
                val picture=photos[i]
                var failed by remember(picture) { mutableStateOf(false) }
                val size=if(photos.size==1) Modifier.size(148.dp) else Modifier.weight(1f).aspectRatio(1f)
                Box(size.track(sites[i]).clip(RoundedCornerShape(6.dp)).background(Tile)
                    .combinedClickable(onLongClick=hold,onClick={
                        preview(Preview(photos.map { it.original },i,photos.map { it.small },
                            sites.mapIndexedNotNull { index,site -> site.frame()?.let { index to it } }.toMap(),batch=photos.size>1))
                    }),contentAlignment=Alignment.Center) {
                    if(failed) Text("查看原图",fontSize=12.sp,color=Aqua)
                    else AsyncImage(picture.small,if(photos.size==1) "消息图片" else "消息图片 ${i+1}",
                        Modifier.fillMaxSize(),contentScale=ContentScale.Crop,onError={failed=true})
                }
            }
            if(photos.size>1) repeat(cols-row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable internal fun ChatScreen(home: HomeModel,chat: ChatModel) {
    var gallery by remember { mutableStateOf<Preview?>(null) }
    var menu by remember { mutableStateOf(false) }
    val peer=chat.peer
    var quit by remember {mutableStateOf(false)}
    if(quit) ConfirmAction("退出群聊","确定退出「"+chat.title+"」？此操作会改变微博上的群成员关系。",{quit=false}) {
        home.applyChange("quit-"+peer.key,Submission("/api/groupchat/quite",mapOf("gid" to peer.id))) {
            home.messages?.leftGroup(peer)
            if(home.current===chat) home.closePost()
            home.messages?.fetch(InboxKind.CHATS)
            home.notify("已退出群聊")
        }
    }
    var actions by remember(chat) { mutableStateOf<ChatLine?>(null) }
    var withdraw by remember(chat) { mutableStateOf<ChatLine?>(null) }
    val context=androidx.compose.ui.platform.LocalContext.current
    val composer=remember { FocusRequester() }
    val enterSends=LocalPrefs.current[Option.ENTER_SEND]
    var faces by remember(chat) { mutableStateOf(false) }
    val keyboard=LocalSoftwareKeyboardController.current
    BackHandler(faces) { faces=false }
    val canSend=(chat.text.isNotBlank() || chat.photo!=null) && chat.loaded && !chat.sending
    fun sendNow() {
        // Read the live draft in ChatModel. The IME can commit text and
        // invoke Send before Compose has recomputed the button state.
        if(home.current===chat && home.page==null) chat.send()
    }
    actions?.let { line ->
        ActionListDialog({actions=null}) {
            ActionListItem("引用回复",!chat.sending) {
                actions=null
                faces=false
                chat.reply=line
                composer.requestFocus()
            }
            if(peer.group && line.name.isNotBlank() && line.uid!=chat.account.uid) ActionListItem("提及 @"+line.name,!chat.sending) {
                actions=null
                chat.mention(line.name)
                composer.requestFocus()
            }
            if(line.readable.isNotBlank()) ActionListItem("复制") {
                actions=null
                context.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("消息",line.readable))
                if(android.os.Build.VERSION.SDK_INT<33) home.notify("已复制")
            }
            if(chat.canRecall(line)) ActionListItem("撤回",chat.recalling==null) { actions=null;withdraw=line }
        }
    }
    withdraw?.let { line ->
        ConfirmAction("撤回消息","确定撤回这条消息？\n"+line.readable.ifBlank { "[图片]" }.take(100),{withdraw=null}) {
            chat.recall(line)
        }
    }
    LaunchedEffect(chat.recallNotice) {
        chat.recallNotice?.let { home.notify(it);chat.recallNotice=null }
    }
    val rows=chat.rows
    val boundary=remember(rows,chat.readBoundary) { rows.indexOfFirst {it.id==chat.readBoundary} }
    val active=LocalForeground.current
    LaunchedEffect(active,chat.selectedLine) {
        val id=chat.selectedLine
        if(active && id.isNotBlank()) {
            kotlinx.coroutines.delay(2200)
            chat.clearSelection(id)
        }
    }
    val picker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { if(it!=null && !chat.sending) chat.photo=it }
    WhileReading(chat,active && home.current===chat && chat.loaded && home.page==null && gallery==null && !chat.locating,4_000,immediate=false) {
        if (chat.loaded && !chat.sending) chat.fetch(automatic=true)
    }
    LaunchedEffect(chat.goToLatest) {
        if(chat.goToLatest>0 && chat.selectedLine.isEmpty()) {
            chat.list.scrollToItem(0)
            chat.goToLatest=0
        }
    }
    Column(Modifier.fillMaxSize()) {
        TitleBar(chat.title,LocalExit.current) {
            ToolIcon(Icons.Default.Search,"查找聊天记录") { home.chatTools(chat) }
            ToolIcon(Icons.Default.Refresh,"刷新会话") { chat.fetch() }
            Box {
                ToolIcon(Icons.Default.MoreVert,"会话选项") { menu=true }
                DropdownMenu(menu,{menu=false}) {
                    if(chat.hasReadMarker && boundary!=0) DropdownMenuItem(text={Text("回到上次阅读位置")},onClick={menu=false;chat.showReadMarker()})
                    if(peer.group) {
                        DropdownMenuItem(text={Text("群资料")},onClick={menu=false;home.showChatGroup(ChatGroupLink(peer.id,chat.title))})
                        DropdownMenuItem(text={Text("群成员")},onClick={menu=false;home.chatTools(chat,true)})
                        DropdownMenuItem(text={Text("退出群聊")},onClick={menu=false;quit=true})
                    }
                    if(!peer.group) DropdownMenuItem(text={Text("查看个人主页")},onClick={
                        menu=false;home.showPerson(peer.id,peer.name,peer.face)
                    })
                    DropdownMenuItem(text={Text("在微博网页版打开")},onClick={menu=false;home.open(peer.web,"私信")})
                }
            }
        }
        if(chat.locating) LinearProgressIndicator(Modifier.fillMaxWidth())
        val away by remember(chat) { derivedStateOf { chat.list.canScrollBackward } }
        LaunchedEffect(chat,away) { if(!away) chat.atLatest() }
        Box(Modifier.fillMaxWidth().weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(),state=chat.list,reverseLayout=true,
            contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp)) {
            itemsIndexed(rows,key={_,m->m.id}) { i,m ->
                val mine=m.uid==chat.account.uid
                val previous=rows.getOrNull(i+1)
                if(previous==null || m.time-previous.time>=300000)
                    Box(Modifier.fillMaxWidth().padding(vertical=10.dp),contentAlignment=Alignment.Center) {
                        Text(date(m.time),fontSize=11.sp,lineHeight=16.sp,color=Muted)
                    }
                val highlight by androidx.compose.animation.animateColorAsState(
                    if(chat.selectedLine==m.id) Accent.copy(alpha=.2f) else Color.Transparent,
                    label="消息定位")
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(highlight).padding(vertical=7.dp),
                    horizontalArrangement=if(mine) Arrangement.End else Arrangement.Start) {
                    if(!mine) AuthorAvatar(home,m.uid,m.name.ifEmpty {peer.name},m.face.ifEmpty {peer.face},Modifier.size(40.dp))
                    Column(Modifier.padding(horizontal=10.dp).fillMaxWidth(.74f),
                        horizontalAlignment=if(mine) Alignment.End else Alignment.Start) {
                        if(peer.group && !mine) {
                            val member=chat.roster[m.uid]
                            val name=member?.nick?.takeIf { it.isNotBlank() } ?: m.name.ifBlank { m.uid }
                            val label=member?.role?.takeIf { it.isNotBlank() }?.let { "$it · $name" } ?: name
                            Text(label,Modifier.combinedClickable(
                            onClick={if(m.uid.matches(digits)) home.showPerson(m.uid,m.name,m.face)},
                            onLongClick={chat.mention(m.name);composer.requestFocus()}).padding(bottom=4.dp),
                            color=Muted,fontSize=12.sp,lineHeight=16.sp)
                        }
                        m.quoteBlock?.let { quote ->
                            val original=if(quote.id.isEmpty()) null else chat.rows.find {it.id==quote.id}
                            Row(Modifier.padding(bottom=4.dp).clip(RoundedCornerShape(6.dp)).background(Tile)
                                .combinedClickable(onClick={chat.followQuote(m)},onLongClick={actions=m})
                                .height(IntrinsicSize.Min).padding(horizontal=9.dp,vertical=7.dp)) {
                                Spacer(Modifier.width(3.dp).fillMaxHeight().background(Accent))
                                Text(original?.quote() ?: quote.label,Modifier.padding(start=7.dp),fontSize=13.sp,
                                    lineHeight=18.sp,color=Ink,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                        }
                        if(m.photo.isNotBlank()) ChatPhotos(m.pictures,{gallery=it},{actions=m})
                        for(card in m.shares) SharedMessage(home,card) { actions=m }
                        if(m.messageBody.isNotBlank() || m.photo.isBlank() && m.shares.isEmpty() && m.quoteBlock==null) Box(Modifier.clip(RoundedCornerShape(8.dp))
                            .background(if(mine) Accent else CardBg)
                            .combinedClickable(onLongClick={actions=m},onClick={
                                if(m.text.isBlank()) home.open(peer.web,"私信")
                            }).padding(horizontal=12.dp,vertical=10.dp)) {
                            Rich(m.messageBody.ifBlank { "在微博查看附件" }.replace("\n","<br>"),home,mine=mine,chat=true)
                        }
                    }
                    if(mine) AuthorAvatar(home,m.uid,chat.account.name,chat.account.avatar,Modifier.size(40.dp))
                }
                if(i==boundary && i>0) Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f),color=Tile)
                    Text("上次读到这里 · ${i} 条新消息",Modifier.padding(horizontal=12.dp),color=Muted,fontSize=11.sp)
                    HorizontalDivider(Modifier.weight(1f),color=Tile)
                }
            }
            item("older") {
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                    when {
                        chat.loading && !chat.loaded -> CircularProgressIndicator(Modifier.size(24.dp))
                        chat.loaded && chat.rows.isEmpty() -> Text(if(peer.group) "暂无群消息" else "暂无私信",color=Muted)
                        chat.more && chat.loaded -> TextButton(enabled=!chat.loading,onClick={chat.fetch(true)}) {Text("查看更早的消息")}
                    }
                }
            }
        }
        if(away && (chat.pendingMessages>0 || chat.list.firstVisibleItemIndex>2))
            FilledTonalButton(onClick={chat.goToLatest++;chat.clearSelection(chat.selectedLine)},
                modifier=Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                Text(if(chat.pendingMessages>0) "${chat.pendingMessages} 条新消息 ↓" else "回到最新 ↓")
            }
        }
        chat.error?.let {
            Row(Modifier.fillMaxWidth().padding(start=14.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(it,Modifier.weight(1f),color=Muted,fontSize=13.sp)
                TextButton(onClick=chat::retry) { Text("重试") }
                TextButton(onClick={home.open(peer.web,"私信")}) { Text("网页版") }
            }
        }
        chat.reply?.let { line ->
            Row(Modifier.fillMaxWidth().background(Tile).padding(start=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("引用将作为文字发送  "+line.quote(),Modifier.weight(1f).clickable {chat.locate(line.id)},
                    color=Ink,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                IconButton(enabled=!chat.sending,onClick={chat.reply=null}) { Icon(Icons.Default.Close,"取消引用",tint=Muted) }
            }
        }
        chat.photo?.let { selected ->
            Row(Modifier.fillMaxWidth().background(CardBg).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                AsyncImage(selected,"待发送图片",Modifier.size(72.dp),contentScale=ContentScale.Crop)
                Text("发送给 "+chat.title,Modifier.weight(1f).padding(start=10.dp),fontSize=14.sp,color=Ink)
                IconButton(onClick={chat.photo=null},enabled=!chat.sending) { Icon(Icons.Default.Close,"移除私信图片",tint=Muted) }
            }
        }
        chat.sendError?.let { Text(it,Modifier.padding(12.dp),color=Ink,fontSize=13.sp) }
        Row(Modifier.fillMaxWidth().background(CardBg).padding(start=12.dp,top=6.dp,bottom=6.dp,end=4.dp),
            verticalAlignment=Alignment.CenterVertically) {
            IconButton(enabled=!chat.sending,onClick={picker.launch(androidx.activity.result.PickVisualMediaRequest(
                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))}) { Icon(Icons.Default.Image,if(peer.group) "选择群聊图片" else "选择私信图片",tint=Muted) }
            if(peer.group) IconButton(enabled=!chat.sending,onClick={home.chatTools(chat,true)}) {
                Icon(Icons.Default.AlternateEmail,"提及群成员",tint=Muted)
            }
            BasicTextField(chat.text,{chat.text=it},Modifier.focusRequester(composer)
                .onPreviewKeyEvent { event ->
                    if(enterSends && (event.key==Key.Enter || event.key==Key.NumPadEnter) && !event.isShiftPressed) {
                        if(event.type==KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount==0) sendNow()
                        true
                    } else false
                }.weight(1f).background(Back,RoundedCornerShape(6.dp))
                .padding(horizontal=12.dp,vertical=10.dp),maxLines=5,textStyle=TextStyle(color=Strong,fontSize=16.sp,lineHeight=22.sp),
                keyboardOptions=KeyboardOptions(imeAction=if(enterSends) ImeAction.Send else ImeAction.Default),
                keyboardActions=KeyboardActions(onSend={if(enterSends) sendNow()}),
                cursorBrush=SolidColor(Aqua),enabled=!chat.sending,decorationBox={ content ->
                    if(chat.text.isEmpty()) Text(if(peer.group) "发群消息" else "发私信",color=Muted,fontSize=15.sp,lineHeight=22.sp)
                    content()
                })
            IconButton(onClick={
                faces=!faces
                if(faces) keyboard?.hide() else { composer.requestFocus();keyboard?.show() }
            },enabled=!chat.sending,modifier=Modifier.size(40.dp)) {
                Icon(if(faces) Icons.Default.Keyboard else Icons.Default.Face,if(faces) "显示键盘" else "聊天表情",tint=Muted)
            }
            IconButton(onClick=::sendNow,enabled=canSend) {
                if(chat.sending) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
                else Icon(Icons.AutoMirrored.Filled.Send,if(peer.group) "发送群消息" else "发送私信",tint=if(chat.text.isBlank() && chat.photo==null || !chat.loaded) Muted else Aqua)
            }
        }
        if(faces) {
            val ime=WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
            LaunchedEffect(ime) { if(ime>0) { kotlinx.coroutines.delay(350); faces=false } }
            val table=remember { readerFaces(context) }
            FaceGrid(table,remember(chat) {home.publishStore(chat.account.uid)},
                Modifier.fillMaxWidth().height(220.dp),insert={ if(!chat.sending) chat.text+=it },
                erase={
                    val value=chat.text
                    if(value.isNotEmpty() && !chat.sending) {
                        val last=value.lastIndexOf('[')
                        chat.text=if(last>=0 && value.substring(last) in table.weibo) value.take(last)
                            else value.dropLast(Character.charCount(value.codePointBefore(value.length)))
                    }
                })
        }
    }
    gallery?.let { Gallery(it) { gallery=null } }
}
