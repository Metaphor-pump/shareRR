package dev.sharerr

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private enum class EditorPanel { PEOPLE, TOPICS, FACES }

@Composable internal fun PublishScreen(home:HomeModel,m:PublishModel) {
    val context=LocalContext.current
    val faces=remember { readerFaces(context) }
    val store=remember { home.publishStore(m.account.uid) }
    val field=remember {
        if(!m.initialized) {
            store.restore(m)
            m.initialized=true
        }
        PublishText(context,m,faces)
    }
    var panel by remember { mutableStateOf<EditorPanel?>(null) }
    var marker by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var more by remember {mutableStateOf(false)}
    var accounts by remember {mutableStateOf(false)}
    var place by remember {mutableStateOf(false)}
    var videoConfirm by remember {mutableStateOf(false)}
    val pickVideo=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) {
        if(it!=null) home.importVideo(m,it)
    }
    var verify by remember {mutableStateOf(false)}
    var scopeMenu by remember { mutableStateOf(false) }
    val picker=rememberPhotoPicker(m)
    val scroll=rememberScrollState()
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle,m) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event ->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP && m.dirty && !m.pending && m.exitResult==null) {
                if(store.save(m)) m.restored=true
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            store.discardCopies(m.removed.toList()+if(m.exitResult!=null) m.photos+listOfNotNull(m.video) else emptyList())
        }
    }
    val picking=panel==EditorPanel.PEOPLE || panel==EditorPanel.TOPICS
    val reviewing=m.review in m.photos.indices
    fun hide() { field.keyboard(false);panel=null }
    fun keyboard() { panel=null;field.keyboard(true) }
    fun tools(target:EditorPanel,typed:String="") {
        field.keyboard(false)
        marker=typed
        panel=target
    }
    fun photos() { hide();picker() }
    fun send() {
        if(m.scheduled!=0L) {
            if(Delivery.queue(context,store,m)) {
                Toast.makeText(context,"定时任务已保存，可在草稿箱取消",Toast.LENGTH_LONG).show()
                m.cancel()
            }
        } else m.send {store.clear(m.key)}
    }
    fun cancel() {
        if(m.pending) return
        hide()
        if(m.dirty || m.restored) confirm=true else m.cancel()
    }
    fun save() {
        if(store.save(m)) {
            Toast.makeText(context,"草稿已保存",Toast.LENGTH_SHORT).show()
            hide()
            m.cancel()
        }
        confirm=false
    }
    fun attempt() { if(panel==EditorPanel.FACES) hide() else cancel() }
    DisposableEffect(m) {
        m.animated=true
        onDispose { m.animated=false }
    }
    LaunchedEffect(Unit) { delay(120);if(panel==null && m.photos.isEmpty()) field.keyboard(true) }
    LaunchedEffect(m.photos.size) {
        if(m.photos.isNotEmpty()) { delay(130);scroll.animateScrollTo(scroll.maxValue) }
    }
    DisposableEffect(field) { onDispose { field.keyboard(false) } }
    val base=Modifier.fillMaxSize().background(Toolbar).statusBarsPadding().displayCutoutPadding().navigationBarsPadding()
        .pointerInput(Unit) { awaitPointerEventScope { while(true) awaitPointerEvent() } }
    PageMotion(m,back={hide();m.finishNow()},source=m.origin,enabled=!m.pending && !picking && !confirm && !scopeMenu && !reviewing,
        intercept=m.dirty || m.restored || panel!=null,onIntercept=::attempt) {
    val exit=LocalExit.current
    LaunchedEffect(m.exitResult) { if(m.exitResult!=null) exit() }
    BackHandler(m.pending) {}
    BoxWithConstraints(base) {
        val panelHeight=minOf(260.dp,maxHeight*.4f)
        val keyboardSpace=if(panel==EditorPanel.FACES) Modifier else Modifier.imePadding()
        Column(Modifier.fillMaxSize().background(CardBg).then(keyboardSpace)
            .then(if(picking || reviewing) Modifier.clearAndSetSemantics {} else Modifier)) {
            Row(Modifier.fillMaxWidth().height(56.dp).background(Toolbar).padding(horizontal=4.dp),
                verticalAlignment=Alignment.CenterVertically) {
                ToolIcon(Icons.Default.Close,"取消",::cancel)
                Column(Modifier.weight(1f).padding(start=12.dp)) {
                    Text(if(m.editing) "编辑微博" else m.kind.title,color=BarText,fontSize=19.sp,lineHeight=23.sp)
                    Text(m.destinations.joinToString("、") { it.name },color=BarText.copy(alpha=.74f),fontSize=12.sp,lineHeight=16.sp,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(m.kind==PublishKind.NEW && !m.editing) Box {
                    IconButton(enabled=!m.pending,onClick={hide();more=true}) { Icon(Icons.Default.MoreVert,"发布选项",tint=BarText) }
                    DropdownMenu(more,{more=false}) {
                        if(m.photos.isEmpty() && m.delivered.isEmpty()) DropdownMenuItem(text={Text(if(m.video==null)"选择视频" else "更换视频")},onClick={
                            more=false
                            pickVideo.launch(androidx.activity.result.PickVisualMediaRequest(
                                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.VideoOnly))
                        })
                        DropdownMenuItem(text={Text("插入地点")},onClick={more=false;place=true})
                        if(m.video==null) DropdownMenuItem(text={Text("选择发布账号")},onClick={more=false;accounts=true})
                        if(m.delivered.isEmpty() && m.video==null) DropdownMenuItem(text={Text("定时发布")},onClick={more=false;chooseTime(context,m)})
                        if(m.scheduled>0L) DropdownMenuItem(text={Text("改为立即发布")},onClick={more=false;m.scheduled=0L})
                    }
                }
                IconButton(enabled=m.dirty && !m.pending,onClick=::save) {
                    Icon(Icons.Default.Drafts,"存草稿",tint=BarText.copy(alpha=if(m.dirty) 1f else .4f))
                }
            }
            if(m.post!=null) {
                val target=m.draft?.target
                val name=target?.name ?: m.post.author
                val body=remember(target,m.post) { plain(target?.text ?: m.post.html) }
                Text("@$name：$body",Modifier.fillMaxWidth().background(Tile).padding(horizontal=10.dp,vertical=7.dp),
                    color=Muted,fontSize=12.sp,lineHeight=18.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val height=if(m.photos.isEmpty() && m.video==null) maxHeight else 115.dp
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    PublishField(field,m,Modifier.fillMaxWidth().heightIn(min=height),onTouch={
                        if(panel!=null || !field.showSoftInputOnFocus) keyboard()
                    },onPick={ tools(if(it=="@") EditorPanel.PEOPLE else EditorPanel.TOPICS,it) })
                    m.video?.let { key(it){VideoDraft(m,it)} }
                    if(m.photos.isNotEmpty()) PublishPhotos(m,::photos)
                }
            }
            if(m.scheduled>0) Text("定时 · "+plannedTime(m.scheduled)+" · 当前账号",Modifier.padding(horizontal=12.dp),color=Aqua,fontSize=13.sp)
            if(m.photos.size>9) Text("已选 ${m.photos.size} 张。微博可能限制数量，发送失败时保留原稿。",Modifier.padding(horizontal=12.dp),color=Muted,fontSize=12.sp)
            m.error?.let { message ->
                Text(message,Modifier.padding(horizontal=12.dp,vertical=4.dp),color=Color(0xffef6464),fontSize=13.sp)
            }
            val count=publishLength(m.text)
            Row(Modifier.fillMaxWidth().height(38.dp).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                if(m.video!=null) Text("在微博客户端中确认发布",fontSize=13.sp,color=Aqua)
                else if(m.editing) Text("保留现有配图和可见范围",fontSize=13.sp,color=Muted)
                else if(m.kind==PublishKind.NEW) Box {
                    Row(Modifier.clip(RoundedCornerShape(15.dp)).background(Tile)
                        .clickable(enabled=!m.pending) { hide();scopeMenu=true }.height(26.dp).padding(horizontal=9.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Icon(when(m.audience) {
                            Audience.PUBLIC -> Icons.Default.Public
                            Audience.PRIVATE -> Icons.Default.Lock
                            Audience.FRIENDS -> Icons.Default.People
                        },null,Modifier.size(16.dp),tint=Aqua)
                        Text(m.audience.label,Modifier.padding(start=5.dp),fontSize=14.sp,color=Aqua)
                    }

                } else Row(Modifier.toggleable(m.dual,enabled=!m.pending) { m.dual=it },verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(m.dual,null,Modifier.size(26.dp),enabled=!m.pending)
                    Text(if(m.kind==PublishKind.REPOST) "同时评论" else "同时转发",Modifier.padding(start=4.dp),fontSize=14.sp,color=Ink)
                }
                Spacer(Modifier.weight(1f))
                if(m.importing) Text("正在导入媒体",fontSize=12.sp,color=Aqua)
                m.progress?.let { Text(it,fontSize=12.sp,color=Aqua) }
                Text("$count/${m.kind.limit}",Modifier.padding(horizontal=6.dp),fontSize=14.sp,
                    color=if(count>m.kind.limit) Color(0xffef6464) else Muted)
            }
            HorizontalDivider(color=Back)
            Row(Modifier.fillMaxWidth().background(CardBg).height(50.dp).padding(horizontal=4.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Action(R.drawable.publish_photos,"图片",!m.editing && !m.pending && m.video==null && m.photos.size<m.kind.images,::photos)
                Action(R.drawable.publish_mention,"@用户",!m.pending,{ tools(EditorPanel.PEOPLE) })
                Action(R.drawable.publish_topic,"话题",!m.pending,{ tools(EditorPanel.TOPICS) })
                if(panel==EditorPanel.FACES) IconButton(onClick=::keyboard) {
                    Icon(Icons.Default.Keyboard,"键盘",tint=Aqua)
                } else Action(R.drawable.publish_faces,"表情",!m.pending,{ tools(EditorPanel.FACES) })
                Spacer(Modifier.weight(1f))
                if(m.pending) CircularProgressIndicator(Modifier.padding(end=14.dp).size(22.dp),strokeWidth=2.dp,color=Aqua)
                else if(m.video!=null) Action(R.drawable.publish_send,"转到微博客户端",true,{ hide();videoConfirm=true },Aqua)
                else Action(R.drawable.publish_send,"发送",m.ready,{
                    hide()
                    if(m.scheduled>0 || m.destinations!=listOf(m.account) || m.delivered.isNotEmpty()) verify=true else send()
                },Aqua)
            }
            androidx.compose.animation.AnimatedVisibility(panel==EditorPanel.FACES,
                enter=androidx.compose.animation.expandVertically(expandFrom=Alignment.Bottom),
                exit=androidx.compose.animation.shrinkVertically(shrinkTowards=Alignment.Bottom)) {
                FacePanel(faces,store,field,Modifier.fillMaxWidth().height(panelHeight))
            }
        }
        if(picking) {
            var chosen by remember { mutableStateOf("") }
            PageMotion(remember {Any()},back={
                if(chosen.isNotBlank()) field.insert(chosen,marker)
                keyboard()
            }) {
                val leave=LocalExit.current
                PublishPicker(home,m,store,panel==EditorPanel.TOPICS,leave) {
                    chosen=it
                    leave()
                }
            }
        }
        if(reviewing) PhotoReview(m,m.review)
    }
    }
    if(place) PlaceChooser({place=false}) {field.insert(it)}
    if(videoConfirm) ConfirmAction("转到微博客户端","将选中视频和正文交给微博客户端。请在该应用核对账号、可见范围并手动发布。ShareRR 会保留草稿。",{videoConfirm=false}) {
        if(store.save(m)) continueVideo(context,m)
    }
    if(accounts) PublishAccounts(home,m) {accounts=false}
    if(verify) {
        val who=m.destinations.joinToString("、") { it.name+" ("+it.uid+")" }
        val text=if(m.scheduled>0) "计划在 "+plannedTime(m.scheduled)+" 通过 "+who+" 发布。系统省电或网络可能使发送延后，超出一天后转回草稿。"
            else "将通过 "+who+" 分别发布。"
        ConfirmAction("确认发布",text+" 可见范围为"+m.audience.label+"。",{verify=false}) {send()}
    }
    if(scopeMenu) AlertDialog(onDismissRequest={scopeMenu=false},title={Text("谁可以看")},
        text={
            Column {
                Audience.entries.forEach { value ->
                    Row(Modifier.fillMaxWidth().height(50.dp).clickable {
                        m.audience=value
                        scopeMenu=false
                    },verticalAlignment=Alignment.CenterVertically) {
                        RadioButton(value==m.audience,null)
                        Text(value.label,Modifier.padding(start=16.dp),fontSize=16.sp)
                    }
                }
            }
        },confirmButton={TextButton(onClick={scopeMenu=false}) { Text("取消") }})
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={ Text("保存草稿？") },
        text={ Text("下次打开此编辑页时可继续编辑。") },
        confirmButton={TextButton(onClick=::save) { Text("保存") }},
        dismissButton={
            Row {
                TextButton(onClick={confirm=false;keyboard()}) { Text("继续编辑") }
                TextButton(onClick={store.clear(m.key);m.cancel()}) { Text("放弃") }
            }
        })
}

@Composable private fun Action(icon:Int,label:String,enabled:Boolean,action:()->Unit,color:Color=Ink) {
    IconButton(onClick=action,enabled=enabled,modifier=Modifier.size(50.dp)) {
        Icon(painterResource(icon),label,Modifier.size(24.dp),tint=color.copy(alpha=if(enabled) 1f else .35f))
    }
}
