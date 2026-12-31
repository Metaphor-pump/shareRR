package dev.sharerr

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.core.content.edit

internal class ConversationSettings(c:Context,namespace:String,uid:String) {
    private val file=c.getSharedPreferences("$namespace-chats-$uid",Context.MODE_PRIVATE)
    var pinned by mutableStateOf(file.getStringSet("pinned",emptySet()).orEmpty().toSet())
        private set
    var blocked by mutableStateOf(file.getStringSet("blocked",emptySet()).orEmpty().toSet())
        private set
    var hidden by mutableStateOf(file.all.mapNotNull { (k,v) ->
        if(k.startsWith("hide-") && v is Long) k.drop(5) to v else null
    }.toMap())
        private set
    private var subscriptions by mutableStateOf(file.getStringSet("subscriptions",emptySet()).orEmpty().toSet())
    private var regular by mutableStateOf(file.getStringSet("regular",emptySet()).orEmpty().toSet())
    fun subscribed(item:InboxItem)=item.key in subscriptions || item.subscription && item.key !in regular
    fun categorize(item:InboxItem) {
        val add=!subscribed(item)
        subscriptions=if(add) subscriptions+item.key else subscriptions-item.key
        regular=if(add) regular-item.key else regular+item.key
        file.edit { putStringSet("subscriptions",subscriptions);putStringSet("regular",regular) }
    }
    fun pin(id:String) {
        pinned=if(id in pinned) pinned-id else pinned+id
        file.edit {putStringSet("pinned",pinned)}
    }
    fun block(id:String) {
        blocked=if(id in blocked) blocked-id else blocked+id
        file.edit {putStringSet("blocked",blocked)}
    }
    fun hide(id:String,whenSent:Long) {
        hidden=hidden+(id to whenSent)
        file.edit {putLong("hide-$id",whenSent)}
    }
    fun restore(id:String) {
        hidden=hidden-id
        file.edit {remove("hide-$id")}
        if(id in blocked) block(id)
    }
    fun removed(item:InboxItem)=item.key in blocked ||
        (hidden[item.key]?.let { item.actor.created<=it }==true)
    // Persist counts only. A drop on another device invalidates the old local
    // subtraction, even when the new count still exceeds the dismissed count.
    fun rememberSeen(raw:Unread,offsets:Unread) {
        file.edit {
            for((kind,count) in raw.counts) {
                val key="seen-"+kind.name
                if(offsets[kind]>0) {putInt(key,offsets[kind]);putInt(key+"-last",count)}
                else {remove(key);remove(key+"-last")}
            }
            if(offsets.follows>0) {
                putInt("seen-follows",offsets.follows);putInt("seen-follows-last",raw.follows)
            } else {remove("seen-follows");remove("seen-follows-last")}
        }
    }
    fun offsets(raw:Unread):Unread {
        fun count(key:String,value:Int)=if(value<file.getInt(key+"-last",0)) 0 else file.getInt(key,0).coerceIn(0,value)
        val result=Unread(raw.counts.mapValues { (kind,n) -> count("seen-"+kind.name,n) },
            count("seen-follows",raw.follows))
        rememberSeen(raw,result)
        return result
    }
    fun clear() {file.edit { clear() }} 
}

@Composable internal fun ChatOptions(home:HomeModel,item:InboxItem,close:()->Unit) {
    val options=home.conversations ?: return
    var deleting by remember {mutableStateOf(false)}
    val id=item.key
    if(deleting) ConfirmAction("删除本机会话","从本机列表移除，新消息到达时重新显示。微博上的聊天记录仍保留。",close) {
        options.hide(id,item.actor.created)
    } else AlertDialog(onDismissRequest=close,title={ Text(item.actor.name) },confirmButton={},text={
        Column {
            if(options.removed(item)) {
                DropdownMenuItem(text={Text("恢复会话")},onClick={options.restore(id);close()})
            } else {
                DropdownMenuItem(text={Text(if(id in options.pinned) "取消置顶" else "置顶会话（本机）")},
                    onClick={options.pin(id);close()})
                if(item.peer?.group==false && !item.peer.stranger)
                    DropdownMenuItem(text={Text(if(options.subscribed(item)) "移回普通私信" else "移入订阅消息")},
                        onClick={options.categorize(item);close()})
                DropdownMenuItem(text={Text("屏蔽会话（本机）")},onClick={ options.block(id);close() })
                DropdownMenuItem(text={Text("删除会话（本机）")},onClick={deleting=true})
            }
        }
    })
}
