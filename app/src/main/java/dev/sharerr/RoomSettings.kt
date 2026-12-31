package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONObject

internal enum class RoomAction(val label:String,val endpoint:String) {
    NICK("修改本群昵称","groupchat/update_nick.json"),
    ANNOUNCE("发布群公告","groupchat/send_bulletin.json"),
    INVITE("邀请加入群聊","groupchat/join.json"),
    REMOVE("移出群聊","groupchat/kick.json"),
    PROMOTE("设为管理员","groupchat/add_admin.json"),
    DEMOTE("取消管理员","groupchat/delete_admin.json"),
    QUIET("开启群消息免打扰","groupchat/update_user_settings.json"),
    NOTIFY("关闭群消息免打扰","groupchat/update_user_settings.json")
}

internal data class RoomChange(val action:RoomAction,val person:ChatParticipant?=null,val value:String="") {
    fun allowed(uid:String,card:GroupCard):Boolean {
        val target=person?.uid.orEmpty()
        val member=card.people.any { it.uid==target }
        val other=target.matches(digits) && !target.startsWith("0") && target!=uid &&
            target!=card.owner && target !in card.superAdmins
        return when(action) {
            RoomAction.NICK -> true
            RoomAction.QUIET -> card.muted==false
            RoomAction.NOTIFY -> card.muted==true
            RoomAction.ANNOUNCE -> card.manages(uid)
            RoomAction.INVITE -> other && !member && !card.manages(target) && card.access!=GroupAccess.FULL &&
                (!card.inviteDisabled || card.manages(uid))
            RoomAction.REMOVE -> other && member && card.manages(uid) && (uid==card.owner || !card.manages(target))
            RoomAction.PROMOTE -> other && member && uid==card.owner && target !in card.admins &&
                card.admins.size<card.maxAdmins
            RoomAction.DEMOTE -> other && member && uid==card.owner && target in card.admins
        }
    }

    fun request(id:String,uid:String,card:GroupCard):Submission {
        require(id.matches(digits) && uid.matches(digits) && allowed(uid,card))
        val fields=when(action) {
            RoomAction.NICK -> mapOf("nick" to value.trim().also { require(it.length in 1..30) })
            RoomAction.ANNOUNCE -> mapOf("content" to value.trim().also { require(it.length in 1..1000) },
                "scheme" to card.bulletinLink)
            RoomAction.INVITE,RoomAction.REMOVE -> mapOf("uids" to requireNotNull(person).uid)
            RoomAction.PROMOTE,RoomAction.DEMOTE -> mapOf("admin_uid" to requireNotNull(person).uid)
            RoomAction.QUIET,RoomAction.NOTIFY -> mapOf("user_custom_msg_setting" to if(action==RoomAction.QUIET) "0" else "1")
        }
        return Submission(action.endpoint,fields+("id" to id))
    }
}

internal fun roomResult(data:JSONObject?,action:RoomAction):String {
    if(data==null) invalidResponse()
    val error=data.value("error").ifBlank { data.value("error_msg") }
    if(error.isNotBlank() || data.optInt("error_code")!=0 || data.has("result") && !data.flag("result"))
        throw RemoteIssue(RemoteIssue.Kind.WEB,error.takeIf { it.length in 1..90 && '<' !in it } ?: "微博拒绝了操作")
    if(action==RoomAction.INVITE && data.optJSONArray("need_validate_invite_uids")?.length()?.let {it>0}==true)
        return "邀请已提交，等待群主同意"
    if(!data.flag("result") && !data.flag("ok")) invalidResponse()
    return action.label+"成功"
}

