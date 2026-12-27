package dev.sharerr

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

enum class SettingsPage(val label: String) {
    MAIN("设置"), BASIC("基本设置"), MESSAGES("消息设置"), DATA("流量控制"), PRIVACY("隐私设置"), READ("阅读习惯"),
    STYLE("微博样式"), LAYOUT("布局样式"), THEME("主题风格"), CACHE("缓存管理"), ABOUT("关于"),
    RULES("关键词屏蔽"), BLOCK("黑名单"), SIDEBAR("侧栏项目"), TABS("首页标签")
}

enum class CacheKind(val text: String) {
    IMAGE("图片缓存"), VIDEO("视频缓存"), FEED("时间线缓存")
}

@Composable internal fun preferenceSwitch() = SwitchDefaults.colors(checkedTrackColor=Accent.copy(alpha=.4f),
    checkedThumbColor=Accent,checkedBorderColor=Color.Transparent,uncheckedTrackColor=Muted,
    uncheckedThumbColor=Color.White,uncheckedBorderColor=Color.Transparent)

@Composable private fun SectionTitle(text: String) {
    Text(text,color=Aqua,fontSize=14.sp,modifier=Modifier.padding(start=22.dp,top=22.dp,bottom=8.dp))
}

@Composable internal fun SettingRow(
    title: String, summary: String="", click: ()->Unit, trailing: @Composable ()->Unit={}
) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable(onClick=click)
        .padding(horizontal=22.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title,color=Strong,fontSize=16.sp,lineHeight=23.sp)
            if (summary.isNotBlank()) Text(summary,color=Ink,fontSize=14.sp,lineHeight=20.sp)
        }
        trailing()
    }
}

@Composable private fun ToggleRow(title: String,detail: String="",on: Boolean,box: Boolean=false,change: (Boolean)->Unit) {
    SettingRow(title,detail,{change(!on)}) {
        if(box) Checkbox(on,null,modifier=Modifier.padding(horizontal=13.dp),
            colors=CheckboxDefaults.colors(checkedColor=Accent,checkmarkColor=Back,uncheckedColor=Ink))
        else Switch(on,null,Modifier.graphicsLayer {scaleX=.77f;scaleY=.77f},colors=preferenceSwitch())
    }
}

