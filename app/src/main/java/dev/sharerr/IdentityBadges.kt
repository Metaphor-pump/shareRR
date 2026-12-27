package dev.sharerr

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser
import coil3.compose.AsyncImage

internal val Verification.drawable:Int get()=when(this) {
    Verification.GOLD -> R.drawable.badge_gold
    Verification.YELLOW -> R.drawable.badge_yellow
    Verification.BLUE -> R.drawable.badge_blue
    Verification.GRAY -> R.drawable.badge_gray
    Verification.STAR -> R.drawable.badge_star
    Verification.PINK -> R.drawable.badge_pink
    Verification.NONE -> 0
}

private val badgeSize=Modifier.padding(start=4.dp).height(14.dp)
private val ranks=listOf("","I","II","III","IV","V","VI","VII","VIII","IX","X")

// A single row of badges after the ellipsized name. Some comment pictures
// already include the user's crown and must occupy one slot, not two.
@Composable internal fun IdentityBadges(identity:Identity,fan:FanBadge?=null,author:Boolean=false) {
    if(LocalPrefs.current[Option.BADGES]) {
        if(identity.mark!=Verification.NONE) Image(painterResource(identity.mark.drawable),identity.mark.label,
            badgeSize.width(14.dp))
        if(identity.rank in 1..ranks.lastIndex && fan?.withCrown!=true) Membership(identity)
        if(fan!=null) FanMark(fan)
    }
    if(author) Image(painterResource(R.drawable.badge_author),"博主",badgeSize.width(20.dp))
}

private val fanFiles=listOf(
    listOf(R.drawable.badge_iron_fan,R.drawable.member_0_bigfan1_1,R.drawable.member_0_bigfan1_2,
        R.drawable.member_0_bigfan1_3,R.drawable.member_0_bigfan1_4,R.drawable.member_0_bigfan1_5),
    listOf(R.drawable.badge_gold_fan,R.drawable.member_0_bigfan2_1,R.drawable.member_0_bigfan2_2,
        R.drawable.member_0_bigfan2_3,R.drawable.member_0_bigfan2_4),
    listOf(0,R.drawable.member_0_bigfan3_1,R.drawable.member_0_bigfan3_2,
        R.drawable.member_0_bigfan3_3,R.drawable.member_0_bigfan3_4)
)

@Composable private fun FanMark(fan:FanBadge) {
    val id=fanFiles[fan.tier.ordinal].getOrNull(fan.level) ?: 0
    val local=if(id!=0) painterResource(id) else null
    val width=when {
        fan.withCrown -> 42.dp
        fan.level==0 -> 22.dp
        else -> 34.dp
    }
    val size=badgeSize.width(width)
    when {
        local!=null && !fan.withCrown -> Image(local,fan.label,size)
        fan.icon.isNotEmpty() -> AsyncImage(fan.icon,fan.label,size,placeholder=local,error=local)
        else -> Box(size.background(Color(0xffb878ec),RoundedCornerShape(2.dp)),contentAlignment=Alignment.Center) {
            Text(fan.label,fontSize=8.sp,lineHeight=11.sp,color=Color.White,maxLines=1)
        }
    }
}

// Coordinates are in the 116 x 42 px reference frame at xxhdpi.
// Keep the rank editable independently of the crown artwork.
private class CrownArt(premium:Boolean) {
    private fun path(d:String)=PathParser.createPathFromPathData(d).asComposePath()
    val plate=path("M23,4 H102 Q105,4 106,6 L114,19 Q116,21 114,24 L106,37 Q105,39 102,39 H23 Z")
    val arrow=path("M94,5 H101 L111,21.5 L101,38 H94 L103,21.5 Z")
    val crown=path("M4,9 Q16,18 27,5 Q38,18 50,9 L45,34 Q27,37 9,34 Z")
    val base=path("M9,35 Q27,37 45,35 L44,39 Q26,41 10,39 Z")
    val star=path("M27,14 L30,19 L36,20 L31,25 L32,31 L27,28 L21,31 L22,25 L18,20 L24,19 Z")
    val rim=Color(0xfff9950b)
    val enamel=Brush.horizontalGradient(if(premium)
        listOf(Color(0xff16111e),Color(0xff50526a),Color(0xff17101b),Color(0xff3d4055),Color(0xff15101e))
        else listOf(Color(0xffcd4200),Color(0xffffdf59),Color(0xffee6603),Color(0xffffe668),Color(0xffed6008)),4f,50f)
    val paper=Brush.verticalGradient(listOf(Color(0xfffffae6),Color(0xfffff8cb),Color(0xffffcf63)),4f,39f)
    val jewels=listOf(Offset(4.5f,8f),Offset(27f,5f),Offset(49.5f,8f))
    val text=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.create("serif",Typeface.BOLD_ITALIC)
        textAlign=Paint.Align.CENTER
        color=if(premium) 0xffc72b00.toInt() else 0xffde5100.toInt()
        textSize=26f
        isFakeBoldText=true
    }
}

@Composable private fun Membership(identity:Identity) {
    val art=remember(identity.superVip) { CrownArt(identity.superVip) }
    val rank=ranks[identity.rank]
    val label=(if(identity.superVip) "超级会员" else "会员")+identity.rank+"级"
    Canvas(badgeSize.width(39.dp).semantics {contentDescription=label}) {
        scale(size.width/116f,size.height/42f,Offset.Zero) {
            drawPath(art.plate,art.paper)
            drawPath(art.plate,art.rim,style=Stroke(1.5f))
            drawPath(art.arrow,Color(0xffffd26d))
            drawPath(art.arrow,art.rim,style=Stroke(1f))
            drawPath(art.crown,art.enamel)
            drawPath(art.crown,art.rim,style=Stroke(1.4f))
            drawPath(art.base,art.enamel)
            drawPath(art.base,art.rim,style=Stroke(1f))
            for(point in art.jewels) {
                drawCircle(art.rim,4.5f,point)
                drawCircle(if(identity.superVip) Color(0xff201a24) else Color(0xfff68110),3.3f,point)
                drawCircle(Color(0xfffff6c7),1f,point-Offset(1f,1f))
            }
            drawPath(art.star,Color(0xfffff7be))
            drawPath(art.star,art.rim,style=Stroke(1f))
            drawContext.canvas.nativeCanvas.drawText(rank,74f,31f,art.text.apply {
                textScaleX=1f
                textScaleX=minOf(1f,44f/measureText(rank))
            })
        }
    }
}
