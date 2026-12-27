package dev.sharerr

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import coil3.Extras
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// One per account selection, including a cold launch. Recreating FeedScreen
// after a nested detail page must never hide the feed a second time.
internal class FeedOpening {
    var presented by mutableStateOf(false)
        private set
    fun present() { presented=true }
}

internal class FeedImages {
    private val waiting=mutableStateMapOf<Slot,Rect>()
    private var viewport by mutableStateOf<Rect?>(null)

    fun layout(list:Rect,bottomInset:Float) {
        // The bottom bar overlays the list, so rows behind it aren't visible.
        viewport=list.copy(bottom=list.bottom-bottomInset).takeUnless { it.isEmpty }
    }

    private fun ready():Boolean {
        val visible=viewport ?: return false
        return waiting.values.none { it.overlaps(visible) }
    }

    inner class Slot {
        private var finished=false
        val position=Modifier.onGloballyPositioned { coordinates ->
            val bounds=coordinates.boundsInWindow()
            if(!finished && !bounds.isEmpty) waiting[this]=bounds
            else waiting.remove(this)
        }
        fun complete() {
            finished=true
            waiting.remove(this)
        }
    }

    suspend fun awaitVisibleImages() {
        // The list is already mounted at its restored offset. Wait for its
        // actual painters, not duplicate prefetches at guessed image sizes.
        withTimeoutOrNull(4000L) {
            do {
                snapshotFlow { ready() }.first { it }
                // Commit the painter under the cover, then recheck after layout.
                withFrameNanos { }
                withFrameNanos { }
            } while(!ready())
        }
    }
}

internal val LocalFeedImages=compositionLocalOf<FeedImages?> { null }

@Composable internal fun firstScreenImage(source:Any):FeedImages.Slot? {
    val images=LocalFeedImages.current ?: return null
    val slot=remember(images,source) { images.Slot() }
    DisposableEffect(slot) { onDispose { slot.complete() } }
    return slot
}

private val cachedVariant=Extras.Key<String?>(null)

@Composable internal fun feedImageModel(url:String,slot:FeedImages.Slot?,variant:String?=null):Any {
    val context=LocalContext.current
    // Keep the same request after the cover disappears. A second model could
    // restart the painter and replace a cached variant on the very next frame.
    return remember(context,url,variant) {
        if(slot==null || !url.startsWith("https://")) url
        else ImageRequest.Builder(context).data(url)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .apply {
                if(variant!=null && variant!=url && variant.startsWith("https://"))
                    extras[cachedVariant]=variant
            }.build()
    }
}

// Coil checks memory and disk before fetching a single URL. When two sizes
// exist, give both local copies a chance before fetching the preferred one.
internal object FeedImageCache:Interceptor {
    override suspend fun intercept(chain:Interceptor.Chain):ImageResult {
        val request=chain.request
        val other=request.extras[cachedVariant] ?: return chain.proceed()
        val local=request.newBuilder().networkCachePolicy(CachePolicy.DISABLED).build()
        for(candidate in listOf(local,local.newBuilder().data(other).build())) {
            val result=chain.withRequest(candidate).proceed()
            if(result is SuccessResult) return result
        }
        return chain.proceed()
    }
}

@Composable fun FeedScreen(m:HomeModel,a:Account) {
    val start=m.firstFeed
    key(start) {
        val waiting=!start.presented
        val images=remember { FeedImages() }
        val inbox=m.messages?.visible==true
        var indicatorAt by remember { mutableLongStateOf(0L) }
        val covered=waiting && !inbox
        val ready=!waiting || !m.loading
        Box(Modifier.fillMaxSize()) {
            if(ready || inbox) {
                val shade=if(covered) Modifier.clearAndSetSemantics {} else Modifier
                Box(Modifier.fillMaxSize().then(shade)) {
                    FeedContent(m,a,if(waiting && ready) images else null)
                }
            }
            if(waiting && ready && !inbox) {
                LaunchedEffect(start) {
                    images.awaitVisibleImages()
                    // Avoid a one-frame flash when loading completes just as
                    // the delayed indicator is shown.
                    if(indicatorAt!=0L) delay((indicatorAt+200L-SystemClock.uptimeMillis()).coerceAtLeast(0L))
                    start.present()
                }
            }
            if(covered) {
                // One opaque surface for both the request and layout phases.
                // In particular, don't expose a tappable card under the loader.
                LaunchedEffect(start) { delay(300L);indicatorAt=SystemClock.uptimeMillis() }
                Box(Modifier.fillMaxSize().background(Back).pointerInput(Unit) {
                    awaitPointerEventScope { while(true) awaitPointerEvent().changes.forEach { it.consume() } }
                },contentAlignment=Alignment.Center) {
                    if(indicatorAt!=0L) CircularProgressIndicator(Modifier.size(24.dp),color=Accent,strokeWidth=2.dp)
                }
            }
        }
    }
}
