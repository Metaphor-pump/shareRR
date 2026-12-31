package dev.sharerr

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

enum class SettingsPage(val label:String) {
    MAIN("设置"),
    THEME("主题风格"), STYLE("微博样式"), LAYOUT("首页与导航"),
    MEDIA("图片与视频"), ACTIONS("操作与发布"), MESSAGES("消息提醒"),
    SEARCH("搜索与历史"), FILTERS("内容过滤"), CACHE("缓存管理"),
    TABS("底栏项目及排序"), SIDEBAR("侧栏项目及排序"), QUALITY("图片加载质量"), DOWNLOADS("保存与下载"),
    BLOCK("屏蔽用户"), WORDS("屏蔽关键词"), SOURCES("屏蔽微博来源");

    companion object {
        val sections=listOf(
            "外观与布局" to listOf(THEME,STYLE,LAYOUT),
            "使用偏好" to listOf(MEDIA,ACTIONS,MESSAGES),
            "内容与数据" to listOf(SEARCH,FILTERS,CACHE)
        )
    }
}

enum class CacheKind(val text: String) {
    IMAGE("图片缓存"), VIDEO("视频缓存"), FEED("时间线缓存")
}

@Composable internal fun preferenceSwitch() = SwitchDefaults.colors(checkedTrackColor=Accent.copy(alpha=.4f),
    checkedThumbColor=Accent,checkedBorderColor=Color.Transparent,uncheckedTrackColor=Muted,
    uncheckedThumbColor=Color.White,uncheckedBorderColor=Color.Transparent)

internal val settingWeight=FontWeight.Medium

@Composable internal fun SectionTitle(text:String) {
    Text(text,color=Aqua,fontWeight=FontWeight.SemiBold,fontSize=14.sp,modifier=Modifier.padding(start=22.dp,top=18.dp,bottom=6.dp))
}

@Composable internal fun SettingContent(
    title:String,summary:String,modifier:Modifier,trailing:@Composable ()->Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).then(modifier)
        .padding(horizontal=22.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title,color=Strong,fontSize=16.sp,fontWeight=settingWeight,lineHeight=23.sp)
            if(summary.isNotBlank()) Text(summary,color=Muted,fontSize=13.sp,lineHeight=19.sp)
        }
        trailing()
    }
}

@Composable internal fun SettingRow(
    title:String,summary:String="",click:()->Unit,trailing:@Composable ()->Unit={}
) {
    SettingContent(title,summary,Modifier.clickable(onClick=click),trailing)
}

@Composable internal fun ToggleRow(title:String,detail:String="",on:Boolean,change:(Boolean)->Unit) {
    SettingContent(title,detail,Modifier.toggleable(on,role=Role.Switch,onValueChange=change)) {
        Switch(on,null,Modifier.graphicsLayer { scaleX=.77f;scaleY=.77f },colors=preferenceSwitch())
    }
}

@Composable internal fun PreferenceStore.OptionRow(key:Option,title:String,summary:String="") {
    ToggleRow(title,summary,config[key]) { change(config.with(key,it)) }
}

@Composable internal fun Choice(title:String,value:String,items:List<String>,change:(String)->Unit) {
    var opened by remember { mutableStateOf(false) }
    SettingRow(title,click={opened=true}) {
        Text(value,Modifier.widthIn(max=156.dp),color=Muted,fontSize=14.sp,textAlign=TextAlign.End)
    }
    if(opened) AlertDialog(onDismissRequest={opened=false},title={Text(title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            items.forEach { item ->
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).selectable(item==value,role=Role.RadioButton,
                    onClick={change(item);opened=false}),verticalAlignment=Alignment.CenterVertically) {
                    RadioButton(item==value,null)
                    Text(item,Modifier.padding(start=16.dp),fontWeight=settingWeight)
                }
            }
        }
    },confirmButton={TextButton(onClick={opened=false}){Text("取消")}})
}

