package dev.sharerr

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil3.compose.AsyncImage

// Search the named place only after a tap. Reading a post needs no location permission.
private fun openMap(context:android.content.Context,home:HomeModel,place:PostPlace) {
    val query=listOf(place.city,place.name).distinct().joinToString(" ").trim()
    val intent=Intent(Intent.ACTION_VIEW,("geo:0,0?q="+Uri.encode(query)).toUri())
    try { context.startActivity(intent) }
    catch(_:ActivityNotFoundException) { home.notify("未找到可用的地图应用") }
    catch(_:SecurityException) { home.notify("系统未允许打开地图") }
}

@Composable internal fun PlaceTag(home:HomeModel,place:PostPlace) {
    val night=LocalPalette.current.night
    val context=LocalContext.current
    Row(Modifier.padding(top=12.dp,bottom=2.dp).heightIn(min=24.dp).clip(CircleShape)
        .border(1.dp,if(night) Color(0xff505050) else Color(0xffdddddd),CircleShape)
        .clickable {
            when {
                place.container.isNotEmpty() -> home.library(Shelf.PLACE,title=place.name,place=place)
                place.web.isNotBlank() -> home.openFeature(place.web,place.name)
                else -> openMap(context,home,place)
            }
        }.padding(horizontal=4.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(18.dp),contentAlignment=Alignment.Center) {
            Box(Modifier.size(16.dp).background(Color(0xff378cff),CircleShape),contentAlignment=Alignment.Center) {
                Icon(Icons.Default.LocationOn,"地点",Modifier.size(12.dp),tint=Color.White)
            }
        }
        Text(place.label,Modifier.weight(1f,fill=false).padding(horizontal=5.dp),
            color=if(night) Ink else Color(0xff666666),fontSize=12.sp,lineHeight=18.sp,
            maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable internal fun PlaceHeader(home:HomeModel,place:PostPlace,description:String,cover:String) {
    val context=LocalContext.current
    Column(Modifier.fillMaxWidth().background(CardBg)) {
        if(cover.isNotEmpty()) AsyncImage(cover,null,Modifier.fillMaxWidth().height(122.dp),contentScale=ContentScale.Crop)
        Column(Modifier.fillMaxWidth().padding(start=16.dp,top=16.dp,end=16.dp)) {
            Text(place.label,fontSize=16.sp,lineHeight=22.sp,color=Strong)
            val info=plain(description).ifBlank {place.summary}
            if(info.isNotBlank()) Text(info,Modifier.padding(top=6.dp),fontSize=13.sp,lineHeight=19.sp,color=Muted)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
            TextButton(onClick={home.openFeature(place.web,place.name)}) { Text("微博地点页") }
            TextButton(onClick={openMap(context,home,place)}) {
                Icon(Icons.Default.LocationOn,null,Modifier.size(17.dp))
                Text("地图")
            }
        }
        HorizontalDivider(color=Back,thickness=8.dp)
        Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
            Spacer(Modifier.width(3.dp).height(22.dp).background(Accent))
            Text("此地微博",Modifier.padding(start=12.dp),color=Ink,fontSize=14.sp)
        }
    }
}
