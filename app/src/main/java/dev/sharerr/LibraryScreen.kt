package dev.sharerr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.location.LocationManagerCompat
import android.os.CancellationSignal

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun LibraryScreen(home:HomeModel,m:LibraryModel) {
    val kind=m.kind
    var preview by remember { mutableStateOf<Preview?>(null) }
    var search by remember { mutableStateOf(kind==Shelf.USER_SEARCH) }
    var clear by remember { mutableStateOf(false) }
    val prefs=LocalPrefs.current
    val filter=LocalVisibility.current
    val gap=if(prefs[Option.CARDS]) 12.dp else 0.dp
    val records by remember(m,filter) { derivedStateOf { m.visible.filterNot { it is FoundPost && filter.hide(it.post) } } }
    val next by remember { derivedStateOf {
        val info=m.list.layoutInfo
        m.list.canScrollBackward && (info.visibleItemsInfo.lastOrNull()?.index ?: -1)>=info.totalItemsCount-3
    } }
    val active=LocalForeground.current
    LaunchedEffect(next,m.rows.size,active) {
        if(active && prefs[Option.PRELOAD] && next && m.more && !m.loading && m.error==null) m.fetch()
    }
    Column(Modifier.fillMaxSize()) {
        TitleBar(m.title,LocalExit.current) {
            if(kind==Shelf.FANS && m.base.uid==home.user?.uid) {
                val manage=remember {MotionSite()}
                Box(Modifier.track(manage)) {
                    ToolIcon(Icons.Default.ManageAccounts,"在微博管理粉丝") {
                        home.open("p/index?containerid=231016_-_selffans","微博粉丝管理",WebSync.LIST,manage.frame())
                    }
                }
            }
            if(kind==Shelf.LIKES && m.base.uid.isEmpty()) TextButton(onClick={ home.notice(InboxKind.SENT) }) { Text("我发出的评论",color=BarText) }
            if(kind==Shelf.TOPIC) {
                val saved=m.title in home.flags.topics
                ToolIcon(if(saved) Icons.Default.Star else Icons.Default.StarBorder,if(saved) "取消订阅话题" else "订阅话题") {
                    home.flags.bookmark(m.title,m.topicId)
                    home.notify(if(saved)"已取消本机订阅" else "已加入超话社区的本机订阅")
                }
            }
            ToolIcon(Icons.Default.Search,"在列表中搜索") {
                search=!search
                if(!search) {m.input="";if(m.keyword.isNotEmpty()) m.searchTopic()}
            }
            if(m.local) ToolIcon(Icons.Default.DeleteSweep,"清空记录") { clear=true }
            else if(kind!=Shelf.NEARBY || m.coords!=null) ToolIcon(Icons.Default.Refresh,"刷新") { m.fetch(true) }
        }
        if(kind==Shelf.SUPER && home.flags.topics.isNotEmpty()) {
            Text("本机订阅",Modifier.padding(10.dp),color=Muted,fontSize=13.sp)
            androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth()) {
                home.flags.topics.forEach { (title,id) ->
                    item { TextButton(onClick={home.library(Shelf.TOPIC,title=title,container=id)}) {Text(title)} }
                }
            }
        }
        if(kind==Shelf.TOPIC) Row(Modifier.fillMaxWidth().background(CardBg).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
            if(m.portrait.isNotBlank()) coil3.compose.AsyncImage(m.portrait,null,Modifier.padding(end=10.dp).size(48.dp))
            Text(plain(m.description).ifBlank {m.title},Modifier.weight(1f),color=Ink,maxLines=3,fontSize=14.sp,overflow=TextOverflow.Ellipsis)
            val topicSite=remember {MotionSite()}
            TextButton(modifier=Modifier.track(topicSite),onClick={home.open(m.webTopic,"话题主页",WebSync.LIST,topicSite.frame())}) {
                Text(if(m.topicId.isBlank()) "微博话题页" else "网页签到")
            }
        }
        if(search) OutlinedTextField(m.input,{m.input=it.take(120);m.list.requestScrollToItem(0)},
            singleLine=true,modifier=Modifier.fillMaxWidth().padding(10.dp),placeholder={Text(when {
                kind==Shelf.USER_SEARCH -> "在此用户的微博中查找"
                kind==Shelf.TOPIC -> "在话题内搜索"
                kind==Shelf.HISTORY -> "搜索作者或微博内容"
                kind==Shelf.VISITORS -> "搜索昵称或用户 ID"
                else -> "搜索已加载内容"
            })},trailingIcon={ if(kind==Shelf.TOPIC) TextButton(onClick=m::searchTopic) {Text("搜索")} else if(m.input.isNotBlank()) IconButton(onClick={m.input=""}) { Icon(Icons.Default.Close,"清空搜索") } })
        if(kind==Shelf.USER_SEARCH && m.input.isNotBlank() && m.more) TextButton(
            enabled=!m.loading && m.scanPages==0,modifier=Modifier.fillMaxWidth(),onClick=m::findOlder) {
            Text(if(m.scanPages>0 || m.loading)"正在搜索更早的微博…" else "向前查找更多（每次最多 4 页）")
        }
        if(kind==Shelf.NEARBY && m.coords==null) NearbyAccess(m)
        else {
            if(kind==Shelf.SPECIAL || kind==Shelf.UNREAD) {
                Text(when(kind) {
                    Shelf.SPECIAL -> "仅显示关注流中已在个人主页设为特别关注的用户"
                    else -> "按本机打开过的微博筛选，最多记住最近 2,000 条"
                },Modifier.fillMaxWidth().padding(12.dp),color=Muted,fontSize=13.sp)
            }
            PullToRefreshBox(m.loading && m.rows.isEmpty(),{m.fetch(true)},Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(),state=m.list,contentPadding=PaddingValues(gap),
                    verticalArrangement=Arrangement.spacedBy(gap)) {
                    m.base.place?.let { place -> item("place") { PlaceHeader(home,place,m.description,m.portrait) } }
                    itemsIndexed(records,key={_,row -> row.key}) { index,item ->
                        Column {
                            when(item) {
                                is FoundPost -> CompositionLocalProvider(LocalSearchHighlight provides m.input) {
                                    if(records.getOrNull(index-1) is FoundPost) PostSeparator()
                                    TimelineCard(home,item.post) { preview=it }
                                }
                                is FoundUser -> UserResult(home,item,followActions=kind==Shelf.FOLLOWS &&
                                    (m.base.uid.isBlank() || m.base.uid==m.account.uid) && item.id!=m.account.uid)
                                is FoundTopic -> Row(Modifier.fillMaxWidth().background(CardBg).clickable {
                                    home.library(Shelf.TOPIC,title=item.title,container=item.container)
                                }.padding(14.dp)) { Text(item.title,color=Aqua,fontSize=16.sp) }
                            }
                            if(m.local) Box(Modifier.fillMaxWidth().background(CardBg),contentAlignment=Alignment.CenterEnd) {
                                TextButton(onClick={m.removeHistory(item)}) { Text("移除记录",fontSize=12.sp,color=Muted) }
                            }
                        }
                    }
                    item("footer") {
                        Column(Modifier.fillMaxWidth().padding(18.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                            when {
                                !m.started || m.loading -> CircularProgressIndicator(Modifier.size(22.dp),color=Accent,strokeWidth=2.dp)
                                m.error!=null -> {
                                    Text(m.error.orEmpty(),color=Muted)
                                    TextButton(onClick={m.fetch(m.rows.isEmpty())}) { Text("重试") }
                                    if(kind==Shelf.FOLLOWS && m.base.groupId.isNotEmpty())
                                        TextButton(onClick={home.library(Shelf.FOLLOWS,m.account.uid,"我的关注")}) {
                                            Text("从关注列表设置成员")
                                        }
                                    if(kind==Shelf.FAVORITES || kind==Shelf.LIKES)
                                        TextButton(onClick={home.open("collect",kind.label)}) { Text("在微博网页版查看") }
                                }
                                else -> {
                                    if(records.isEmpty()) Text(if(m.local && !prefs[Option.BROWSE_HISTORY])
                                        "记录已关闭，可在搜索与历史中开启" else "暂无匹配内容",color=Muted)
                                    if(m.more) TextButton(onClick={m.fetch()}) { Text("加载更多") }
                                    else if(records.isNotEmpty()) Text("没有更多了",color=Muted,fontSize=13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if(clear) ConfirmAction("清空"+kind.label,"只清空当前账号在这台设备上的所选记录。",{clear=false}) {
        if(kind==Shelf.HISTORY) home.flags.clearSeen()
        m.removeHistory()
    }
    preview?.let { Gallery(it) { preview=null } }
}

@Composable internal fun ConfirmAction(title:String,message:String,close:()->Unit,confirm:()->Unit) {
    AlertDialog(onDismissRequest=close,title={Text(title)},text={Text(message,maxLines=10,overflow=TextOverflow.Ellipsis)},
        dismissButton={TextButton(onClick=close) { Text("取消") }},
        confirmButton={TextButton(onClick={ close();confirm() }) { Text("确认") }})
}

@Composable private fun NearbyAccess(m:LibraryModel) {
    val context=LocalContext.current
    var locating by remember { mutableStateOf(false) }
    val signal=remember { CancellationSignal() }
    DisposableEffect(signal) { onDispose { signal.cancel() } }
    fun locate() {
        if(context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED) {
            m.error="未取得大致位置权限"
            return
        }
        val manager=context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locating=true
        try {
            LocationManagerCompat.getCurrentLocation(manager,LocationManager.NETWORK_PROVIDER,signal,context.mainExecutor) {
                locating=false
                if(it!=null) {
                    m.coords=it.latitude to it.longitude
                    m.fetch(true)
                } else m.error="未取得大致位置，请检查系统定位开关"
            }
        } catch(_:Exception) { locating=false;m.error="定位服务不可用" }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { locate() }
    Column(Modifier.fillMaxWidth().padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Text("仅在你点击后获取一次大致位置，发给微博用于查询附近内容。离开页面后不保留坐标。",color=Ink)
        TextButton(enabled=!locating,onClick={permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)}) {
            Text(if(locating) "正在定位" else "使用大致位置查看")
        }
        m.error?.let { Text(it,color=Muted) }
    }
}
