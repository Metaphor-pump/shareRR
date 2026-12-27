package dev.sharerr

import android.os.SystemClock
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException

// Coordinates are in window space so a toolbar, a chip in a list and a bottom
// action all expand from their actual hit location. Do not retain a View.
internal class LaunchSites {
    private var last=Offset.Unspecified
    private var time=0L
    var cover:Rect?=null
    private val frames=WeakHashMap<Any,Offset>()
    fun down(point:Offset) { last=point; cover=null; time=SystemClock.uptimeMillis() }
    // A drawer command has no point of expansion. The next pointer down restores tap origins.
    fun fromDrawer() { last=Offset.Unspecified }
    fun contains(key:Any)=key in frames
    fun source(key:Any)=frames.getOrPut(key) {
        if(SystemClock.uptimeMillis()-time<1000) last else Offset.Unspecified
    }
    fun forget(key:Any) { frames.remove(key) }
}
internal val LocalLaunchSites=staticCompositionLocalOf { LaunchSites() }
internal val LocalExit=compositionLocalOf<()->Unit> { {} }
internal val LocalForeground=compositionLocalOf { true }

internal fun Modifier.watchLaunches(sites:LaunchSites)=pointerInput(sites) {
    awaitEachGesture {
        val event=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
        sites.down(event.position)
    }
}

// Never scale the hit targets or remeasure a list as the opening changes shape.
internal fun Modifier.revealPage(motion:DetailMotion,viewport:MotionSite,point:Offset,source:Rect?)=drawWithContent {
    val t=motion.expansion
    if(t>=1f) { drawContent();return@drawWithContent }
    if(t<=0f) return@drawWithContent
    val screen=Rect(Offset.Zero,size)
    val origin=viewport.frame()?.topLeft ?: Offset.Zero
    val center=if(point.isSpecified) Offset((point.x-origin.x).coerceIn(0f,size.width),
        (point.y-origin.y).coerceIn(0f,size.height)) else Offset(size.width,size.height/2)
    val r=22.dp.toPx()
    val start=(source?.translate(-origin) ?: Rect(center,r)).intersect(screen)
    if(!point.isSpecified || start.isEmpty) {
        withTransform({translate((1f-t)*size.width,0f)}) { this@drawWithContent.drawContent() }
        return@drawWithContent
    }
    val frame=lerp(start,screen,t)
    val mask=Path().apply { addRoundRect(RoundRect(frame,CornerRadius(r*(1f-t)))) }
    val zoom=if(source==null) .75f+.25f*t else maxOf(frame.width/size.width,frame.height/size.height)
    clipPath(mask) {
        withTransform({
            translate(frame.center.x-screen.center.x*zoom,frame.center.y-screen.center.y*zoom)
            scale(zoom,zoom,Offset.Zero)
        }) { this@drawWithContent.drawContent() }
    }
}

@Composable internal fun PageMotion(
    page:Any,back:()->Unit,source:Rect?=null,intercept:Boolean=false,enabled:Boolean=true,
    onIntercept:()->Unit={},overlay:@Composable (Float)->Unit={},fromRight:Boolean=false,
    content:@Composable (Float)->Unit
) {
    val active=LocalForeground.current && enabled
    val sites=LocalLaunchSites.current
    val viewport=remember(page) { MotionSite() }
    val motion=remember(page) { DetailMotion(!active || sites.contains(page)) }
    val origin=remember(page) {
        val anchor=sites.source(page)
        if(fromRight) Offset.Unspecified else source?.center ?: anchor
    }
    val scope=rememberCoroutineScope()
    val threshold=with(LocalDensity.current) { 98.dp.toPx() }
    val pop by rememberUpdatedState(back)
    val isCurrent by rememberUpdatedState(LocalForeground.current)
    val exit:()->Unit=remember(page) { {
        if(!motion.leaving && isCurrent) {
            motion.leaving=true
            motion.settle(scope,0f,(motion.expansion*if(source!=null) 330 else 255).toInt().coerceAtLeast(80),
                FastOutSlowInEasing) {
                if(isCurrent) {
                    sites.forget(page)
                    pop()
                } else {
                    motion.leaving=false
                    motion.seek(1f)
                }
            }
        }
    } }
    fun restore() {
        if(!motion.leaving) motion.settle(scope,1f,176,LinearOutSlowInEasing) {}
    }
    fun commit() {
        if(intercept) { restore();onIntercept() } else exit()
    }
    LaunchedEffect(page) {
        if(motion.expansion<1f && !motion.leaving)
            motion.settle(scope,1f,if(source!=null) 350 else 310,CubicBezierEasing(.26f,.05f,.2f,1f)) {}
    }
    PredictiveBackHandler(enabled=active) { events ->
        val initial=motion.expansion
        try {
            events.collect { motion.seek(initial*(1f-it.progress)) }
            commit()
        } catch(cancel:CancellationException) { restore();throw cancel }
    }
    val canSwipe=active && !motion.leaving && LocalPrefs.current[Option.SWIPE_BACK]
    val edgeStop by rememberUpdatedState<(Boolean)->Unit> {yes -> if(yes) commit() else restore()}
    // Let scrubbers and horizontal pagers own their normal drags. A rightward
    // drag that starts at the very left of the screen is reserved for navigation.
    val edge=if(!canSwipe) Modifier else Modifier.pointerInput(page) {
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
            if(down.position.x>22.dp.toPx() || motion.expansion<1f) return@awaitEachGesture
            var moving=false
            val velocity=androidx.compose.ui.input.pointer.util.VelocityTracker()
            velocity.addPosition(down.uptimeMillis,down.position)
            while(true) {
                val event=awaitPointerEvent(PointerEventPass.Initial)
                val move=event.changes.firstOrNull {it.id==down.id}
                if(move==null || event.changes.size!=1 || move.isConsumed) {
                    if(moving) edgeStop(false)
                    break
                }
                val offset=move.position-down.position
                velocity.addPosition(move.uptimeMillis,move.position)
                if(!moving && offset.getDistance()>viewConfiguration.touchSlop) {
                    if(offset.x<=kotlin.math.abs(offset.y)) break
                    moving=true
                }
                if(moving) {
                    move.consume()
                    motion.seek(1-offset.x/size.width.coerceAtLeast(1))
                }
                if(!move.pressed) {
                    if(moving) {
                        val v=velocity.calculateVelocity().x
                        edgeStop(v>=-1300f && (offset.x>threshold || offset.x>threshold*.25f && v>1300f))
                    }
                    break
                }
            }
        }
    }
    val gestures=Modifier.fillMaxSize().then(edge).track(viewport).onSizeChanged { motion.width=it.width.toFloat() }
        .draggable(rememberDraggableState(motion::drag),Orientation.Horizontal,
            enabled=canSwipe,
            onDragStopped={ speed ->
                val moved=(1f-motion.expansion)*motion.width
                if(speed>=-1300f && (moved>threshold || (moved>threshold*.25f && speed>1300f))) commit()
                else restore()
            })
    val consume=if(!motion.leaving) Modifier else Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while(true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
    CompositionLocalProvider(LocalExit provides exit) {
        Box(gestures.then(consume)) {
            val transition=if(origin.isSpecified) Modifier.revealPage(motion,viewport,origin,source)
                else Modifier.graphicsLayer { translationX=(1f-motion.expansion)*size.width }
            Box(Modifier.fillMaxSize().then(transition)) {
                content(if(source!=null) motion.expansion else 1f)
            }
            overlay(motion.expansion)
        }
    }
}