@Composable fun SettingsScreen(home:HomeModel) {
    val start=remember { home.settingsPage ?: SettingsPage.MAIN }
    val pages=remember { mutableStateListOf(start) }
    val current=pages.last()
    val saved=rememberSaveableStateHolder()
    fun back() {
        if(pages.size>1) pages.removeAt(pages.lastIndex) else home.settingsPage=null
    }
    fun visit(page:SettingsPage) { if(pages.last()!=page) pages.add(page) }
    Box(Modifier.fillMaxSize()) {
        for(screen in pages.takeLast(2)) key(screen) {
            val active=screen==current
            val input=if(active) Modifier else Modifier.clearAndSetSemantics {}
            CompositionLocalProvider(LocalForeground provides active) {
                PageMotion(screen,back=::back,fromRight=true) {
                    Column(Modifier.fillMaxSize().background(Back).then(input)) {
                        ProvideTextStyle(LocalTextStyle.current.copy(fontWeight=FontWeight.SemiBold)) {
                            TitleBar(screen.label,LocalExit.current)
                        }
                        saved.SaveableStateProvider(screen.name) {
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=24.dp)) {
                                SettingsContent(home,screen,::visit)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SettingsContent(home:HomeModel,screen:SettingsPage,visit:(SettingsPage)->Unit) {
    val store=home.settings
    val p=store.config
    @Composable fun link(to:SettingsPage) {
        SettingRow(to.label,click={visit(to)}) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,Modifier.size(20.dp),tint=Muted)
        }
    }
    when(screen) {
        SettingsPage.MAIN -> {
            SettingsPage.sections.forEachIndexed { index,(title,pages) ->
                if(index>0) HorizontalDivider(color=Tile)
                SectionTitle(title)
                pages.forEach { link(it) }
            }
            HorizontalDivider(color=Tile)
            UpdateRow()
        }
        SettingsPage.THEME -> ThemeSettings(store)
        SettingsPage.STYLE -> PostStyleSettings(store)
        SettingsPage.LAYOUT -> {
            link(SettingsPage.TABS)
            link(SettingsPage.SIDEBAR)
            store.OptionRow(Option.HIDE_NAV,"上滑隐藏顶栏、底栏和悬浮按钮","在时间线下滑时重新显示")
            Choice("悬浮按钮位置",if(p[Option.FAB_LEFT]) "左侧" else "右侧",listOf("左侧","右侧")) {
                store.change(p.with(Option.FAB_LEFT,it=="左侧"))
            }
            store.OptionRow(Option.FEED_UPDATES,"检测新微博","只显示数量，点击后再更新。后台检查由系统调度")
            store.OptionRow(Option.PRELOAD,"提前加载下一页","接近列表底部时加载")
        }
        SettingsPage.TABS -> NavigationEditor(store,true)
        SettingsPage.SIDEBAR -> NavigationEditor(store,false)
        SettingsPage.MEDIA -> {
            link(SettingsPage.DOWNLOADS)
            SectionTitle("图片")
            store.OptionRow(Option.SHOW_MEDIA,"时间线显示图片和视频","关闭后仍可在微博正文查看")
            store.OptionRow(Option.SHOW_COMMENT_PHOTO,"显示评论图片")
            link(SettingsPage.QUALITY)
            store.OptionRow(Option.ORIGINAL,"预览时自动加载原图","关闭后可单独点「查看原图」")
            store.OptionRow(Option.TAP_CLOSE,"单击退出图片预览")
            store.OptionRow(Option.DRAG_CLOSE,"拖动退出图片预览")
            SectionTitle("视频")
            store.OptionRow(Option.MOVIE_MUTED,"默认静音播放")
            store.OptionRow(Option.VIDEO_GESTURES,"视频滑动手势","左侧调亮度，右侧调媒体音量，横向调进度")
            store.OptionRow(Option.PLAY_NEXT,"自动播放下一段视频","仅限同一条微博内的视频")
        }
        SettingsPage.DOWNLOADS -> DownloadSettings(store)
        SettingsPage.QUALITY -> {
            @Composable fun quality(title:String,key:String) {
                Choice(title,p.choice(key,"默认"),listOf("默认","缩略图","原图","仅在非计费网络使用原图")) {
                    store.change(p.with(key,it))
                }
            }
            if(p[Option.SHOW_MEDIA]) quality("时间线","feedQuality")
            quality("微博正文","detailQuality")
            if(p[Option.SHOW_COMMENT_PHOTO]) quality("评论","commentQuality")
        }
        SettingsPage.ACTIONS -> {
            store.OptionRow(Option.SWIPE_BACK,"右滑返回","在微博正文等二级页面向右滑动返回")
            store.OptionRow(Option.HOLD_LIKE,"长按点赞","适用于微博正文和评论")
            store.OptionRow(Option.QUICK_REPOST,"启用快转","在正文菜单确认后直接转发")
            store.OptionRow(Option.PHOTO_MARK,"编辑图片时默认添加昵称水印","编辑时可单独取消")
        }
        SettingsPage.MESSAGES -> MessageSettings(store)
        SettingsPage.SEARCH -> {
            SectionTitle("搜索")
            store.OptionRow(Option.SAVE_SEARCH_HISTORY,"记录搜索历史","仅保留当前账号最近 8 个搜索词")
            store.OptionRow(Option.SEARCH_HINTS,"搜索联想","输入时向微博查询相关用户和关键词")
            ToggleRow("显示热门搜索",on=!p[Option.HIDE_HOT_SEARCH]) {
                store.change(p.with(Option.HIDE_HOT_SEARCH,!it))
            }
            SectionTitle("浏览记录")
            store.OptionRow(Option.BROWSE_HISTORY,"记录浏览历史","在本机记录打开过的微博和个人主页")
            var clearHistory by remember { mutableStateOf(false) }
            SettingRow("清空浏览和访问记录",click={clearHistory=true})
            if(clearHistory) ConfirmAction("清空浏览和访问记录","仅清除当前账号在本机的历史、经常访问和已读标记。",{clearHistory=false}) {
                home.user?.let { home.history.clear(it.uid);home.flags.clearSeen() }
            }
        }
        SettingsPage.FILTERS -> {
            store.OptionRow(Option.FILTER,"启用内容过滤","仅在本机生效，关闭后保留当前账号的规则")
            if(p[Option.FILTER]) {
                link(SettingsPage.BLOCK)
                link(SettingsPage.WORDS)
                link(SettingsPage.SOURCES)
                store.OptionRow(Option.HIDE_REPOSTS,"隐藏转发微博")
                SectionTitle("过滤范围")
                store.OptionRow(Option.FILTER_QUOTED,"引用原文")
                store.OptionRow(Option.FILTER_COMMENTS,"评论和回复")
                store.OptionRow(Option.FILTER_PROFILES,"个人主页")
                if(!p[Option.HIDE_HOT_SEARCH]) store.OptionRow(Option.FILTER_HOT_SEARCH,"热门搜索","仅匹配关键词")
            }
        }
        SettingsPage.BLOCK -> RulesPanel(store,Kind.USER)
        SettingsPage.WORDS -> RulesPanel(store,Kind.WORD)
        SettingsPage.SOURCES -> RulesPanel(store,Kind.SOURCE)
        SettingsPage.CACHE -> CachePanel(home)
    }
}

@Composable private fun ChatPreferences(store:PreferenceStore) {
    SectionTitle("群聊与私信")
    store.OptionRow(Option.ENTER_SEND,"回车发送消息","实体键盘可用 Shift + 回车换行")
    store.OptionRow(Option.FOLD_SUBSCRIPTIONS,"折叠订阅类私信","在消息列表长按会话可调整分类")
}

@Composable private fun MessageSettings(store:PreferenceStore) {
    val p=store.config
    val context=LocalContext.current
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        store.change(store.config.with(Option.SYSTEM_ALERTS,granted))
        if(!granted) android.widget.Toast.makeText(context,"通知权限未开启，可在系统设置中开启",android.widget.Toast.LENGTH_LONG).show()
    }
    store.OptionRow(Option.UNREAD,"未读消息提醒","管理消息红点和系统通知")
    if(!p[Option.UNREAD]) { ChatPreferences(store);return }
    SectionTitle("提醒类型")
    for((type,label) in listOf(Option.MENTIONS to "@我的微博和评论",Option.COMMENTS to "收到的评论",
        Option.LIKES to "收到的赞",Option.DIRECT to "私信",Option.FOLLOW_ALERTS to "新增关注")) {
        ToggleRow(label,on=p[type]) { store.change(p.withBadge(type,it)) }
    }
    HorizontalDivider(color=Tile)
    ToggleRow("系统通知","只显示条数，后台检查受系统省电策略影响",p[Option.SYSTEM_ALERTS]) { enable ->
        when {
            !enable || MessageAlerts.allowed(context,p) -> store.change(p.with(Option.SYSTEM_ALERTS,enable))
            android.os.Build.VERSION.SDK_INT>=33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED ->
                request.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            else -> context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName))
        }
    }
    if(p[Option.SYSTEM_ALERTS]) {
        SectionTitle("系统通知类型")
        for((type,label) in listOf(Option.MENTIONS to "提及",Option.COMMENTS to "评论",
            Option.LIKES to "赞",Option.DIRECT to "私信和群聊",Option.FOLLOW_ALERTS to "关注")) {
            ToggleRow(label+"通知",on=p.systemType(type)) { store.change(p.with("notify-"+type.name,it.toString())) }
        }
    }
    ChatPreferences(store)
    if(!p[Option.SYSTEM_ALERTS]) return
    Choice("后台检查周期",p.choice("notifyMinutes","15")+" 分钟",listOf("15","30","60","120","240").map { "$it 分钟" }) {
        store.change(p.with("notifyMinutes",it.substringBefore(' ')))
    }
    store.OptionRow(Option.SILENT_MESSAGES,"静音通知")
    if(!p[Option.SILENT_MESSAGES]) store.OptionRow(Option.VIBRATE,"通知振动","振动效果受系统通知渠道设置影响")
    SettingRow("系统通知设置","调整铃声和通知渠道",click={
        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName))
    })
    store.OptionRow(Option.DO_NOT_DISTURB,"免打扰时段")
    if(p[Option.DO_NOT_DISTURB]) {
        TimeSetting(store,"quietStart","开始时间",1320)
        TimeSetting(store,"quietEnd","结束时间",480)
    }
    store.OptionRow(Option.SPECIAL_ALERTS,"特别关注更新提醒","首次检查从当前时间开始")
}

