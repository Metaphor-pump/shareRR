package dev.sharerr

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// The navigation stack retains only coordinates and an identity, never a view or a bitmap.
internal data class CardKey(val postId: String,val quotedId: String?)
class CardOrigin internal constructor(val bounds: Rect,val visible: Rect,internal val key: CardKey)

internal class CardSite(postId: String,quotedId: String?=null) {
    val key=CardKey(postId,quotedId)
    var coordinates: LayoutCoordinates?=null
    fun origin(): CardOrigin? {
        val node=coordinates?.takeIf { it.isAttached } ?: return null
        val bounds=Rect(node.positionInWindow(),node.size.toSize())
        val visible=node.boundsInWindow().intersect(bounds)
        return if (visible.isEmpty || !visible.isFinite) null else CardOrigin(bounds,visible,key)
    }
}

// One coordinate runs from the card (0) to the open page (1). Finger events set
// it synchronously. Only a release or a button press starts a time-based animation.
internal class DetailMotion(entered: Boolean) {
    var expansion by mutableFloatStateOf(if(entered) 1f else 0f)
        private set
    val moving by derivedStateOf { expansion < 1f }
    var leaving by mutableStateOf(false)
    var width=0f
    private var animation: Job?=null

    fun seek(value: Float) {
        if(leaving) return
        animation?.cancel()
        animation=null
        expansion=value.coerceIn(0f,1f)
    }

    fun drag(delta: Float) {
        if(width>0f) seek(expansion-delta/width)
    }

    fun settle(scope: CoroutineScope,target: Float,millis: Int,easing: Easing,done: ()->Unit) {
        animation?.cancel()
        animation=scope.launch {
            if(expansion!=target) animate(expansion,target,animationSpec=tween(millis,easing=easing)) { value,_ ->
                expansion=value
            }
            done()
        }
    }
}

internal class CardFlight(val origin: CardOrigin,val motion: DetailMotion,val layer: GraphicsLayer?) {
    var captured: CardOrigin?=null
}

internal val LocalCardFlight=compositionLocalOf<CardFlight?> { null }

@Composable internal fun rememberCardFlight(model: DetailModel?): CardFlight? {
    val origin=model?.origin ?: return null
    val motion=remember(model) { DetailMotion(model.entered) }
    // While reading, retain only the controller. Re-record on return
    // so newly loaded images and any layout changes are included in the landing.
    val layer=if(motion.moving) rememberGraphicsLayer() else null
    return remember(motion,layer) { CardFlight(origin,motion,layer) }
}

@Composable internal fun Modifier.cardSource(site: CardSite): Modifier {
    val tracked=onGloballyPositioned { site.coordinates=it }
    val flight=LocalCardFlight.current ?: return tracked
    val layer=flight.layer ?: return tracked
    if (flight.origin.key!=site.key) return tracked
    return tracked.drawWithContent {
        if (flight.captured==null) site.origin()?.let { current ->
            layer.record { this@drawWithContent.drawContent() }
            flight.captured=current
        }
        drawContent()
    }
}

// The clip covers the visible portion of the tapped card first. Position its contents
// from the uncut origin, so a partly scrolled post doesn't restart at its author row.
internal fun Modifier.transformCard(flight: CardFlight,viewport: MotionSite,back: Color): Modifier = drawWithContent {
    val t=flight.motion.expansion
    if (t>=1f) {
        drawContent()
        return@drawWithContent
    }
    val window=viewport.frame() ?: return@drawWithContent
    val screen=Rect(Offset.Zero,size)
    val target=flight.captured ?: flight.origin
    val raw=target.bounds.translate(-window.topLeft)
    val visible=target.visible.translate(-window.topLeft).intersect(screen)
    if (visible.isEmpty || raw.width<=0f || size.width<=0f) {
        drawContent()
        return@drawWithContent
    }
    val clip=lerp(visible,screen,t)
    val radius=8.dp.toPx()*(1f-t)
    val mask=Path().apply { addRoundRect(RoundRect(clip,CornerRadius(radius))) }
    val width=raw.width+(size.width-raw.width)*t
    val x=raw.left*(1f-t)
    val toolbar=56.dp.toPx()
    val y=raw.top+(toolbar-raw.top)*t
    clipPath(mask) {
        drawRect(back)
        val scale=width/size.width
        withTransform({
            // A clipped, very tall card must never pull the bottom action bar into the body.
            translate(x,(y-toolbar*scale).coerceAtLeast(0f))
            scale(scale,scale,Offset.Zero)
        }) { this@drawWithContent.drawContent() }
        // The preview moves from the uncut card, even when its title started offscreen.
        val layer=flight.layer
        if (layer!=null && flight.captured!=null && t<.66f) {
            val reveal=((t-.18f)/.48f).coerceIn(0f,1f)
            layer.alpha=1f-reveal*reveal*(3f-2f*reveal)
            val zoom=width/raw.width
            withTransform({
                translate(x,y)
                scale(zoom,zoom,Offset.Zero)
            }) { drawLayer(layer) }
        }
    }
}
