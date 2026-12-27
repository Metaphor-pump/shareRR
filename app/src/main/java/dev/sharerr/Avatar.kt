package dev.sharerr

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.asPainter
import coil3.imageLoader
import coil3.memory.MemoryCache

// Only keep a pointer into Coil's existing memory cache. The actual request is always
// keyed by URL, so the previous thumbnail can never mask a changed or HD avatar.
internal val avatarKeys = LruCache<String, MemoryCache.Key>(256)

@Composable fun Avatar(url: String, name: String, modifier: Modifier, uid: String = "") {
    val prefs=LocalPrefs.current
    val shape=when(prefs.shape) {
        "圆角" -> RoundedCornerShape(7.dp)
        "方形" -> RectangleShape
        else -> CircleShape
    }
    val hidden=LocalHiddenAvatar.current
    var obscured by remember(hidden) { mutableStateOf(false) }
    val hide=if(hidden!=null) Modifier.onGloballyPositioned { coordinates ->
        obscured=(coordinates.positionInWindow()-hidden.topLeft).getDistance()<2f
    }.graphicsLayer { alpha=if(obscured) 0f else 1f } else Modifier

    val enabled=prefs[Option.AVATARS]
    val owner=uid.takeIf { it!="0" && it.matches(digits) }
    // Lazy layouts can reuse a slot for a different person, even one with the same name.
    key(owner, if(owner==null) url else null, enabled) {
        val context=LocalContext.current
        var last by remember(context) {
            val cached=if(enabled && owner!=null) avatarKeys.get(owner)?.let { context.imageLoader.memoryCache?.get(it) } else null
            mutableStateOf(cached?.image?.asPainter(context))
        }
        var failed by remember(url) { mutableStateOf(false) }
        val load=enabled && url.isNotBlank()
        val initial=last==null && (!load || failed)
        val slot=if(load) firstScreenImage(url) else null
        Box(modifier.then(hide).clip(shape).background(if(initial) Color(0xff416761) else Tile),
            contentAlignment=Alignment.Center) {
            if (load) AsyncImage(model=feedImageModel(url,slot),contentDescription=null,modifier=Modifier.fillMaxSize().then(slot?.position ?: Modifier),
                contentScale=ContentScale.Crop,placeholder=last,error=last,
                onSuccess={
                    last=it.painter
                    slot?.complete()
                    if(owner!=null) it.result.memoryCacheKey?.let { cacheKey -> avatarKeys.put(owner,cacheKey) }
                },onError={ failed=true;slot?.complete() })
            else last?.let { Image(it,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop) }
            if (initial) Text(name.take(1),color=Color.White,fontSize=15.sp)
        }
    }
}