@Composable private fun CachePanel(home:HomeModel) {
    val entries=CacheKind.entries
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
    Text("图片和视频为应用共享缓存。时间线只清除当前账号的列表，不影响登录、分组、阅读位置或已保存的图片。",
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

@Composable private fun RulesPanel(store:PreferenceStore,kind:Kind) {
    val (title,hint)=when(kind) {
        Kind.USER -> "添加屏蔽用户" to "按 UID 或完整昵称匹配"
        Kind.WORD -> "添加屏蔽关键词" to "匹配正文中的关键词，忽略英文大小写"
        Kind.SOURCE -> "添加屏蔽来源" to "匹配微博来源，忽略英文大小写"
    }
    var editing by remember { mutableStateOf<Rule?>(null) }
    var removing by remember { mutableStateOf<Rule?>(null) }
    val rules=store.rules.filter { it.kind==kind }
    SettingRow(title,hint,{editing=Rule(kind,"")}) {
        Icon(Icons.Default.Add,"添加",tint=Aqua)
    }
    if (rules.isEmpty()) Text("暂无规则",Modifier.padding(22.dp),color=Muted)
    rules.forEach { rule ->
        SettingRow(rule.value,click={editing=rule}) {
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
        val conflict=store.rules.any {it!=old && it.kind==kind && it.value.equals(term.trim(),true)}
        AlertDialog(onDismissRequest={editing=null},title={Text(if(old.value.isEmpty()) title else "编辑规则")},
            text={
                OutlinedTextField(term,{term=it.take(128)},singleLine=true,isError=conflict,
                    label={Text(if(kind==Kind.USER) "UID 或昵称" else kind.title)},
                    supportingText={if(conflict) Text("已有相同规则")})
            },confirmButton={TextButton(enabled=term.isNotBlank() && !conflict,onClick={
                val value=old.copy(value=term.trim(),kind=kind)
                store.updateRules(if(old.value.isEmpty()) store.rules+value else store.rules.map { if(it==old)value else it })
                editing=null
            }) {Text("保存")}},dismissButton={TextButton(onClick={editing=null}){Text("取消")}})
    }
}
