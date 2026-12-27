package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal data class MemberGroups(val groups:List<Group>,val joined:Set<String>) {
    companion object {
        fun parse(json:JSONObject):MemberGroups {
            val data=json.requireSuccess().optJSONObject("data") ?: invalidResponse()
            val groups=Group.parse(data.optJSONArray("lists") ?: invalidResponse())
            // No listed field is valid for a user with no memberships. If
            // present, a malformed list must never be mistaken for removal.
            val ids=if(data.isNull("listed")) null else
                data.optJSONObject("listed")?.optJSONArray("lists") ?: invalidResponse()
            val joined=buildSet {
                for(i in 0 until (ids?.length() ?: 0)) {
                    val row=ids?.optJSONObject(i) ?: invalidResponse()
                    val gid=row.value("idstr").ifBlank { row.value("gid") }.ifBlank { row.value("id") }
                    if(!gid.matches(digits)) invalidResponse()
                    add(gid)
                }
            }
            return MemberGroups(groups,joined)
        }
    }
}

internal fun membership(uid:String,gid:String,add:Boolean):Submission {
    require(uid.matches(digits) && gid.matches(digits))
    val op=if(add) "groupsMemberAdd" else "groupsMemberDestory"
    return Submission("/friendships/"+op,mapOf("uid" to uid,"gid" to gid))
}

@Composable internal fun TextPrompt(title:String,current:String="",allowEmpty:Boolean=false,limit:Int=32,
        close:()->Unit,save:(String)->Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(onDismissRequest=close,title={Text(title)},
        text={ OutlinedTextField(text,{text=it.take(limit)},Modifier.fillMaxWidth(),singleLine=true) },
        dismissButton={TextButton(onClick=close) { Text("取消") }},
        confirmButton={TextButton(enabled=allowEmpty || text.isNotBlank(),onClick={close();save(text.trim())}) { Text("确定") }})
}

