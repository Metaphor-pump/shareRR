package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

@Composable internal fun ChatHistoryScreen(home:HomeModel,page:ChatBrowser) {
    val chat=page.chat
    val exit=LocalExit.current
    val keyboard=LocalSoftwareKeyboardController.current
    val active=LocalForeground.current
    val directory=page.members
    fun leave() { keyboard?.hide(); page.stop(); exit() }
    fun earlier() { keyboard?.hide();page.earlier() }
    LaunchedEffect(active) { if(!active) page.stop() }
    Column(Modifier.fillMaxSize().background(Back)) {
        TitleBar(if(directory) "群成员" else "查找聊天记录",::leave)
        OutlinedTextField(page.term,page::edit,Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=8.dp),
            singleLine=true,placeholder={ Text(if(directory) "昵称或 UID" else "搜索消息内容或昵称",fontSize=15.sp) },
            leadingIcon={Icon(Icons.Default.Search,null)},
            trailingIcon={ if(page.term.isNotEmpty()) IconButton(onClick={page.edit("")}) {Icon(Icons.Default.Close,"清空关键词")} },
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={
                keyboard?.hide()
                if((if(directory) page.people.isEmpty() else page.matches.isEmpty()) && page.term.isNotBlank()) page.earlier()
            }))
        if(!directory) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=14.dp),
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                page.author?.let { who ->
                    InputChip(true,onClick={page.messagesFrom(null)},label={Text(who.name.ifBlank {who.uid})},
                        trailingIcon={Icon(Icons.Default.Close,"取消指定成员",Modifier.size(16.dp))})
                }
                ChatFilter.entries.forEach { choice ->
                    FilterChip(page.filter==choice,onClick={page.select(choice)},label={Text(choice.label)})
                }
            }
        }
        val count=if(directory) page.people.size else page.matches.size
        if(directory && page.loadingMembers) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(if(directory) "匹配 $count 人 · "+(if(page.memberError) "名册加载失败，仅显示聊天记录中的成员" else "来自群资料和聊天记录")
             else "匹配 $count 条 · 已查 ${chat.rows.size} 条消息",Modifier.padding(horizontal=16.dp,vertical=8.dp),
            fontSize=12.sp,color=Muted)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=page.list) {
            if(directory) items(page.people,key={ it.uid }) { who ->
                Row(Modifier.fillMaxWidth().background(CardBg)
                    .clickable {page.stop();home.showPerson(who.uid,who.name,who.face)}
                    .padding(start=16.dp,end=6.dp,top=9.dp,bottom=9.dp),verticalAlignment=Alignment.CenterVertically) {
                    AuthorAvatar(home,who.uid,who.name,who.face,Modifier.size(40.dp))
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Text(who.name.ifBlank {who.uid},maxLines=1,fontSize=15.sp,color=Strong,overflow=TextOverflow.Ellipsis)
                        Text(listOf(who.role,who.nick,"UID "+who.uid).filter(String::isNotBlank).joinToString(" · "),color=Muted,fontSize=12.sp)
                    }
                    TextButton(onClick={page.messagesFrom(who)}) {Text("发言")}
                    IconButton(enabled=who.name.isNotBlank() && !chat.sending,onClick={
                        chat.mention(who.name)
                        leave()
                    }) {Icon(Icons.Default.AlternateEmail,"提及"+who.name)}
                }
                HorizontalDivider(color=Back)
            } else items(page.matches,key={ it.id }) { line ->
                ChatMatch(chat,line,page.term.trim()) {
                    chat.locate(line.id)
                    leave()
                }
            }
            if(count==0 && chat.loaded && !page.searching) item {
                Text(if(chat.more) "当前记录中没有匹配项" else "没有找到匹配项",
                    Modifier.padding(16.dp),fontSize=14.sp,color=Muted)
            }
        }
        if(chat.more || chat.loading || page.searching || !chat.loaded) {
            Column(Modifier.fillMaxWidth().background(CardBg).padding(horizontal=12.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                if(page.searching || chat.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                val retry=page.problem ?: chat.error?.takeIf { !chat.loaded }
                if(retry!=null) Text(retry,fontSize=12.sp,color=Muted)
                else if(page.pages==5 && !page.searching) Text("本次已检查 5 页，可继续向前查找",fontSize=12.sp,color=Muted)
                when {
                    page.searching -> TextButton(onClick=page::stop) { Text("停止搜索") }
                    !chat.loaded -> TextButton(enabled=!chat.loading,onClick=chat::retry) { Text(if(chat.loading)"正在加载" else "重试") }
                    else -> TextButton(enabled=!chat.loading,onClick=::earlier) {
                        Text(if(directory) "查找更早的成员" else "搜索更早的消息")
                    }
                }
            }
        }
    }
}

@Composable private fun ChatMatch(chat:ChatModel,line:ChatLine,term:String,choose:()->Unit) {
    val mine=line.uid==chat.account.uid
    val name=if(mine) chat.account.name else line.name.ifBlank {line.uid.ifBlank {chat.peer.name}}
    val icon=if(mine) chat.account.avatar else line.face
    val color=Accent
    val body=remember(line,term,color) {
        val value=line.readable.ifBlank {if(line.photo.isNotEmpty()) "[图片]" else "[附件]"}
        val start=if(term.isBlank()) -1 else value.indexOf(term,ignoreCase=true)
        val first=(start-18).coerceAtLeast(0)
        buildAnnotatedString {
            if(first>0) append("…")
            val offset=length
            append(value.drop(first))
            if(start>=0) addStyle(SpanStyle(color=color),offset+start-first,offset+start-first+term.length)
        }
    }
    Row(Modifier.fillMaxWidth().background(CardBg).clickable(onClick=choose,onClickLabel="定位原消息")
        .padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Avatar(icon,name,Modifier.size(40.dp),line.uid)
        Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(name,Modifier.weight(1f),fontSize=14.sp,maxLines=1,color=Strong,overflow=TextOverflow.Ellipsis)
                Text(date(line.time),fontSize=11.sp,color=Muted)
            }
            Text(body,Modifier.padding(top=4.dp),fontSize=14.sp,lineHeight=20.sp,maxLines=2,color=Ink,overflow=TextOverflow.Ellipsis)
        }
        if(line.photo.isNotBlank()) AsyncImage(line.photo,null,Modifier.size(48.dp).clip(RoundedCornerShape(4.dp)),
            contentScale=ContentScale.Crop)
    }
    HorizontalDivider(color=Back)
}
