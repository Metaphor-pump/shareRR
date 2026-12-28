package dev.sharerr

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

// Zoom is relative to the reading size, not the tiny rectangle produced by ContentScale.Fit.
internal class PhotoViewport(val width:Float,val height:Float,aspect:Float) {
    val center=Offset(width/2,height/2)
    val long=aspect>0f && aspect<.5f
    private val ratio=if(aspect>0f) aspect else width/height
    val fittedWidth=minOf(width,height*ratio)
    val fittedHeight=fittedWidth/ratio
    val baseScale=if(long) width/fittedWidth else 1f
    val start=if(long) Offset(0f,(width/ratio-height)/2) else Offset.Zero

    fun clamp(offset:Offset,zoom:Float):Offset {
        val x=((if(long) width else fittedWidth)*zoom-width).coerceAtLeast(0f)/2
        val y=((if(long) width/ratio else fittedHeight)*zoom-height)/2
        return Offset(offset.x.coerceIn(-x,x),when {
            y>0f -> offset.y.coerceIn(-y,y)
            long -> y
            else -> 0f
        })
    }
}

internal class PhotoGestureState(val view:PhotoViewport) {
    var zoom by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(view.start)
        private set
    private var motion:Job?=null
    private var flinging=false
    fun stop():Boolean {
        val moving=flinging
        flinging=false
        motion?.cancel()
        motion=null
        return moving
    }
    fun reset() {
        stop()
        zoom=1f
        offset=view.start
    }
    fun transform(point:Offset,factor:Float,delta:Offset) {
        val next=(zoom*factor).coerceIn(1f,6f).let { if(it<1.0001f) 1f else it }
        val pivot=point-view.center
        offset=view.clamp(pivot+(offset-pivot)*(next/zoom)+delta,next)
        zoom=next
    }
    fun doubleTap(scope:CoroutineScope,point:Offset) {
        stop()
        val target=when {
            zoom>1.01f -> 1f
            view.long -> 1.5f
            else -> 2.6f
        }
        motion=scope.launch {
            animate(zoom,target,animationSpec=tween(250,easing=FastOutSlowInEasing)) { value,_ ->
                transform(point,value/zoom,Offset.Zero)
            }
        }
    }
    fun fling(scope:CoroutineScope,velocity:Offset) {
        if(velocity.getDistance()<50f) return
        stop()
        flinging=true
        motion=scope.launch {
            var previous=Offset.Zero
            AnimationState(Offset.VectorConverter,Offset.Zero,velocity).animateDecay(exponentialDecay()) {
                val delta=value-previous
                // Decay starts at time zero. Only stop at a boundary after a real step.
                if(delta==Offset.Zero) return@animateDecay
                previous=value
                val next=view.clamp(offset+delta,zoom)
                if(next==offset) cancelAnimation() else offset=next
            }
            flinging=false
        }
    }
}

// Decide ownership before the pager consumes horizontal motion. At reading size a horizontal
// swipe still changes pages, while a vertical swipe on a long photo scrolls its contents.
internal fun Modifier.photoGestures(state:PhotoGestureState,scope:CoroutineScope)=pointerInput(state) {
    awaitEachGesture {
        val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
        if(state.stop()) down.consume()
        val speed=VelocityTracker()
        speed.addPosition(down.uptimeMillis,down.position)
        var dragging=false
        var pinching=false
        while(true) {
            val event=awaitPointerEvent(PointerEventPass.Initial)
            val change=event.changes.first()
            val fingers=event.changes.count { it.pressed }
            if(fingers==0) {
                if(dragging) {
                    change.consume()
                    if(!pinching) {
                        speed.addPosition(change.uptimeMillis,change.position)
                        val v=speed.calculateVelocity()
                        state.fling(scope,Offset(v.x,v.y))
                    }
                }
                break
            }
            if(fingers>=2) {
                dragging=true
                pinching=true
            }
            if(!pinching) speed.addPosition(change.uptimeMillis,change.position)
            var delta=event.calculatePan()
            if(!dragging) {
                val travel=change.position-down.position
                if(travel.getDistance()<=viewConfiguration.touchSlop) continue
                if(state.zoom<=1f && (!state.view.long || abs(travel.x)>abs(travel.y))) break
                delta=travel*(1f-viewConfiguration.touchSlop/travel.getDistance())
                dragging=true
            }
            val focus=event.calculateCentroid(useCurrent=false)
            if(focus.x.isFinite() && focus.y.isFinite())
                state.transform(focus,event.calculateZoom(),delta)
            event.changes.forEach { it.consume() }
        }
    }
}
