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
    val configured=remember(tabs) { homePages(tabs) }
    // A notification can still open the inbox when it was removed from the bar.
    val pages=if(home.homeTab=="消息" && "消息" !in configured) configured+"消息" else configured
    val target=pages.indexOf(home.homeTab).takeIf { it>=0 } ?: pages.indexOf("时间线")
    val foreground by rememberUpdatedState(LocalForeground.current && enabled)
    fun toFeed()=home.selectTab("时间线")
    BackHandler(foreground && home.homeTab!="时间线",onBack=::toFeed)
    LaunchedEffect(pages) { home.keepTabs(pages) }
    key(pages) {
        val pager=rememberPagerState(initialPage=target) { pages.size }
        LaunchedEffect(pager,target) {
            // A tap sets its destination up front. A drag commits only after settling,
            // so passing through a page neither requests focus nor starts its first load.
            if(pager.currentPage!=target || pager.currentPageOffsetFraction!=0f)
                launch { pager.animateScrollToPage(target,animationSpec=tween(300)) }.join()
            snapshotFlow { if(pager.isScrollInProgress) null else pager.currentPage }.collect { page ->
                if(page!=null && page!=target) {
                    if(!foreground) pager.scrollToPage(target)
                    else home.selectTab(pages[page])
                }
            }
        }
        HorizontalPager(pager,Modifier.fillMaxSize(),key={pages[it]},
            userScrollEnabled=foreground && pages.size>1) { index ->
            val title=pages[index]
            val selected=index==target
            val active=foreground && selected && pager.settledPage==index
            val semantics=if(selected) Modifier else Modifier.clearAndSetSemantics {}
            CompositionLocalProvider(LocalForeground provides active,LocalExit provides ::toFeed) {
                Box(Modifier.fillMaxSize().then(semantics)) {
                    if(title=="时间线") timeline()
                    else Box(Modifier.fillMaxSize().padding(bottom=homeBarHeight).background(Back)) {
                        if(title=="消息") {
                            home.messages?.let { MessageHome(home,it,Modifier.fillMaxSize(),drawer) }
                        } else {
                            LaunchedEffect(title) { home.prepareTab(title) }
                            when(val page=home.tabPage(title)) {
                                is SearchModel -> SearchScreen(home,page,asTab=true)
                                is LibraryModel -> LibraryScreen(home,page)
                                is DraftDestination -> DraftList(home,page)
                                is ProfileModel -> ProfileScreen(home,page,remember(page) { MotionSite() },inHome=true)
                                is ScanPage -> Scanner(home)
                            }
                        }
                    }
                }
            }
        }
    }
}
