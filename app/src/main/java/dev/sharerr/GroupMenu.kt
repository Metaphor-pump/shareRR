package dev.sharerr

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

// Built-in shortcuts have stable identifiers. A user group can also be named 图片 or 视频.
internal enum class GroupShortcut(val title:String,val filter:Group?=null,val shelf:Shelf?=null) {
    ALL(Group.ALL.title,Group.ALL), MINE("我的微博"), UNREAD(Shelf.UNREAD.label,shelf=Shelf.UNREAD),
    ORIGINAL(Group.ORIGINAL.title,Group.ORIGINAL), CIRCLE(Shelf.CIRCLE.label,shelf=Shelf.CIRCLE),
    SPECIAL(Shelf.SPECIAL.label,shelf=Shelf.SPECIAL), MUTUAL(Group.MUTUAL.title,Group.MUTUAL),
    PHOTO(Group.PHOTO.title,Group.PHOTO), VIDEO(Group.VIDEO.title,Group.VIDEO)
}

internal data class GroupMenuPrefs(val grid:Boolean=true,val hidden:Set<String> = emptySet()) {
    fun visible(item:GroupShortcut)=item==GroupShortcut.ALL || item.name !in hidden
    fun show(item:GroupShortcut,on:Boolean)=copy(hidden=if(on) hidden-item.name else hidden+item.name)
    fun shortcuts(quick:Boolean)=GroupShortcut.entries.filter {
        visible(it) && (!quick || it.filter!=null && it!=GroupShortcut.PHOTO && it!=GroupShortcut.VIDEO)
    }
}

internal enum class Menu { NONE, GROUPS, QUICK }

internal fun groupColumns(width:Int,height:Int)=when {
    width<height -> if(width>320) 4 else 3
    width>320 -> 6
    else -> 4
}

// Run the first tap immediately. Use the gap between touch events, so the work to
// render the first tap and the duration of the second press do not change the decision.
@Composable internal fun Modifier.titleTaps(action:(second:Boolean)->Unit):Modifier {
    val tap by rememberUpdatedState(action)
    return semantics {
        role=Role.Button
        onClick { tap(false);true }
    }.pointerInput(Unit) {
        var lastUp=0L
        awaitEachGesture {
            val down=awaitFirstDown()
            down.consume()
            val second=lastUp!=0L && down.uptimeMillis-lastUp in
                viewConfiguration.doubleTapMinTimeMillis..viewConfiguration.doubleTapTimeoutMillis
            lastUp=0L
            val up=waitForUpOrCancellation() ?: return@awaitEachGesture
            up.consume()
            if(!second) lastUp=up.uptimeMillis
            tap(second)
        }
    }
}

private data class Choice(val title:String,val active:Boolean,val select:()->Unit)

@Composable internal fun BoxScope.GroupMenus(
    menu:Menu,home:HomeModel,account:Account,left:Boolean,close:()->Unit,pick:(Group)->Unit
) {
    val prefs=home.groupMenu
    val current=(home.switchingTo ?: home.group).name
    fun manage() {
        close()
        home.manageGroups()
    }
    fun changeLayout()=home.updateGroupMenu(prefs.copy(grid=!prefs.grid))
    fun shortcuts(quick:Boolean)=prefs.shortcuts(quick).map { entry ->
        Choice(entry.title,entry.filter?.name==current) {
            when {
                entry.filter!=null -> pick(entry.filter)
                entry.shelf!=null -> { close();home.library(entry.shelf) }
                else -> { close();home.showPerson(account.uid,account.name,account.avatar) }
            }
        }
    }
    fun custom()=home.groups.map { group -> Choice(group.title,group.name==current) { pick(group) } }
    val top=menu==Menu.GROUPS
    // Keep the title tappable while the sheet is moving, including the second tap of a refresh.
    androidx.compose.animation.AnimatedVisibility(menu!=Menu.NONE,
        enter=fadeIn(tween(180)),exit=fadeOut(tween(140))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=when {
            menu==Menu.QUICK -> .55f
            prefs.grid -> .60f
            else -> 0f
        })).clickable(interactionSource=null,indication=null,onClick=close))
    }
    // Measure the selected layout after the feed is ready. Opening only moves the
    // prepared panel. Keep its semantics and touch targets off screen until requested.
    val progress=animateFloatAsState(if(top) 1f else 0f,tween(if(prefs.grid) 250 else 150),label="顶栏分组")
    if(home.firstFeed.presented || top) {
        val hidden=if(top) Modifier else Modifier.clearAndSetSemantics {}
        Box(Modifier.graphicsLayer {
            val fraction=progress.value
            translationY=if(prefs.grid || fraction==0f) (fraction-1f)*size.height else 0f
            alpha=if(prefs.grid) 1f else fraction
            transformOrigin=TransformOrigin(0f,0f)
            scaleX=if(prefs.grid) 1f else .86f+.14f*fraction
            scaleY=scaleX
        }.then(hidden)) {
            if(prefs.grid) GroupGrid(shortcuts(false),custom(),::changeLayout,::manage)
            else Box(Modifier.padding(start=48.dp,end=12.dp,bottom=12.dp)) {
                GroupList(shortcuts(false)+custom(),false,::manage,::changeLayout)
            }
        }
    }
    val origin=TransformOrigin(if(left) .16f else .84f,.92f)
    androidx.compose.animation.AnimatedVisibility(menu==Menu.QUICK,
        Modifier.align(if(left) Alignment.BottomStart else Alignment.BottomEnd).padding(bottom=homeBarHeight).padding(16.dp),
        enter=scaleIn(tween(230),initialScale=.16f,transformOrigin=origin),
        exit=scaleOut(tween(185),targetScale=.16f,transformOrigin=origin)) {
        val fixed=shortcuts(true)
        GroupList(fixed.take(1)+custom()+fixed.drop(1),true,::manage,::changeLayout)
    }
}

