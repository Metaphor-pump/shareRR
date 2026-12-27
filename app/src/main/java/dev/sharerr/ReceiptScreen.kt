package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable internal fun ReceiptScreen(home:HomeModel,center:MessageCenter) {
    val exit=LocalExit.current
    val active=LocalForeground.current
    val prefs=LocalPrefs.current
    val updated=center.checkedAt
    val stamp=remember(updated) {
        DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(updated))
    }
    val local=center.unread.filtered(prefs)
    LaunchedEffect(active) { if(active) center.poll() }
    Column(Modifier.fillMaxSize().background(Back)) {
        TitleBar("核对微博未读",exit) {
            ToolIcon(Icons.Default.Refresh,"重新核对") { center.poll() }
        }
        if(center.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Text(when {
                center.countError -> if(updated>0) "同步失败，显示 $stamp 的记录" else "未读数获取失败，可点右上角重试"
                updated>0 -> "上次核对 $stamp"
                else -> "正在读取微博未读数…"
            },Modifier.padding(16.dp),fontSize=13.sp,color=Muted)
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp)) {
                Text("消息类型",Modifier.weight(1f),fontSize=13.sp,color=Muted)
                Text("微博",Modifier.width(78.dp),fontSize=13.sp,color=Muted)
                Text("本机提示",Modifier.width(70.dp),fontSize=13.sp,color=Muted)
            }
            for(kind in InboxKind.tabs+listOf(InboxKind.CHATS,InboxKind.STRANGERS)) {
                val available=kind in center.server.counts
                Row(Modifier.fillMaxWidth().background(CardBg).clickable {
                    if(kind==InboxKind.CHATS) {
                        center.fetch(kind)
                        exit()
                    } else home.notice(kind)
                }.padding(horizontal=16.dp,vertical=17.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(kind.label,Modifier.weight(1f),fontSize=15.sp,color=Strong)
                    Text(if(available) center.server[kind].toString() else "—",Modifier.width(78.dp),color=Ink,fontSize=15.sp)
                    Text(if(available) local[kind].toString() else "—",Modifier.width(70.dp),color=Aqua,fontSize=15.sp)
                }
                HorizontalDivider(color=Back)
            }
            Text("点一行查看对应分类。微博未返回的数量显示为横线。这里只核对数量，不会自动打开私信。已在本机清除或关闭提醒的类别，提示数可能更少。",
                Modifier.padding(16.dp),fontSize=13.sp,lineHeight=20.sp,color=Muted)
            OutlinedButton(onClick={center.poll(restoreServerCounts=true)},enabled=!center.checking,
                modifier=Modifier.padding(horizontal=16.dp).fillMaxWidth()) {Text("按微博未读数恢复本机提示")}
        }
    }
}