@Composable internal fun RoomSettings(home:HomeModel,link:ChatGroupLink,account:Account,card:GroupCard,refresh:()->Unit) {
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var dialog by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<RoomChange?>(null) }
    var busy by remember { mutableStateOf(false) }
    var nick by remember { mutableStateOf("") }
    LaunchedEffect(link) {
        try { nick=groupNicks(context,account,link.id)[account.uid].orEmpty() }
        catch(e:CancellationException) { throw e } catch(_:Exception) { /* Keep editing available. */ }
    }
    fun submit(edit:RoomChange) {
        if(busy || home.current!==link) return
        busy=true
        scope.launch {
            try {
                val result=submitRoomChange(context,account,link,edit) { home.verifyGroupAccount(account,link) }
                home.notify(result)
                dialog=""
                refresh()
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                home.notify(if(e is RemoteIssue && e.kind==RemoteIssue.Kind.WEB) e.message.orEmpty()
                    else "未确认操作结果，请刷新群资料后再试")
            } finally {busy=false}
        }
    }
    HorizontalDivider(color=Tile)
    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Column(Modifier.fillMaxWidth().background(CardBg)) {
        SettingRow(if(card.manages(account.uid)) "群成员与管理" else "全部群成员","查看成员和管理员",click={ if(!busy) dialog="members" })
        if(card.access!=GroupAccess.FULL && (!card.inviteDisabled || card.manages(account.uid)))
            SettingRow("邀请群成员","从关注列表选择",click={ if(!busy) dialog="invite" })
        SettingRow("我的本群昵称",nick,click={ if(!busy) {input=nick;dialog="nick"} })
        if(card.manages(account.uid)) SettingRow("编辑群公告",click={ if(!busy) {input=card.bulletin;dialog="bulletin"} })
        card.muted?.let { quiet ->
            ToggleRow("群消息免打扰",on=quiet) {
                if(!busy) pending=RoomChange(if(quiet) RoomAction.NOTIFY else RoomAction.QUIET)
            }
        }
    }
    if(dialog=="members" || dialog=="invite") {
        RoomPeople(home,account,link,card,dialog=="invite",close={dialog=""},choose={pending=it})
    } else if(dialog.isNotEmpty()) {
        val isNick=dialog=="nick"
        val action=if(isNick) RoomAction.NICK else RoomAction.ANNOUNCE
        val max=if(isNick) 30 else 1000
        AlertDialog(onDismissRequest={if(!busy) dialog=""},title={Text(action.label)},text={
            OutlinedTextField(input,{ if(it.length<=max) input=it },singleLine=isNick,
                minLines=if(isNick) 1 else 4,maxLines=if(isNick) 1 else 7,enabled=!busy,
                supportingText={Text("${input.length} / $max")})
        },confirmButton={TextButton(enabled=!busy && input.isNotBlank() && input.length<=max,
            onClick={pending=RoomChange(action,value=input)}) { Text("下一步") }},
            dismissButton={TextButton(enabled=!busy,onClick={dialog=""}) { Text("取消") }})
    }
    pending?.let { edit ->
        val target=edit.person?.let { it.name+"（UID "+it.uid+"）" } ?: edit.value
        AlertDialog(onDismissRequest={pending=null},title={Text(edit.action.label)},text={
            Text("群聊「"+card.name+"」\n"+target+"\n确认后将提交到微博。",Modifier.verticalScroll(rememberScrollState()))
        },confirmButton={TextButton(onClick={pending=null;dialog="";submit(edit)}) { Text("确认") }},
            dismissButton={TextButton(onClick={pending=null}) { Text("取消") }})
    }
}

@Composable private fun RoomPeople(home:HomeModel,account:Account,link:ChatGroupLink,card:GroupCard,
                                  inviting:Boolean,close:()->Unit,choose:(RoomChange)->Unit) {
    val context=LocalContext.current
    var rows by remember { mutableStateOf(emptyList<ChatParticipant>()) }
    var term by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var cursor by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ChatParticipant?>(null) }
    LaunchedEffect(page,retry) {
        busy=true
        failed=false
        try {
            if(inviting) {
                val query=LibraryQuery(Shelf.FOLLOWS,account.uid,page=page,cursor=cursor)
                val next=LibraryResult.parse(requireNotNull(home.collections).library(account,query),query)
                val added=next.rows.filterIsInstance<FoundUser>().map { ChatParticipant(it.id,it.name,it.avatar) }
                val joined=(rows+added).distinctBy { it.uid }
                more=next.hasNext && joined.size>rows.size
                cursor=next.token
                rows=joined
            } else {
                rows=loadChatMembers(context,account,ChatPeer(link.id,card.name,group=true))
            }
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { failed=true }
        finally { busy=false }
    }
    val matched=remember(term,rows) {
        rows.filter { term.isBlank() || it.name.contains(term,true) || it.nick.contains(term,true) ||
            it.uid.contains(term) || it.role.contains(term) }
    }
    AlertDialog(onDismissRequest=close,title={Text(if(inviting) "邀请群成员" else "群成员（${rows.size}）")},text={
        Column {
            OutlinedTextField(term,{term=it},singleLine=true,placeholder={Text("昵称、身份或 UID")})
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxWidth().heightIn(max=360.dp)) {
                items(matched,key={it.uid}) { person ->
                    Row(Modifier.fillMaxWidth().clickable {
                        if(inviting) choose(RoomChange(RoomAction.INVITE,person)) else selected=person
                    }.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        Avatar(person.face,person.name,Modifier.size(40.dp),person.uid)
                        Column(Modifier.weight(1f).padding(start=10.dp)) {
                            Text(person.name,color=Ink,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(listOf(person.role,person.nick,person.uid).filter {it.isNotBlank()}.joinToString(" · "),
                                color=Muted,fontSize=12.sp)
                        }
                    }
                }
                if(!busy) item {
                    when {
                        failed -> TextButton(onClick={retry++}) { Text("加载失败，重试") }
                        more -> TextButton(onClick={page++}) { Text("加载更多关注") }
                        matched.isEmpty() -> Text("没有匹配的用户")
                        !inviting && card.count>rows.size -> Text("微博仅返回了 ${rows.size} / ${card.count} 名成员")
                    }
                }
            }
        }
    },confirmButton={TextButton(onClick=close) { Text("关闭") }})
    selected?.let { who ->
        val full=remember(rows,card) { card.copy(people=rows.map {GroupPerson(it.uid,it.name,it.face)}) }
        ActionListDialog({selected=null}) {
            ActionListItem("查看个人主页") { selected=null;close();home.showPerson(who.uid,who.name,who.face) }
            for(action in listOf(RoomAction.PROMOTE,RoomAction.DEMOTE,RoomAction.REMOVE)) {
                val edit=RoomChange(action,who)
                if(edit.allowed(account.uid,full)) ActionListItem(action.label) {selected=null;choose(edit)}
            }
        }
    }
}