@Composable private fun Choice(title: String,value: String,items: List<String>,change: (String)->Unit) {
    var opened by remember { mutableStateOf(false) }
    SettingRow(title,value,{opened=true})
    if(opened) AlertDialog(onDismissRequest={opened=false},title={Text(title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            items.forEach { item ->
                Row(Modifier.fillMaxWidth().height(48.dp).clickable {change(item);opened=false},
                    verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(item==value,null)
                    Text(item,Modifier.padding(start=16.dp))
                }
            }
        }
    },confirmButton={TextButton(onClick={opened=false}) {Text("取消")}})
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun SettingsScreen(home: HomeModel) {
    val store=home.settings
    val p=store.config
    val start=remember { home.settingsPage ?: SettingsPage.MAIN }
    val pages=remember { mutableStateListOf(start) }
    val current=pages.last()
    val saved=rememberSaveableStateHolder()
    fun back() {
        if (pages.size>1) pages.removeAt(pages.lastIndex) else home.settingsPage=null
    }
    fun visit(page: SettingsPage) { if (pages.last()!=page) pages.add(page) }
    Box(Modifier.fillMaxSize()) {
        for(screen in pages.takeLast(2)) key(screen) {
            val active=screen==current
            val input=if(active) Modifier else Modifier.clearAndSetSemantics {}
            CompositionLocalProvider(LocalForeground provides active) {
            PageMotion(screen,back=::back) {
            Column(Modifier.fillMaxSize().background(Back).then(input)) {
            TitleBar(screen.label,LocalExit.current)
            saved.SaveableStateProvider(screen.name) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=36.dp)) {
                    @Composable fun link(to: SettingsPage) = SettingRow(to.label,click={visit(to)})
                    @Composable fun option(key: Option,title: String,summary: String="",box: Boolean=false) =
                        ToggleRow(title,summary,p[key],box){store.change(p.with(key,it))}
                    when(screen) {
                        SettingsPage.MAIN -> {
                            SectionTitle("常规设置")
                            link(SettingsPage.BASIC)
                            link(SettingsPage.MESSAGES)
                            link(SettingsPage.DATA)
                            link(SettingsPage.PRIVACY)
                            HorizontalDivider(color=Tile)
                            SectionTitle("显示设置")
                            link(SettingsPage.READ)
                            link(SettingsPage.STYLE)
                            link(SettingsPage.LAYOUT)
                            link(SettingsPage.THEME)
                            HorizontalDivider(color=Tile)
                            SectionTitle("其他")
                            link(SettingsPage.CACHE)
                            link(SettingsPage.ABOUT)
                        }
                        SettingsPage.MESSAGES -> {
                            val context=LocalContext.current
                            val request=androidx.activity.compose.rememberLauncherForActivityResult(
                                androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
                                store.change(store.config.with(Option.SYSTEM_ALERTS,granted))
                                if(!granted) android.widget.Toast.makeText(context,"通知权限未开启，可在系统设置中开启",android.widget.Toast.LENGTH_LONG).show()
                            }
                            SectionTitle("消息提醒")
                            option(Option.UNREAD,"未读消息提醒","在底部消息按钮和消息页显示未读数")
                            if (p[Option.UNREAD]) {
                                ToggleRow("系统通知","仅显示条数，后台检查受系统省电策略影响。",p[Option.SYSTEM_ALERTS]) { enable ->
                                    when {
                                        !enable || MessageAlerts.allowed(context,p) -> store.change(p.with(Option.SYSTEM_ALERTS,enable))
                                        android.os.Build.VERSION.SDK_INT>=33 &&
                                            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED ->
                                            request.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                        else -> context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName))
                                    }
                                }
                                HorizontalDivider(color=Tile)
                                if(p[Option.SYSTEM_ALERTS]) {
                                    Choice("后台提醒周期",p.choice("notifyMinutes","15")+" 分钟",
                                        listOf("15","30","60","120","240").map { "$it 分钟" }) {
                                        store.change(p.with("notifyMinutes",it.substringBefore(' ')))
                                    }
                                    option(Option.SILENT_MESSAGES,"静音通知")
                                    SettingRow("管理声音和振动","在系统通知设置中修改",click={
                                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName))
                                    })
                                    option(Option.DO_NOT_DISTURB,"免打扰时段")
                                    if(p[Option.DO_NOT_DISTURB]) {
                                        TimeSetting(store,"quietStart","开始时间",1320)
                                        TimeSetting(store,"quietEnd","结束时间",480)
                                    }
                                    option(Option.SPECIAL_ALERTS,"特别关注微博提醒","检查关注流中的特别关注用户，首次检查建立基准")
                                }
                                SectionTitle("接收提醒的类型")
                                option(Option.MENTIONS,"@我的微博和评论",box=true)
                                option(Option.COMMENTS,"收到的评论",box=true)
                                option(Option.LIKES,"收到的赞",box=true)
                                option(Option.DIRECT,"私信",box=true)
                                option(Option.FOLLOW_ALERTS,"新关注",box=true)
                            }
                        }
                        SettingsPage.BASIC -> {
                            SectionTitle("常规设置")
                            option(Option.SWIPE_BACK,"二级页面滑动后退","向右滑动返回")
                            option(Option.HOLD_LIKE,"点赞通过长按触发","适用于微博正文和评论")
                            option(Option.PHOTO_MARK,"编辑图片时默认添加昵称水印","可在编辑图片时单独取消")
                            option(Option.QUICK_REPOST,"开启微博快转","从正文菜单确认后直接转发")
                            option(Option.TAP_CLOSE,"点击图片返回",box=true)
                            option(Option.DRAG_CLOSE,"拖拽图片返回",box=true)
                            SectionTitle("搜索")
                            option(Option.SAVE_SEARCH_HISTORY,"记录搜索历史","仅保留当前账号最近 8 个搜索词")
                            option(Option.SEARCH_HINTS,"搜索联想","输入时向微博查询相关用户和关键词")
                            option(Option.HIDE_HOT_SEARCH,"隐藏热门搜索")
                            option(Option.FILTER_HOT_SEARCH,"同时屏蔽热搜内容","对热搜应用已启用的关键词屏蔽规则")
                            CachePanel(home,listOf(CacheKind.IMAGE))
                            link(SettingsPage.CACHE)
                        }
                        SettingsPage.DATA -> {
                            SectionTitle("常规设置")
                            option(Option.PRELOAD,"预读模式","接近列表底部时提前加载下一页")
                            option(Option.MOVIE_MUTED,"视频默认静音")
                            option(Option.PLAY_NEXT,"视频播放开启专辑模式","自动播放同一条微博的下一段")
                            SectionTitle("图片")
                            ToggleRow("不显示头像","不加载用户头像图片",!p[Option.AVATARS]) {
                                store.change(p.with(Option.AVATARS,!it))
                            }
                            option(Option.SHOW_MEDIA,"时间线显示图片和视频","关闭后仍可在微博正文查看")
                            option(Option.SHOW_COMMENT_PHOTO,"显示评论图片")
                            for((key,label) in listOf("feedQuality" to "时间线","detailQuality" to "微博正文","commentQuality" to "评论")) {
                                Choice(label+"图片质量",p.choice(key,"默认"),listOf("默认","缩略图","原图","仅在非计费网络使用原图")) {
                                    store.change(p.with(key,it))
                                }
                            }
                            option(Option.ORIGINAL,"预览时加载原图","关闭后可点「查看原图」单独加载")
                        }
                        SettingsPage.PRIVACY -> {
                            SectionTitle("通用设置")
                            option(Option.FILTER,"启用本地过滤","规则保存在当前账号下，不修改微博账号关系")
                            link(SettingsPage.BLOCK)
                            link(SettingsPage.RULES)
                            option(Option.HIDE_REPOSTS,"隐藏转发微博")
                            option(Option.FILTER_QUOTED,"同时检查引用原文")
                            option(Option.FILTER_COMMENTS,"过滤评论和回复")
                            option(Option.FILTER_PROFILES,"过滤个人主页的微博")
                            SectionTitle("浏览记录")
                            option(Option.BROWSE_HISTORY,"记录浏览历史","在本地记录打开过的微博和个人主页。关闭后不再记录。")
                            var clearHistory by remember { mutableStateOf(false) }
                            SettingRow("清空浏览和访问记录",click={clearHistory=true})
                            if(clearHistory) ConfirmAction("清空浏览和访问记录","仅清除当前账号在本机的历史、经常访问和已读标记。",{clearHistory=false}) {
                                home.user?.let { home.history.clear(it.uid);home.flags.clearSeen() }
                            }
                        }
                        SettingsPage.READ -> {
                            Choice("默认夜间主题",p.night,nights) { store.change(p.copy(night=it)) }
                            val night=LocalPalette.current.night
                            ToggleRow("夜间模式跟随系统",on=p.mode=="系统") {
                                store.change(p.copy(mode=if(it)"系统" else if(night)"夜间" else "日间"))
                            }
                            option(Option.DIM_IMAGES,"图片适配夜间模式","夜间适当降低缩略图亮度")
                            option(Option.PLAY_NEXT,"视频播放开启专辑模式")
                            option(Option.SOURCE,"显示微博来源")
                        }
                        SettingsPage.STYLE -> {
                            val demo=remember { Post("1","2","阿鸡 🐼","",false,false,System.currentTimeMillis(),
                                "小米手机","哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈哈🐥🐷",
                                emptyList(),false,null,6,6,6) }
                            Box(Modifier.padding(if(p[Option.CARDS]) 12.dp else 0.dp)) {
                                PostCard(demo,{},{},{},{_,_->},{},{},{},{})
                            }
                            option(Option.SOURCE,"微博尾巴","显示发布设备或来源",true)
                            Choice("微博字体大小调整","${p.font} pt",(12..23).map { "$it pt" }) {
                                store.change(p.copy(font=it.substringBefore(' ').toInt()))
                            }
                            SettingRow("微博字体行距调整",p.gap.toString(),{store.change(p.copy(gap=0))})
                            Slider(p.gap.toFloat(),{ store.change(p.copy(gap=kotlin.math.round(it).toInt())) },
                                modifier=Modifier.padding(horizontal=20.dp),valueRange=-4f..8f,steps=11,
                                thumb={ Box(Modifier.size(13.dp).background(Accent,CircleShape)) },
                                track={ slider ->
                                    Box(Modifier.fillMaxWidth().height(2.dp).background(Muted)) {
                                        Box(Modifier.fillMaxWidth((slider.value+4f)/12f).height(2.dp).background(Accent))
                                    }
                                })
                            Choice("调整头像样式",p.shape,listOf("圆形","圆角","方形")) { store.change(p.copy(shape=it)) }
                            option(Option.CARDS,"微博使用卡片风格",box=true)
                            option(Option.BADGES,"微博名字后面显示图标",box=true)
                            option(Option.ACTIONS,"微博显示选项按钮","微博内容下方显示转发、评论、赞等按钮",true)
                            option(Option.INDENT,"微博左侧保留空白空间",box=true)
                            option(Option.THEMED_NAMES,"微博名字跟随主题颜色",box=true)
                            option(Option.BOLD,"微博名字加粗",box=true)
                            option(Option.DIVIDERS,"使用卡片风格的分割线",box=true)
                        }
                        SettingsPage.SIDEBAR -> NavigationEditor(store,false)
                        SettingsPage.TABS -> NavigationEditor(store,true)
                        SettingsPage.LAYOUT -> {
                            link(SettingsPage.SIDEBAR)
                            link(SettingsPage.TABS)
                            option(Option.HIDE_NAV,"上滑隐藏底栏和悬浮按钮","在时间线下滑时重新显示")
                            option(Option.FAB_LEFT,"FAB（右下按钮）左侧显示")
                            option(Option.CARDS,"微博使用卡片风格")
                            option(Option.INDENT,"微博左侧保留空白空间")
                        }
                        SettingsPage.THEME -> {
                            Choice("主题模式",p.mode,listOf("日间","夜间","系统","定时")) {store.change(p.copy(mode=it))}
                            if(p.mode=="定时") {
                                TimeSetting(store,"nightStart","切换到夜间",1200)
                                TimeSetting(store,"nightEnd","切换到日间",420)
                            }
                            WallpaperOption(store)
                            link(SettingsPage.READ)
                            val chosen=LocalPalette.current.name
                            themes.forEach { (name,tone) ->
                                Row(Modifier.fillMaxWidth().height(72.dp).clickable {
                                    store.change(if(name in nights) p.copy(mode="夜间",night=name)
                                        else p.copy(mode="日间",day=name))
                                }.padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Box(Modifier.size(40.dp).background(tone,CircleShape).border(1.dp,
                                        Muted.copy(alpha=.24f),CircleShape),contentAlignment=Alignment.Center) {
                                        if(name==chosen) Icon(Icons.Default.Check,"已选中",
                                            tint=if(name=="今夜白")Color.Black else Color.White)
                                    }
                                    Text(name,Modifier.padding(start=11.dp).weight(1f),
                                        color=if (name in nights || name=="今夜白") Strong else tone,fontSize=16.sp)
                                    if(name==chosen) Text("当前主题",color=Aqua,fontSize=13.sp)
                                }
                            }
                        }
                        SettingsPage.CACHE -> CachePanel(home,CacheKind.entries)
                        SettingsPage.BLOCK,SettingsPage.RULES -> RulesPanel(store,screen==SettingsPage.BLOCK)
                        SettingsPage.ABOUT -> {
                            SectionTitle("ShareRR 0.8.0")
                            Text("个人使用的独立微博客户端。账号通过微博移动站登录。",Modifier.padding(22.dp),color=Ink)
                            SettingRow("微博网页版",click={home.open("","微博")})
                        }
                    }
                }
            }
            }
            }
            }
        }
    }
}