@Composable internal fun GroupsScreen(home:HomeModel,page:GroupDestination) {
    val person=page.person
    var local by remember {mutableStateOf(false)}
    var editing by remember {mutableStateOf<String?>(null)}
    var new by remember { mutableStateOf(false) }
    val edit=page.edit
    val active=LocalForeground.current
    var rename by remember { mutableStateOf<Group?>(null) }
    var remove by remember { mutableStateOf<Group?>(null) }
    val exit=LocalExit.current
    fun back() {
        if(page.busy) return
        if(page.pending(home.groups)) page.discard=true else exit()
    }
    androidx.activity.compose.BackHandler(enabled=active && page.busy) {}
    LaunchedEffect(page,page.revision) {
        if(person!=null) edit.load { home.readMembership(page) }
    }
    LaunchedEffect(active,page.saved) { if(active && page.saved) exit() }
    if(page.discard) {
        if(person!=null) ConfirmAction("放弃未保存的选择？","已经在微博生效的操作和新建的分组会保留。",
            {page.discard=false}) {exit()}
        else AlertDialog(onDismissRequest={page.discard=false},title={Text("是否更新分组顺序？")},
            text={Text("保存后，顶栏和悬浮菜单都会使用这个顺序。仅在本机生效。")},
            dismissButton={TextButton(onClick={page.discard=false;exit()}) { Text("不保存") }},
            confirmButton={TextButton(onClick={page.discard=false;home.saveGroupOrder(page);exit()}) {Text("确定")}})
    }
    Column(Modifier.fillMaxSize()) {
        TitleBar(if(person==null) "分组管理" else "设置分组",::back) {
            if(person==null && !page.busy) {
                ManageGroupActions(home,page,create={new=true},local={local=true})
            } else if(!page.busy) {
                val site=remember {MotionSite()}
                Box(Modifier.track(site)) {
                    ToolIcon(Icons.Default.Language,"微博分组管理") {
                        home.open("p/index?containerid=231093_-_selffollowed","微博关注管理",WebSync.GROUPS,site.frame())
                    }
                }
                ToolIcon(Icons.Default.CreateNewFolder,"新建本机分组") {local=true}
                ToolIcon(Icons.Default.Add,"新建分组") { if(!edit.loading) new=true }
            } else CircularProgressIndicator(Modifier.padding(horizontal=16.dp).size(20.dp),strokeWidth=2.dp,color=BarText)
            if(person!=null) TextButton(enabled=edit.dirty && !page.busy && !edit.loading,
                onClick={home.saveMembership(page)}) {
                Text("确定",color=BarText.copy(alpha=if(edit.dirty && !page.busy && !edit.loading) 1f else .45f))
            }
        }
        if(person==null) {
            ManageGroupRows(home,page,members={editing=it.name},rename={rename=it},remove={remove=it})
        } else MemberRows(page,person,home)
    }
    home.groups.firstOrNull {it.name==editing}?.let {group ->
        AlertDialog(onDismissRequest={editing=null},title={Text(group.title)},text={
            Column {
                Text("在用户主页的「设置分组」中添加成员",fontSize=13.sp,color=Muted)
                LazyColumn {
                    group.members.orEmpty().forEach { (uid,name) ->
                        item(uid) {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Text(name,Modifier.weight(1f).clickable {home.showPerson(uid,name);editing=null})
                                TextButton(onClick={home.localGroup(group.members(group.members!!-uid))}) {Text("移除")}
                            }
                        }
                    }
                }
            }
        },confirmButton={TextButton(onClick={editing=null}) {Text("完成")}})
    }
    if(local) TextPrompt("新建本机分组",limit=24,close={local=false}) { name ->
        val group=Group.local("local-"+java.util.UUID.randomUUID(),name)
        home.localGroup(group)
        if(person!=null) edit.toggle(group,person.uid)
    }
    if(new) TextPrompt("在微博新建分组",limit=16,close={new=false}) { name ->
        home.createGroup(page,name)
    }
    rename?.let { group -> TextPrompt(if(group.local) "编辑分组" else "编辑分组 · 本机别名",group.title,limit=24,close={rename=null}) {
        if(group.local) home.localGroup(group.withTitle(it)) else home.labelGroup(group,it)
    } }
    remove?.takeIf {it.local}?.let { group ->
        ConfirmAction("删除本机分组","确认删除「"+group.title+"」及本机成员列表？",{remove=null}) {home.localGroup(group,true)}
    }
    remove?.takeUnless {it.local}?.let { group -> ConfirmAction("隐藏分组","从本机列表隐藏「"+group.title+"」，微博上的分组和成员将保留。",{remove=null}) {
        home.labelGroup(group,"")
    } }
}

@Composable private fun MemberRows(page:GroupDestination,person:Person,home:HomeModel) {
    val edit=page.edit
    Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
        Avatar(person.face,person.name,Modifier.size(38.dp),person.uid)
        Text(person.name,Modifier.padding(start=12.dp).weight(1f),maxLines=1,fontSize=16.sp,color=Strong)
        if(edit.dirty) Text(if(edit.saving) "正在保存…" else "${edit.remaining} 项待保存",fontSize=13.sp,color=Muted)
    }
    if(edit.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    edit.failure?.let { message ->
        TextButton(enabled=!page.busy && !edit.loading,onClick={page.revision++}) { Text(message+" · 重新读取") }
    }
    val groups=edit.remote?.groups.orEmpty()+home.groups.filter {it.local}
    Text("可多选，点确定后保存。本机分组仅筛选关注流。",Modifier.padding(12.dp),fontSize=13.sp,color=Muted)
    LazyColumn {
        items(groups,key={it.name}) { g ->
            val enabled=!page.busy && (!edit.loading || g.local)
            Row(Modifier.fillMaxWidth().background(CardBg)
                .toggleable(edit.checked(g,person.uid),enabled,Role.Checkbox) {edit.toggle(g,person.uid)}
                .heightIn(min=56.dp).padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(g.title+if(g.local) " · 本机" else "",Modifier.weight(1f),color=Ink,fontSize=16.sp)
                if(edit.pending(g)) Text("待保存",fontSize=12.sp,color=Muted)
                Checkbox(edit.checked(g,person.uid),null,Modifier.padding(14.dp),enabled=enabled)
            }
            HorizontalDivider(color=Tile)
        }
        if(groups.isEmpty() && !edit.loading && edit.failure==null) item { Text("暂无分组",Modifier.padding(18.dp),color=Muted) }
    }
}