@Composable private fun GroupGrid(
    defaults:List<Choice>,custom:List<Choice>,layout:()->Unit,manage:()->Unit
) {
    val window=LocalWindowInfo.current.containerSize
    val count=with(LocalDensity.current) { groupColumns(window.width.toDp().value.toInt(),window.height.toDp().value.toInt()) }
    Surface(color=CardBg) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal=12.dp).padding(bottom=10.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("默认分组",Modifier.weight(1f).padding(start=4.dp),color=Muted,fontSize=14.sp)
                Text("更改布局",Modifier.clickable(onClick=layout).padding(start=4.dp,end=8.dp,top=10.dp,bottom=10.dp),
                    color=Aqua,fontSize=14.sp)
                Text("分组管理",Modifier.clickable(onClick=manage).padding(horizontal=4.dp,vertical=10.dp),
                    color=Aqua,fontSize=14.sp)
            }
            GroupTiles(count,defaults)
            Text("我的分组",Modifier.padding(horizontal=4.dp,vertical=10.dp),color=Muted,fontSize=14.sp)
            GroupTiles(count,custom)
        }
    }
}

@Composable private fun GroupTiles(count:Int,choices:List<Choice>) {
    choices.chunked(count).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { item ->
                Text(item.title,Modifier.weight(1f).padding(horizontal=4.dp,vertical=8.dp)
                    .clip(RoundedCornerShape(18.dp)).background(if(item.active) Accent.copy(alpha=.16f) else Tile)
                    .semantics { selected=item.active }.clickable(onClick=item.select).padding(horizontal=4.dp,vertical=8.dp),
                    textAlign=TextAlign.Center,fontSize=14.sp,lineHeight=20.sp,
                    color=if(item.active) Aqua else Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            repeat(count-row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable private fun GroupList(choices:List<Choice>,quick:Boolean,manage:()->Unit,layout:()->Unit) {
    // The last action stays reachable even when the directory is taller than the window.
    val size=if(quick) Modifier.width(176.dp).heightIn(max=384.dp)
        else Modifier.widthIn(min=160.dp,max=340.dp).width(IntrinsicSize.Max)
    Surface(size,color=CardBg,shadowElevation=6.dp,shape=RoundedCornerShape(if(quick) 4.dp else 2.dp)) {
        Column {
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())) {
                choices.forEach { item ->
                    Text(item.title,Modifier.fillMaxWidth().heightIn(min=48.dp)
                        .background(if(item.active) Accent.copy(alpha=.17f) else Color.Transparent)
                        .semantics { selected=item.active }.clickable(onClick=item.select).padding(12.dp),
                        color=if(item.active) Aqua else Ink,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if(!quick) GroupAction("更改布局",layout)
            }
            HorizontalDivider(color=Muted.copy(alpha=.24f))
            GroupAction("分组管理",manage)
        }
    }
}

@Composable private fun GroupAction(text:String,click:()->Unit) {
    Text(text,Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(onClick=click).padding(12.dp),
        color=Aqua,fontSize=16.sp)
}