@Composable private fun CachePanel(home: HomeModel, entries: List<CacheKind>) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val totals=remember { mutableStateMapOf<CacheKind,Long>() }
    var prompt by remember { mutableStateOf<CacheKind?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    suspend fun measure(type: CacheKind,clear: Boolean) {
        try {
            totals[type]=home.cacheSize(type,clear)
            if (clear) message=if(totals[type]==0L) "已清理${type.text}" else "部分缓存正在使用，稍后可重试"
        } catch(cancel: CancellationException) { throw cancel }
        catch (_: Exception) { message="暂时无法访问${type.text}" }
    }
    LaunchedEffect(Unit) { for (kind in entries) measure(kind,false) }
    entries.forEach { kind ->
        val size=totals[kind]?.let {Formatter.formatShortFileSize(context,it)} ?: "统计中…"
        SettingRow("清除${kind.text}",size,{if(!busy) prompt=kind})
    }
    if(entries.size>1) Text("图片和视频为应用共享缓存。时间线只清除当前账号的列表，不影响登录、分组、阅读位置或已保存的图片。",
        Modifier.padding(horizontal=22.dp,vertical=16.dp),fontSize=13.sp,color=Muted)
    if(message.isNotEmpty()) Text(message,Modifier.padding(22.dp),color=Aqua)
    prompt?.let { type ->
        AlertDialog(onDismissRequest={prompt=null},title={Text("清除${type.text}？")},
            text={Text(if(type==CacheKind.FEED) "当前账号的时间线将清空，返回后可下拉重新加载。" else "所有账号共用的${type.text}将被删除，下次浏览时重新下载。")},
            confirmButton={TextButton(onClick={
                prompt=null;busy=true
                scope.launch { try { measure(type,true) } finally { busy=false } }
            }) {Text("清除")}},dismissButton={TextButton(onClick={prompt=null}){Text("取消")}})
    }
}

