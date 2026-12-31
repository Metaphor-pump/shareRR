package dev.sharerr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONObject

data class GroupNotification(val id:String,val time:Long,val groupId:String,val title:String,val face:String,
    val body:String,val applicant:ChatParticipant?,val status:String,val warning:String)

internal fun parseGroupNotifications(data:JSONObject):List<GroupNotification> {
    if(!data.flag("result") || data.optInt("error_code")!=0 || data.has("error")) invalidResponse()
    val messages=data.optJSONArray("messages") ?: invalidResponse()
    fun String.validId()=takeIf { matches(digits) && !startsWith('0') }.orEmpty()
    val rows=(0 until messages.length()).mapNotNull { index ->
        val item=messages.optJSONObject(index) ?: return@mapNotNull null
        val id=item.value("idstr").ifBlank { item.value("id") }.validId()
        if(id.isBlank()) return@mapNotNull null
        val group=item.optJSONObject("group_info")
        val gid=item.value("gid").ifBlank { group?.value("id").orEmpty() }.validId()
        val raw=item.value("msg").trim()
        val msg=item.optJSONObject("msg") ?: if(item.optInt("type")==499 && raw.startsWith("{"))
            runCatching { JSONObject(raw) }.getOrNull() else null
        val title=msg?.value("title").orEmpty().ifBlank { group?.value("name").orEmpty() }
            .ifBlank { group?.value("system_name").orEmpty() }.ifBlank { "微博群 $gid".trim() }
        val face=safeImage(msg?.value("avatar").orEmpty()).ifBlank { safeImage(group?.value("round_avatar").orEmpty()) }
        val applicant=if(item.optInt("type")==421) {
            val user=item.optJSONObject("from_user")
            val uid=item.value("from_uid").ifBlank { user?.value("id").orEmpty() }.validId()
            ChatParticipant(uid,user?.value("screen_name").orEmpty().ifBlank { uid.ifBlank { "用户" } },
                safeImage(user?.value("profile_image_url").orEmpty()))
        } else null
        val status=if(applicant==null) "" else when(item.optInt("status")) {
            1 -> "待处理"
            2 -> "已同意"
            8 -> "已拒绝"
            else -> ""
        }
        val text=if(msg==null) raw else listOf(msg.value("content1"),msg.value("content2"))
            .filter(String::isNotBlank).joinToString("\n").ifBlank { msg.value("content") }
        val body=if(applicant!=null && text.isNotBlank()) "入群理由：$text" else text
        val time=item.optLong("time")
        GroupNotification(id,if(time in 1..9999999999L) time*1000 else time,gid,title,face,body,
            applicant,status,item.value("warning_message"))
    }
    if(messages.length()>0 && rows.isEmpty()) invalidResponse()
    return rows.asReversed().distinctBy { it.id }
}

internal fun reviewRequest(notice:GroupNotification,allow:Boolean):Submission {
    require(notice.status=="待处理" && !notice.applicant?.uid.isNullOrBlank())
    require(listOf(notice.id,notice.groupId).all { it.matches(digits) && !it.startsWith('0') })
    return Submission("groupchat/apply_check.json",mapOf("id" to notice.groupId,"mid" to notice.id,
        "status" to if(allow) "2" else "8"))
}

internal fun confirmReview(reply:JSONObject,notice:GroupNotification,allow:Boolean) {
    val message=reply.optJSONObject("message") ?: invalidResponse()
    if(reply.has("error") || reply.optInt("error_code")!=0 ||
        message.value("idstr").ifBlank {message.value("id")}!=notice.id ||
        message.value("gid")!=notice.groupId || message.optInt("status")!=(if(allow) 2 else 8)) invalidResponse()
}

