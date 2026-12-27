package dev.sharerr

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

internal val homeBarHeight=46.dp

// Count only movement consumed by the timeline. Restoring a LazyListState at an
// offset, pulling at the top and opening the horizontal pager must leave the bar up.
internal class FeedBarScroll(private val threshold:Float):NestedScrollConnection {
    var hidden by mutableStateOf(false)
        private set
    private var travel=0f

    override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset {
        val dy=consumed.y
        if(dy*travel<0f) travel=0f
        travel+=dy
        if(abs(travel)>=threshold) {
            hidden=travel<0f
            travel=0f
        }
        return Offset.Zero
    }
}

@Composable internal fun HomePages(
    home:HomeModel,tabs:List<String>,enabled:Boolean,drawer:()->Unit,
    timeline:@Composable BoxScope.()->Unit
) {
    val center=home.messages
    if(center==null) {
        Box(Modifier.fillMaxSize(),content=timeline)
        return
    }
    // Other configurable items keep their shortcut actions.
    val messages=tabs.indexOf("消息")
    val feedPage=if(messages in 0 until tabs.indexOf("时间线")) 1 else 0
    val target=if(center.visible) 1-feedPage else feedPage
    val foreground by rememberUpdatedState(LocalForeground.current)
    val active=foreground && enabled
    BackHandler(active && center.visible) { center.visible=false }
    key(feedPage) {
        val pager=rememberPagerState(initialPage=target) { 2 }
        LaunchedEffect(pager,target) {
            // Keep observing if the user interrupts a tab animation with a drag.
            launch { pager.animateScrollToPage(target,animationSpec=tween(300)) }.join()
            snapshotFlow { if(pager.isScrollInProgress) null else pager.currentPage }.collect { page ->
                if(page!=null && page!=target) {
                    // A different destination may have opened during the fling.
                    if(!foreground) pager.scrollToPage(target)
                    else if(page==feedPage) center.visible=false
                    else home.openMessages()
                }
            }
        }
        HorizontalPager(pager,Modifier.fillMaxSize(),
            userScrollEnabled=active && (messages>=0 || center.visible)) { index ->
            val semantics=if(index==target) Modifier else Modifier.clearAndSetSemantics {}
            Box(Modifier.fillMaxSize().then(semantics)) {
                if(index==feedPage) timeline()
                else MessageHome(home,center,Modifier.fillMaxSize().padding(bottom=homeBarHeight).background(Back),drawer)
            }
        }
    }
}
