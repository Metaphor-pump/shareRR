package dev.sharerr

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DrawerDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// The nested HorizontalPager consumes horizontal drags even at its first page.
// Decide the direction once, before the pager, without intercepting taps or vertical scrolls.
@Composable internal fun HomeDrawer(
    enabled:Boolean,swipeToOpen:Boolean,edgeOnly:Boolean,drawerContent:@Composable ()->Unit,
    content:@Composable (closed:Boolean,open:()->Unit)->Unit
) {
    val motion=remember { DetailMotion(false) }
    val visible by remember { derivedStateOf { motion.expansion>0f } }
    val scope=rememberCoroutineScope()
    fun settle(open:Boolean) {
        val target=if(open) 1f else 0f
        motion.settle(scope,target,90+(180*abs(motion.expansion-target)).toInt(),FastOutSlowInEasing) {}
    }
    BackHandler(enabled && visible) { settle(false) }
    val gesture=if(!enabled) Modifier else Modifier.pointerInput(motion,swipeToOpen,edgeOnly) {
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
            val start=motion.expansion
            if(start==0f && (!swipeToOpen || edgeOnly && down.position.x>28.dp.toPx())) return@awaitEachGesture
            val width=motion.width.coerceAtLeast(1f)
            val speed=VelocityTracker()
            speed.addPosition(down.uptimeMillis,down.position)
            var moving=false
            try {
                while(true) {
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    val change=event.changes.singleOrNull() ?: break
                    if(change.id!=down.id || change.isConsumed) break
                    speed.addPosition(change.uptimeMillis,change.position)
                    val delta=change.position-down.position
                    if(!moving && delta.getDistance()>viewConfiguration.touchSlop) {
                        if(abs(delta.x)<=abs(delta.y) || start==0f && delta.x<0f) break
                        moving=true
                    }
                    if(moving) {
                        change.consume()
                        motion.seek(start+delta.x/width)
                    }
                    if(!change.pressed) {
                        if(moving) {
                            val velocity=speed.calculateVelocity().x
                            val fling=abs(velocity)>440.dp.toPx() && abs(delta.x)>24.dp.toPx()
                            settle(if(fling) velocity>0 else motion.expansion>=.5f)
                            moving=false
                        }
                        break
                    }
                }
            } finally {
                if(moving) settle(start>=.5f)
            }
        }
    }
    Box(Modifier.fillMaxSize().then(gesture)) {
        Box(if(visible) Modifier.clearAndSetSemantics {} else Modifier) {
            content(!visible) { settle(true) }
        }
        if(visible) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha=motion.expansion }
                .background(DrawerDefaults.scrimColor)
                .clickable(interactionSource=null,indication=null,onClickLabel="关闭侧栏") { settle(false) })
        }
        val labels=if(visible) Modifier.semantics {
            paneTitle="侧栏"
            dismiss { settle(false);true }
        } else Modifier.clearAndSetSemantics {}
        Box(Modifier.onSizeChanged { motion.width=it.width.toFloat() }
            .graphicsLayer { translationX=(motion.expansion-1f)*size.width }.then(labels)) {
            drawerContent()
        }
    }
}
