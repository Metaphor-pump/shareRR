package dev.sharerr

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.WindowManager
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.core.graphics.drawable.toDrawable
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

class MainActivity : ComponentActivity() {
    internal var floating by mutableStateOf(false)
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode:Boolean,newConfig:android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode,newConfig)
        floating=isInPictureInPictureMode && home.movie!=null
    }
    private val home by viewModels<HomeModel>()
    private fun openLink(link: Intent) {
        if(link.action in setOf(Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE))
            SharedInput.parse(link)?.let { home.incoming=it }
        if (link.action == MessageAlerts.OPEN) home.openMessages()
        if(link.action==Intent.ACTION_VIEW && home.page==null && home.movie==null && !home.managing && home.editor==null && home.detail?.editor==null) {
            val raw=link.dataString.orEmpty()
            statusId(raw)?.let {home.openStatus(raw);return}
            when(val target=readingTarget(raw,"")) {
                is ReadingTarget.Short,is ReadingTarget.Video,is ReadingTarget.Group,is ReadingTarget.Person,is ReadingTarget.Topic -> home.followLink(target)
                else -> Unit
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openLink(intent)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        setContent {
            ReaderTheme(home.settings) {
                val palette=LocalPalette.current
                val light = !palette.night
                val whiteToolbar=palette.name=="今夜白"
                LaunchedEffect(palette.back) {
                    window.setBackgroundDrawable(palette.back.toArgb().toDrawable())
                    if(android.os.Build.VERSION.SDK_INT>=31) {
                        splashScreen.setSplashScreenTheme(when {
                            light -> R.style.AppTheme_Day
                            palette.blue -> R.style.AppTheme_Blue
                            palette.black -> R.style.AppTheme_Black
                            else -> R.style.AppTheme
                        })
                    }
                }
                SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
                        isAppearanceLightStatusBars=whiteToolbar && home.movie==null
                        isAppearanceLightNavigationBars=light && home.movie==null
                    }
                }
                Surface(Modifier.fillMaxSize(), color = Back) {
                    ShareApp(home)
                }
            }
        }
    }
}

