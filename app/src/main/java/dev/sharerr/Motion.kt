package dev.sharerr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

// Read window coordinates on tap, after any list scroll or collapsing toolbar offset.
internal fun Modifier.track(site: MotionSite)=onGloballyPositioned(site::placed)

internal class MotionSite {
    private var node: LayoutCoordinates?=null
    fun placed(coordinates: LayoutCoordinates) { node=coordinates }
    fun frame(): Rect?=node?.takeIf { it.isAttached }?.let { Rect(it.positionInWindow(),it.size.toSize()) }
        ?.takeIf { !it.isEmpty && it.isFinite }
    fun single()=frame()?.let { mapOf(0 to it) }.orEmpty()
}

@Composable internal fun AuthorAvatar(home: HomeModel, uid: String, name: String, face: String, modifier: Modifier) {
    val site=remember { MotionSite() }
    Avatar(face,name,modifier.track(site).clickable(enabled=uid.matches(digits),onClickLabel="查看个人主页") {
        home.showPerson(uid,name,face,site.frame())
    },uid)
}

internal val LocalHiddenAvatar=compositionLocalOf<Rect?> { null }
internal val LocalProfileProgress=compositionLocalOf { 1f }

@Composable internal fun ProfileLayer(home: HomeModel, profile: ProfileModel) {
    val source=profile.origin
    val target=remember(profile) { MotionSite() }
    val density=LocalDensity.current
    var end by remember(profile) { mutableStateOf<Rect?>(null) }
    PageMotion(profile,back={if(home.current===profile) home.closePost()},source=source,overlay={ t ->
        val to=end
        if(source!=null && to!=null && t<1f) {
            val frame=lerp(source,to,t)
            val size=with(density) { to.width.toDp() }
            Avatar(profile.seed.face,profile.seed.name,Modifier.size(size).graphicsLayer {
                translationX=frame.center.x-this.size.width/2
                translationY=frame.center.y-this.size.height/2
                scaleX=frame.width/this.size.width
                scaleY=frame.height/this.size.height
            },profile.seed.uid)
        }
    }) { t ->
        Box(Modifier.fillMaxSize().background(Back).navigationBarsPadding().imePadding()) {
            CompositionLocalProvider(LocalProfileProgress provides t) { ProfileScreen(home,profile,target) }
        }
        SideEffect { target.frame()?.let { end=it } }
    }
}
