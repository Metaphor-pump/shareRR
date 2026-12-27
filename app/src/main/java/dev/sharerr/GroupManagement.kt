package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

@Composable internal fun ManageGroupActions(home:HomeModel,page:GroupDestination,create:()->Unit,local:()->Unit) {
    var more by remember { mutableStateOf(false) }
    TextButton(onClick=create) { Text("新建分组",color=BarText,fontSize=15.sp) }
    Box {
        val site=remember { MotionSite() }
        Box(Modifier.track(site)) {
            ToolIcon(Icons.Default.MoreVert,"更多分组操作") { more=true }
        }
        DropdownMenu(expanded=more,onDismissRequest={more=false}) {
            DropdownMenuItem(text={Text("新建本机分组")},onClick={more=false;local()})
            DropdownMenuItem(text={Text("从关注列表设置成员")},onClick={
                more=false
                home.library(Shelf.FOLLOWS,page.account.uid,"我的关注")
            })
            DropdownMenuItem(text={Text("微博分组管理")},onClick={
                more=false
                home.open("p/index?containerid=231093_-_selffollowed","微博关注管理",WebSync.GROUPS,site.frame())
            })
            DropdownMenuItem(text={Text("同步微博分组")},onClick={more=false;home.refreshGroups()})
            DropdownMenuItem(text={Text("恢复微博分组名称和顺序")},onClick={
                more=false
                page.order=null
                home.resetGroups()
            })
        }
    }
}

private class GroupDrag(val key:String,center:Float) {
    var center by mutableFloatStateOf(center)
}

@Composable internal fun ManageGroupRows(home:HomeModel,page:GroupDestination,members:(Group)->Unit,
    rename:(Group)->Unit,remove:(Group)->Unit) {
    val list=rememberLazyListState()
    val defaults=GroupShortcut.entries.drop(1)
    val headerSize=defaults.size+1
    val groups=remember(home.groups,page.order) { page.ordered(home.groups) }
    var drag by remember { mutableStateOf<GroupDrag?>(null) }
    val edge=with(LocalDensity.current) { 48.dp.toPx() }
    fun moveRow(active:GroupDrag) {
        val rows=list.layoutInfo.visibleItemsInfo.filter { it.index>=headerSize }
        val target=rows.minByOrNull { kotlin.math.abs(it.offset+it.size/2f-active.center) } ?: return
        page.move(home.groups,active.key,target.index-headerSize)
    }
    // Drag coordinates stay in the list viewport. A stationary finger near the edge scrolls
    // the directory, and updates the target even when no further touch event arrives.
    LaunchedEffect(drag) {
        val active=drag ?: return@LaunchedEffect
        while(true) {
            withFrameNanos { }
            val bottom=list.layoutInfo.viewportEndOffset
            val delta=when {
                active.center<edge -> (active.center-edge).coerceAtLeast(-edge)
                active.center>bottom-edge -> (active.center-bottom+edge).coerceAtMost(edge)
                else -> 0f
            }
            if(delta!=0f && list.scrollBy(delta*.16f)!=0f) moveRow(active)
        }
    }
    LazyColumn(state=list,modifier=Modifier.fillMaxSize()) {
        items(defaults,key={it.name}) { item ->
            val checked=home.groupMenu.visible(item)
            Row(Modifier.fillMaxWidth().background(CardBg).toggleable(checked,!page.busy,Role.Switch) {
                home.updateGroupMenu(home.groupMenu.show(item,it))
            }.heightIn(min=56.dp).padding(start=26.dp,end=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(item.title,color=Strong,fontSize=16.sp)
                if(item==GroupShortcut.UNREAD) Text("（本机未读）",Modifier.padding(start=8.dp),color=Muted,fontSize=12.sp)
                Spacer(Modifier.weight(1f))
                Switch(checked,null,Modifier.scale(.82f),colors=preferenceSwitch())
            }
        }
        item("ungrouped") {
            HorizontalDivider(color=Muted.copy(alpha=.2f))
            Row(Modifier.fillMaxWidth().background(CardBg).clickable(enabled=!page.busy) {
                home.library(Shelf.FOLLOWS,page.account.uid,"未分组",groupId="0")
            }.heightIn(min=56.dp).padding(start=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.FormatListBulleted,null,tint=Muted)
                Text("未分组",Modifier.padding(start=10.dp),color=Strong,fontSize=16.sp)
            }
        }
        itemsIndexed(groups,key={_,group -> group.name}) { index,group ->
            val key=group.name
            val floating=drag?.takeIf { it.key==key }
            val placement=if(floating==null) Modifier.animateItem(fadeInSpec=null,fadeOutSpec=null)
                else Modifier.zIndex(1f).graphicsLayer {
                    val item=list.layoutInfo.visibleItemsInfo.firstOrNull { it.key==key }
                    translationY=if(item!=null) floating.center-item.offset-item.size/2f else 0f
                    shadowElevation=6.dp.toPx()
                }
            val handle=if(group.locked || page.busy) Modifier else Modifier.semantics {
                contentDescription="拖动排序 "+group.title
                customActions=buildList {
                    if(index>0) add(CustomAccessibilityAction("上移") { page.move(home.groups,key,index-1) })
                    if(index<groups.lastIndex) add(CustomAccessibilityAction("下移") { page.move(home.groups,key,index+1) })
                }
            }.pointerInput(key,list) {
                detectVerticalDragGestures(onDragStart={
                    val row=list.layoutInfo.visibleItemsInfo.firstOrNull { it.key==key }
                    if(row!=null) drag=GroupDrag(key,row.offset+row.size/2f)
                },onDragEnd={drag=null},onDragCancel={drag=null}) { change,delta ->
                    val active=drag ?: return@detectVerticalDragGestures
                    change.consume()
                    active.center+=delta
                    moveRow(active)
                }
            }
            Row(placement.fillMaxWidth().background(CardBg).clickable(enabled=!page.busy) {
                if(group.local) members(group)
                else home.library(Shelf.FOLLOWS,page.account.uid,group.title,groupId=requireNotNull(group.gid))
            }.heightIn(min=56.dp).padding(end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(handle.size(50.dp,56.dp).padding(start=6.dp),contentAlignment=Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.FormatListBulleted,null,tint=Muted)
                }
                Text(group.title+if(group.local) " · 本机" else "",Modifier.weight(1f),fontSize=16.sp,
                    color=Strong,maxLines=1,overflow=TextOverflow.Ellipsis)
                (group.members?.size ?: group.memberCount)?.let {
                    Text("${it}人",Modifier.padding(horizontal=6.dp),color=Muted,fontSize=14.sp)
                }
                if(group.locked) Spacer(Modifier.width(80.dp))
                else {
                    IconButton(onClick={rename(group)},enabled=!page.busy,modifier=Modifier.size(40.dp)) {
                        Icon(Icons.Default.Edit,if(group.local) "编辑分组" else "修改本机名称",tint=Muted)
                    }
                    IconButton(onClick={remove(group)},enabled=!page.busy,modifier=Modifier.size(40.dp)) {
                        if(group.local) Icon(Icons.Default.Delete,"删除本机分组",tint=Muted)
                        else Icon(Icons.Default.VisibilityOff,"从列表隐藏",tint=Muted)
                    }
                }
            }
        }
    }
}
