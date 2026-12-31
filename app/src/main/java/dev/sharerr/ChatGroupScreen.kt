package dev.sharerr

import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.*

@Composable internal fun ChatGroupScreen(home:HomeModel,link:ChatGroupLink) {
    val account=home.user ?: return
    val context=LocalContext.current
    val center=home.messages ?: return
    val known=(center.chats.rows+center.rooms.rows).firstOrNull { it.peer?.group==true && it.peer.id==link.id }?.peer
    var card by remember { mutableStateOf<GroupCard?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope=rememberCoroutineScope()
    var confirming by remember(link) { mutableStateOf(false) }
    var reason by remember(link) { mutableStateOf("") }
    var submitting by remember(link) { mutableStateOf(false) }
    val outcome=center.groupApplications[link.id]
    val active=LocalForeground.current && home.current===link && home.page==null
    val foreground by rememberUpdatedState(active)
    LaunchedEffect(link,account,refresh,active) {
        if(!active || submitting) return@LaunchedEffect
        loading=true
        try {
            card=loadGroupCard(context,account,link)
            if(card?.joined==true || (refresh>0 && card?.joined==false && outcome==JoinResult.Unknown))
                center.groupApplications.remove(link.id)
        }
        catch(c:CancellationException) { throw c }
        catch(_:Exception) { card=null }
        finally { loading=false }
    }
    val info=card
    val name=info?.name ?: known?.name ?: link.name.ifBlank { "微博群" }
    val face=info?.face ?: known?.face.orEmpty()
    val joined=info?.joined ?: (known!=null || info?.owner==account.uid || info?.people?.any { it.uid==account.uid }==true)
    fun enter() {
        if(account.sameSession(home.user) && home.current===link)
            home.chat(ChatPeer(link.id,name,face,group=true))
    }
    fun apply(access:GroupAccess) {
        if(submitting || loading || !active) return
        submitting=true
        confirming=false
        center.groupApplications[link.id]=JoinResult.Unknown
        scope.launch {
            try {
                val result=submitGroupJoin(context,account,link,access,reason) {
                    home.verifyGroupAccount(account,link)
                }
                if(!account.sameSession(home.user)) return@launch
                if(result==JoinResult.Joined) {
                    center.groupApplications.remove(link.id)
                    card=card?.copy(joined=true)
                    if(foreground) enter()
                } else center.groupApplications[link.id]=result
            } catch(c:CancellationException) { throw c }
            catch(_:RemoteIssue) { center.groupApplications[link.id]=JoinResult.Rejected("无法确认当前账号，请检查登录状态") }
            catch(_:Exception) { center.groupApplications[link.id]=JoinResult.Unknown }
            finally { submitting=false }
        }
    }
    if(confirming && info!=null && !joined) {
        val review=info.access==GroupAccess.REVIEW
        AlertDialog(onDismissRequest={confirming=false},title={Text(if(review) "申请加入群聊" else "加入群聊")},
            text={
                Column {
                    Text("使用 @${account.name} "+(if(review) "向「$name」发送申请，审核通过后可进入群聊。" else "加入「$name」并打开群聊？"))
                    if(review) OutlinedTextField(reason,{reason=it},label={Text("申请理由")},maxLines=3,
                        supportingText={Text("${reasonLength(reason)}/50")},isError=reasonLength(reason)>50)
                }
            },confirmButton={
                TextButton(enabled=!loading && (!review || reason.isNotBlank() && reasonLength(reason)<=50),
                    onClick={apply(info.access)}) {Text(if(review) "发送申请" else "加入并进入群聊")}
            },dismissButton={TextButton(onClick={confirming=false}) {Text("取消")}})
    }
    fun official() {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW,link.scheme.toUri()).setPackage("com.sina.weibo"))
        } catch(_:android.content.ActivityNotFoundException) { home.openFeature(link.web,"微博群") }
        catch(_:SecurityException) { home.openFeature(link.web,"微博群") }
    }
    Column(Modifier.fillMaxSize().background(Back)) {
        TitleBar("群信息",LocalExit.current) {
            ToolIcon(Icons.Default.Refresh,"刷新群信息") { if(!loading && !submitting) refresh++ }
        }
        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Accent)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().background(CardBg).padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                Avatar(face,name,Modifier.size(56.dp))
                Column(Modifier.padding(start=12.dp)) {
                    Text(name,color=Strong,fontSize=17.sp)
                    val owner=info?.owner.orEmpty()
                    if(owner.matches(digits) && owner!="0") {
                        val person=info?.people?.find { it.uid==owner }
                        Text("群主："+(person?.name ?: owner),Modifier.clickable { home.showPerson(owner) }.padding(vertical=4.dp),color=Aqua,fontSize=14.sp)
                    } else Text("群号：${link.id}",color=Muted,fontSize=14.sp)
                }
            }
            if(info!=null) {
                val count=if(info.count<0) "" else if(info.limit>0) "（${info.count}/${info.limit}）" else "（${info.count}）"
                SectionTitle("群成员$count")
                Row(Modifier.fillMaxWidth().padding(vertical=12.dp)) {
                    for(person in info.people.take(5)) {
                        Column(Modifier.weight(1f).clickable { home.showPerson(person.uid,person.name,person.face) },
                            horizontalAlignment=Alignment.CenterHorizontally) {
                            Avatar(person.face,person.name,Modifier.size(44.dp),person.uid)
                            Text(person.name,Modifier.padding(5.dp),color=Strong,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalDivider(color=Tile)
                if(info.bulletin.isNotBlank()) {
                    SectionTitle("群公告")
                    Box(Modifier.padding(horizontal=22.dp,vertical=8.dp)) {
                        Rich(info.bulletin.replace("\n","<br>"),home)
                    }
                }
                if(joined && !loading) RoomSettings(home,link,account,info) { refresh++ }
                SectionTitle("群简介")
                Text(info.summary.ifBlank { "暂无群简介" },Modifier.padding(horizontal=22.dp,vertical=8.dp),
                    color=if(info.summary.isBlank()) Muted else Ink)
            } else if(!loading) {
                Text("暂时无法获取完整群资料，可刷新或前往微博查看。",Modifier.padding(18.dp),color=Muted)
            }
        }
        HorizontalDivider(color=Tile)
        val button=Modifier.fillMaxWidth().height(52.dp)
        val hint=when {
            submitting -> "正在确认入群结果…"
            joined || loading -> ""
            outcome==JoinResult.Pending -> "申请已发送，等待审核。通过后请刷新群信息。"
            outcome==JoinResult.Unknown -> "暂时无法确认入群结果，请先刷新群信息。"
            outcome is JoinResult.Rejected -> outcome.message
            info?.access==GroupAccess.FULL -> "群成员已满"
            info?.access==GroupAccess.FOLLOW -> "需要先关注群关联账号"
            info?.access==GroupAccess.FAN -> "仅限铁粉申请加入"
            info?.access==GroupAccess.SPECIAL -> "该群需要在微博完成资格验证"
            else -> ""
        }
        if(hint.isNotEmpty()) Text(hint,Modifier.padding(12.dp),color=Muted,fontSize=14.sp)
        if(!submitting && !loading) {
            if(!joined && outcome==JoinResult.Pending && info?.joined==false && refresh>0)
                TextButton(onClick={center.groupApplications.remove(link.id)},modifier=button) { Text("申请未通过？重新填写",color=Muted) }
            when {
                joined -> TextButton(onClick=::enter,modifier=button) { Text("进入群聊",color=Aqua) }
                outcome==JoinResult.Pending || outcome==JoinResult.Unknown ->
                    TextButton(onClick={refresh++},modifier=button) {Text("刷新入群状态",color=Aqua)}
                info!=null && info.access in setOf(GroupAccess.DIRECT,GroupAccess.REVIEW) ->
                    TextButton(onClick={confirming=true},modifier=button) {
                        Text(if(info.access==GroupAccess.DIRECT) "加入群聊" else "申请加入群聊",color=Aqua)
                    }
            }
            if(!joined && info?.joined==null)
                TextButton(onClick=::enter,modifier=button) { Text("已是成员，尝试进入群聊",color=Aqua) }
            TextButton(onClick=::official,modifier=button) { Text("在微博查看群信息",color=Muted) }
        }
    }
}