@Composable fun ShareApp(model: HomeModel) {
    ObserveMessages(model)
    val page = model.page
    val user = model.user
    val top=model.overlay
    val foreground=page==null && !model.managing && user!=null
    val settings=foreground && model.settingsPage!=null
    val editor=if(foreground && !settings) model.detail?.editor ?: model.editor else null
    val shared=model.incoming
    LaunchedEffect(shared,editor,foreground,settings,model.movie) {
        if(shared!=null && foreground && !settings && editor==null && model.movie==null)
            model.openDraft(shared=shared)
    }
    val origin=(top as? ProfileModel)?.origin
    val sites=remember(model) { LaunchSites() }
    val flight=rememberCardFlight(top as? DetailModel)
    val frame=Modifier.fillMaxSize().statusBarsPadding().displayCutoutPadding().navigationBarsPadding()
    val window=frame.imePadding()
    CompositionLocalProvider(LocalCardFlight provides flight,LocalLaunchSites provides sites) {
        Box(Modifier.fillMaxSize().background(Toolbar).watchLaunches(sites)) {
            if(user!=null) {
                val layers=if(top!=null) listOf(model.underlay,top) else listOf(null)
                for(dest in layers) key(dest) {
                    val active=model.movie==null && model.linkedPhotos==null && dest===top && foreground && !settings && editor==null
                    val semantics=if(active) Modifier else Modifier.clearAndSetSemantics {}
                    CompositionLocalProvider(LocalForeground provides active,
                        LocalHiddenAvatar provides if(dest!==top) origin else null) {
                        Box(Modifier.fillMaxSize().then(semantics)) {
                            when(dest) {
                                is ProfileModel -> ProfileLayer(model,dest)
                                // The editor handles its own IME insets. Keep the selected comment
                                // and its return frame fixed while the keyboard enters and leaves.
                                is DetailModel -> Box(frame) { DetailScreen(model,dest) }
                                null -> Box(window.background(Back)) { key(user.profile) { FeedScreen(model,user) } }
                                else -> PageMotion(dest,back={if(model.current===dest) model.closePost()},
                                    source=(dest as? FeaturePage)?.origin ?: (dest as? ChatModel)?.origin
                                        ?: (dest as? GroupDestination)?.origin,
                                    enabled=(dest !is SearchModel || dest.mode==SearchMode.EDIT || dest.directResults) &&
                                        (dest !is GroupDestination || !dest.busy),
                                    intercept=dest is SearchModel && !dest.atRoot || dest is GroupDestination && dest.pending(model.groups),
                                    onIntercept={
                                        if(dest is GroupDestination) dest.discard=true
                                        else (dest as? SearchModel)?.back()
                                    }) {
                                    Box(window.background(Back)) {
                                        when(dest) {
                                            is FeaturePage -> FeatureReader(model,dest)
                                            is StoryPage -> StoryReader(model,dest)
                                            is ScanPage -> Scanner(model)
                                            is DraftDestination -> DraftList(model,dest)
                                            is GroupDestination -> GroupsScreen(model,dest)
                                            is LibraryModel -> LibraryScreen(model,dest)
                                            is SearchModel -> SearchScreen(model,dest)
                                            is NoticeDestination -> NoticeScreen(model,dest)
                                            is GroupNotifications -> GroupNotificationScreen(model,dest)
                                            is ReceiptPage -> ReceiptScreen(model,dest.center)
                                            is ChatGroupLink -> ChatGroupScreen(model,dest)
                                            is ChatModel -> ChatScreen(model,dest)
                                            is ChatBrowser -> ChatHistoryScreen(model,dest)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            when {
                page!=null -> key(page) { WebScreen(model,page,window) }
                user==null -> Box(window.background(Back)) { Accounts(model) }
                model.managing -> PageMotion(remember { Any() },back={model.managing=false}) {
                    Box(window.background(Back)) { Accounts(model) }
                }
                settings -> Box(window) { SettingsScreen(model) }
                editor!=null -> key(editor) { PublishScreen(model,editor) }
            }
            model.movie?.let { movie ->
                CompositionLocalProvider(LocalPalette provides Palette()) { key(movie) { PlayerScreen(model,movie) } }
            }
            model.linkedPhotos?.let { pictures -> Gallery(pictures) { model.linkedPhotos=null } }
        }
    }
}

@Composable fun ToolIcon(icon: ImageVector, label: String, click: () -> Unit) {
    IconButton(onClick = click, modifier = Modifier.size(48.dp)) {
        Icon(icon, label, tint = BarText, modifier = Modifier.size(24.dp))
    }
}

@Composable fun TitleBar(title: String, back: (() -> Unit)? = null, action: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(56.dp).background(Toolbar).padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
        if (back != null) ToolIcon(Icons.AutoMirrored.Filled.ArrowBack,"返回",back)
        Text(title,Modifier.weight(1f).padding(start=12.dp),fontSize=20.sp,color=BarText,maxLines=1,overflow=TextOverflow.Ellipsis)
        action()
    }
}

@Composable private fun Accounts(model: HomeModel) {
    val active = model.user
    var help by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Account?>(null) }
    val back=LocalExit.current
    Column(Modifier.fillMaxSize()) {
        TitleBar("账号管理", if(active == null) null else back) {
            ToolIcon(Icons.AutoMirrored.Filled.HelpOutline,"登录帮助") { help = true }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            model.users.forEach { a ->
                Row(Modifier.fillMaxWidth().combinedClickable(onClick = { model.select(a) },
                    onLongClick = { remove = a }).padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                    Avatar(a.avatar,a.name,Modifier.size(44.dp),a.uid)
                    Column(Modifier.weight(1f).padding(start=14.dp)) {
                        Text(a.name,color=Strong,fontSize=16.sp)
                        if (a.name != a.uid) Text(a.uid,color=Muted,fontSize=12.sp)
                    }
                    if (active == a) Icon(Icons.Default.Check,"当前账号",tint=Aqua)
                }
                HorizontalDivider(color = CardBg)
            }
            if (model.users.size < 10 && (model.multiple || active == null)) {
                Row(Modifier.fillMaxWidth().clickable { model.login() }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(CardBg),contentAlignment=Alignment.Center) {
                        Icon(Icons.Default.Add,"登录微博",Modifier.size(27.dp),tint=Aqua)
                    }
                    Text("添加账号",Modifier.padding(start=14.dp),fontSize=16.sp)
                }
                HorizontalDivider(color=CardBg)
            }
            if (active == null) Text("在微博官方页面完成登录，返回后即可查看关注时间线。",
                Modifier.padding(16.dp),fontSize=13.sp,lineHeight=20.sp,color=Muted)
        }
        if (active != null) {
            HorizontalDivider(color=CardBg)
            Box(Modifier.fillMaxWidth().height(50.dp).clickable { remove = active },contentAlignment=Alignment.Center) {
                Text("退出当前账号",fontSize=16.sp)
            }
        }
    }
    if (help) AlertDialog(onDismissRequest={help=false}, title={Text("登录帮助")},
        text={Text("点添加账号，在微博登录页完成验证。若没有自动返回，点右上角的「完成」。\n\n登录后可在侧栏切换账号，长按账号可退出。ShareRR 不保存密码。")},
        confirmButton={TextButton(onClick={help=false}) { Text("知道了") }})
    remove?.let { a ->
        AlertDialog(onDismissRequest={remove=null},title={Text("退出账号")},
            text={Text("退出 ${a.name} 并清除该账号在 ShareRR 中的时间线缓存？")},
            confirmButton={TextButton(onClick={remove=null;model.logout(a)}){Text("退出")}},
            dismissButton={TextButton(onClick={remove=null}){Text("取消")}})
    }
}

@Composable private fun WebScreen(model: HomeModel, page: WebPage,modifier:Modifier) {
    val context = LocalContext.current
    val web = remember { BrowserProfiles.create(context,page.profile) }
    var canBack by remember {mutableStateOf(false)}
    val images=remember {arrayOfNulls<ValueCallback<Array<android.net.Uri>>>(1)}
    val picker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        val uriToUse=uri?.takeIf { it.scheme=="content" && it.authority?.substringAfterLast('@')!=context.packageName+".postimages" }
        images[0]?.onReceiveValue(if(uriToUse==null) null else arrayOf(uriToUse))
        images[0]=null
    }
    var host by remember { mutableStateOf("") }
    var article by remember { mutableStateOf("") }
    var capturing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf("") }
    var lastCheck by remember { mutableLongStateOf(0) }
    DisposableEffect(web) {
        val window = (context as? ComponentActivity)?.window
        if (page.signIn) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        class PageClient : WeiboClient() {
            override fun recover(view: WebView) {
                if (model.page == page) model.leaveWeb()
            }
            override fun onPageStarted(view: WebView,url: String,icon: Bitmap?) {
                canBack=web.canGoBack()
                article=""
                host = url.toUri().host.orEmpty()
                busy = true
                problem = ""
            }
            override fun onPageFinished(view: WebView, url: String) {
                busy = false
                canBack=web.canGoBack()
                val uri = url.toUri()
                if(!page.signIn && problem.isBlank() && web.url==url && isArticleLink(url)) article=url
                if (page.signIn && uri.host == "m.weibo.cn" && problem.isBlank() &&
                    System.currentTimeMillis() - lastCheck > 2000) {
                    lastCheck = System.currentTimeMillis()
                    model.probe(false)
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) { busy=false; problem = "无法连接微博，请检查网络" }
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (request.isForMainFrame) { busy=false; problem = "微博返回 ${error.statusCode}，请稍后重试" }
            }
        }
        web.webViewClient = PageClient()
        if(!page.signIn) web.webChromeClient=object:WebChromeClient() {
            override fun onShowFileChooser(view:WebView,callback:ValueCallback<Array<android.net.Uri>>,params:FileChooserParams):Boolean {
                val source=view.url?.toUri() ?: return false
                if(!trusted(source) || images[0]!=null || params.mode!=FileChooserParams.MODE_OPEN) return false
                images[0]=callback
                return try {
                    picker.launch(androidx.activity.result.PickVisualMediaRequest(
                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                    true
                } catch(_:Exception) {images[0]=null;false}
            }
        }
        web.loadUrl(page.url)
        onDispose {
            if (page.signIn) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            images[0]?.onReceiveValue(null)
            images[0]=null
            web.stopLoading()
            web.destroy()
        }
    }
    PageMotion(page,back=model::leaveWeb,source=page.origin,intercept=!page.signIn && canBack,onIntercept={web.goBack()}) {
    val leave=LocalExit.current
    Column(modifier.background(Back)) {
        TitleBar(page.title,leave) {
            if(article.isNotBlank() && !page.signIn && !busy) ToolIcon(Icons.AutoMirrored.Filled.MenuBook,"阅读模式") {
                if(!capturing) {
                    capturing=true
                    captureArticle(web,article) { result ->
                        capturing=false
                        if(model.page===page) {
                            if(result==null) model.notify("当前页面无法提取可阅读的文章，请在网页中查看")
                            else { model.articleFromWeb(page,result);leave() }
                        }
                    }
                }
            }
            if (page.signIn) TextButton(enabled=!model.signing,onClick={model.probe(true)}) {
                Text(if(model.signing) "验证中" else "完成")
            } else ToolIcon(Icons.Default.Refresh,"刷新") { web.reload() }
        }
        if (page.signIn && host.isNotBlank())
            Text(host,Modifier.padding(start=16.dp,bottom=6.dp),fontSize=12.sp,color=Muted)
        if (busy || model.signing) LinearProgressIndicator(modifier=Modifier.fillMaxWidth(),color=Accent)
        if (page.signIn && model.signMessage.isNotBlank())
            Text(model.signMessage,Modifier.padding(12.dp),color=Ink,fontSize=14.sp)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(factory={web},modifier=Modifier.fillMaxSize())
            if (problem.isNotBlank()) Column(Modifier.fillMaxSize().background(Back),
                verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                Text(problem,color=Ink)
                TextButton(onClick={problem="";web.loadUrl(page.url)}){Text("重试")}
            }
        }
    }
}
}