internal class GroupNotifications(private val account:Account,private val api:MessageApi,owner:CoroutineScope):Destination {
    private val scope=CoroutineScope(owner.coroutineContext+SupervisorJob(owner.coroutineContext.job))
    val list=LazyListState()
    var rows by mutableStateOf(emptyList<GroupNotification>())
        private set
    var loading by mutableStateOf(false)
        private set
    var more by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var reviewing by mutableStateOf(false)
        private set
    fun canReview(notice:GroupNotification)=notice.status=="待处理" && !notice.applicant?.uid.isNullOrBlank() &&
        notice.applicant.uid!=account.uid && notice.groupId.isNotEmpty()
    fun review(notice:GroupNotification,allow:Boolean,show:(String)->Unit) {
        if(loading || reviewing || notice !in rows || !canReview(notice)) return
        reviewing=true
        scope.launch {
            try {
                api.reviewApplication(account,notice,allow)
                ensureActive()
                rows=rows.map { if(it==notice) it.copy(status=if(allow) "已同意" else "已拒绝") else it }
                show("已处理入群申请")
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                show(if(e is RemoteIssue && e.kind==RemoteIssue.Kind.WEB) e.message.orEmpty()
                    else "未确认审核结果，请刷新群通知后核对")
            } finally { reviewing=false }
        }
    }
    private var retryOlder=false
    init { fetch() }
    fun retry()=fetch(retryOlder)
    fun fetch(older:Boolean=false) {
        if(loading || reviewing || older && !more) return
        val cursor=if(older) rows.last().id else ""
        retryOlder=older
        loading=true
        error=null
        scope.launch {
            try {
                val page=api.groupNotifications(account,cursor)
                ensureActive()
                val prior=if(older) rows else emptyList()
                val merged=(prior+page).distinctBy { it.id }
                more=merged.size>prior.size
                rows=merged
                if(!older) list.requestScrollToItem(0)
            } catch(c:CancellationException) { throw c }
            catch(e:Exception) {
                error=if(e is RemoteIssue && e.kind==RemoteIssue.Kind.EXPIRED) "请重新登录后查看群通知" else "群通知加载失败"
            } finally { loading=false }
        }
    }
    override fun close() { scope.cancel() }
}

@Composable internal fun GroupNotificationScreen(home:HomeModel,page:GroupNotifications) {
    var decision by remember(page) { mutableStateOf<Pair<GroupNotification,Boolean>?>(null) }
    decision?.let { (item,allow) ->
        ConfirmAction(if(allow) "同意入群" else "拒绝入群",
            "确认"+(if(allow) "同意" else "拒绝")+item.applicant?.name+" 加入「"+item.title+"」？",
            {decision=null}) { page.review(item,allow,home::notify) }
    }
    Column(Modifier.fillMaxSize()) {
        if(page.reviewing) LinearProgressIndicator(Modifier.fillMaxWidth())
        TitleBar("群通知",LocalExit.current) {
            ToolIcon(Icons.Default.Refresh,"刷新群通知") { page.fetch() }
        }
        LazyColumn(state=page.list,modifier=Modifier.fillMaxSize()) {
            items(page.rows,key={it.id}) { notice ->
                Row(Modifier.fillMaxWidth().background(CardBg).clickable(enabled=notice.groupId.isNotEmpty(),
                    onClickLabel="查看群资料") { home.showChatGroup(ChatGroupLink(notice.groupId,notice.title)) }
                    .padding(16.dp)) {
                    Avatar(notice.face,notice.title,Modifier.size(44.dp))
                    Column(Modifier.padding(start=12.dp).weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text(notice.title,color=Strong,fontSize=16.sp)
                        notice.applicant?.let { who ->
                            Text(who.name+" 申请加入群聊",Modifier.clickable(enabled=who.uid.isNotEmpty()) {
                                home.showPerson(who.uid,who.name,who.face)
                            },color=Aqua,fontSize=14.sp)
                        }
                        if(notice.body.isNotBlank()) Text(notice.body,color=Ink,fontSize=14.sp,lineHeight=21.sp)
                        if(notice.warning.isNotBlank()) Text(notice.warning,color=MaterialTheme.colorScheme.error,fontSize=13.sp)
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            if(notice.time>0) Text(date(notice.time),color=Muted,fontSize=12.sp)
                            Spacer(Modifier.weight(1f))
                            if(page.canReview(notice)) {
                                TextButton(enabled=!page.reviewing && !page.loading,onClick={decision=notice to false}) {Text("拒绝")}
                                TextButton(enabled=!page.reviewing && !page.loading,onClick={decision=notice to true}) {Text("同意")}
                            } else if(notice.status.isNotBlank()) Text(notice.status,color=Aqua,fontSize=13.sp)
                        }
                    }
                }
                HorizontalDivider(color=Back)
            }
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp),contentAlignment=Alignment.Center) {
                    when {
                        page.loading -> CircularProgressIndicator(Modifier.size(24.dp))
                        page.error!=null -> TextButton(onClick=page::retry) { Text("${page.error}，点此重试") }
                        page.rows.isEmpty() -> Text("暂无群通知",color=Muted)
                        page.more -> TextButton(onClick={page.fetch(true)}) { Text("查看更早的群通知") }
                        else -> Text("没有更早的群通知了",color=Muted)
                    }
                }
            }
        }
    }
}
