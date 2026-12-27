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
    val known=home.messages?.chats?.rows?.firstOrNull { it.peer?.group==true && it.peer.id==link.id }?.peer
    var card by remember { mutableStateOf<GroupCard?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(link,account,refresh) {
        loading=true
        try { card=loadGroupCard(context,account,link) }
        catch(c:CancellationException) { throw c }
        catch(_:Exception) { card=null }
        finally { loading=false }
    }
    val info=card
    val name=info?.name ?: known?.name ?: link.name.ifBlank { "微博群" }
    val face=info?.face ?: known?.face.orEmpty()
    val joined=info?.joined ?: (known!=null || info?.owner==account.uid || info?.people?.any { it.uid==account.uid }==true)
    fun official() {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW,link.scheme.toUri()).setPackage("com.sina.weibo"))
        } catch(_:android.content.ActivityNotFoundException) { home.openFeature(link.web,"微博群") }
        catch(_:SecurityException) { home.openFeature(link.web,"微博群") }
    }
    Column(Modifier.fillMaxSize().background(Back)) {
        TitleBar("群信息",LocalExit.current) {
            ToolIcon(Icons.Default.Refresh,"刷新群信息") { if(!loading) refresh++ }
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
                SectionTitle("群简介")
                Text(info.summary.ifBlank { "暂无群简介" },Modifier.padding(horizontal=22.dp,vertical=8.dp),
                    color=if(info.summary.isBlank()) Muted else Ink)
            } else if(!loading) {
                Text("暂时无法获取完整群资料，可刷新或前往微博查看。",Modifier.padding(18.dp),color=Muted)
            }
        }
        HorizontalDivider(color=Tile)
        if(joined) TextButton(onClick={home.chat(ChatPeer(link.id,name,face,group=true))},modifier=Modifier.fillMaxWidth().height(56.dp)) {
            Text("进入群聊",color=Aqua)
        }
        TextButton(onClick=::official,modifier=Modifier.fillMaxWidth().height(56.dp)) {
            Text(if(joined) "在微博查看群信息" else "前往微博查看或申请加入",color=Aqua)
        }
    }
}