@Composable private fun RulesPanel(store: PreferenceStore,users: Boolean) {
    val choices=if(users) listOf(Kind.USER) else listOf(Kind.WORD,Kind.SOURCE)
    var editing by remember { mutableStateOf<Rule?>(null) }
    var removing by remember { mutableStateOf<Rule?>(null) }
    val rules=store.rules.filter { it.kind in choices }
    SettingRow(if(users)"添加本地屏蔽用户" else "添加屏蔽规则",
        if(users)"按 UID 或完整昵称匹配" else "按正文或来源匹配，忽略英文大小写",{editing=Rule(choices.first(),"")}) {
        Icon(Icons.Default.Add,"添加",tint=Aqua)
    }
    if (rules.isEmpty()) Text("暂无规则",Modifier.padding(22.dp),color=Muted)
    rules.forEach { rule ->
        SettingRow(rule.value,rule.kind.title,{editing=rule}) {
            Switch(rule.active,{active -> store.updateRules(store.rules.map {if(it==rule)it.copy(active=active) else it})},
                Modifier.graphicsLayer {scaleX=.76f;scaleY=.76f},colors=preferenceSwitch())
            IconButton(onClick={removing=rule}) { Icon(Icons.Default.DeleteOutline,"删除规则",tint=Muted) }
        }
    }
    removing?.let { rule ->
        AlertDialog(onDismissRequest={removing=null},title={Text("删除这条规则？")},text={Text(rule.value)},
            confirmButton={TextButton(onClick={store.updateRules(store.rules-rule);removing=null}) {Text("删除")}},
            dismissButton={TextButton(onClick={removing=null}){Text("取消")}})
    }
    editing?.let { old ->
        var term by remember(old) { mutableStateOf(old.value) }
        var kind by remember(old) { mutableStateOf(old.kind) }
        val conflict=store.rules.any {it!=old && it.kind==kind && it.value.equals(term.trim(),true)}
        AlertDialog(onDismissRequest={editing=null},title={Text(if(old.value.isEmpty())"添加规则" else "编辑规则")},
            text={Column {
                if(choices.size>1) Row {
                    choices.forEach { choice ->
                        FilterChip(selected=choice==kind,onClick={kind=choice},label={Text(choice.title)},
                            modifier=Modifier.padding(end=9.dp))
                    }
                }
                OutlinedTextField(term,{term=it.take(128)},singleLine=true,isError=conflict,
                    label={Text(if(users)"UID 或昵称" else kind.title)})
                if(conflict) Text("已有相同规则",color=MaterialTheme.colorScheme.error)
            }},confirmButton={TextButton(enabled=term.isNotBlank() && !conflict,onClick={
                val value=old.copy(value=term.trim(),kind=kind)
                store.updateRules(if(old.value.isEmpty()) store.rules+value else store.rules.map { if(it==old)value else it })
                editing=null
            }) {Text("保存")}},dismissButton={TextButton(onClick={editing=null}){Text("取消")}})
    }
}
