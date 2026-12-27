package dev.sharerr

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable internal fun ThemeSettings(store:PreferenceStore) {
    val p=store.config
    // Keep the original serialized value for system-following mode.
    Choice("主题模式",if(p.mode=="系统") "跟随系统" else p.mode,listOf("日间","夜间","跟随系统","定时")) {
        store.change(p.copy(mode=if(it=="跟随系统") "系统" else it))
    }
    if(p.mode=="定时") {
        TimeSetting(store,"nightStart","切换到夜间",1200)
        TimeSetting(store,"nightEnd","切换到日间",420)
    }
    SectionTitle("日间主题")
    ThemeColors(themes.keys.filterNot { it in nights },p.day) { store.change(p.withTheme(it)) }
    SectionTitle("夜间主题")
    ThemeColors(nights,p.night) { store.change(p.withTheme(it)) }
    if(p.mode!="日间") store.OptionRow(Option.DIM_IMAGES,"夜间降低图片亮度")
    HorizontalDivider(color=Tile)
    WallpaperOption(store)
}

@Composable private fun ThemeColors(names:List<String>,selected:String,choose:(String)->Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal=12.dp).selectableGroup()) {
        names.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { name ->
                    val color=themes.getValue(name)
                    val checked=name==selected
                    Column(Modifier.weight(1f).selectable(checked,role=Role.RadioButton,onClick={choose(name)})
                        .padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.size(36.dp).background(color,CircleShape)
                            .border(1.dp,Muted.copy(alpha=.32f),CircleShape),contentAlignment=Alignment.Center) {
                            if(checked) Icon(Icons.Default.Check,null,Modifier.size(21.dp),
                                tint=if(color.luminance()>.35f) Color.Black else Color.White)
                        }
                        Text(name,Modifier.padding(top=4.dp),color=if(checked) Aqua else Ink,
                            fontSize=13.sp,lineHeight=18.sp,fontWeight=settingWeight)
                    }
                }
                repeat(4-row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun StyleSlider(title:String,value:Int,range:IntRange,change:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=22.dp).heightIn(min=52.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Text(title,color=Strong,fontSize=16.sp,fontWeight=settingWeight)
        Slider(value.toFloat(),{ next ->
            val step=next.roundToInt()
            if(step!=value) change(step)
        },modifier=Modifier.weight(1f).padding(horizontal=16.dp).semantics { contentDescription=title },
            valueRange=range.first.toFloat()..range.last.toFloat(),steps=range.last-range.first-1,
            thumb={ Box(Modifier.size(15.dp).background(Accent,CircleShape)) },
            track={ slider ->
                val fraction=(slider.value-range.first)/(range.last-range.first)
                Box(Modifier.fillMaxWidth().height(3.dp).background(Muted.copy(alpha=.4f),CircleShape)) {
                    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f,1f)).fillMaxHeight().background(Accent,CircleShape))
                }
            })
        Text(value.toString(),Modifier.widthIn(min=22.dp),fontSize=15.sp,fontWeight=settingWeight,color=Aqua)
    }
}

@Composable internal fun PostStyleSettings(store:PreferenceStore) {
    val p=store.config
    val demo=remember { Post("1","2","小满","",true,false,System.currentTimeMillis(),
        "微博网页版","傍晚沿着海边散步，刚好赶上日落。<br>晚霞把整片海都染成了橘色。",emptyList(),false,null,6,12,38) }
    Box(Modifier.padding(if(p[Option.CARDS]) 12.dp else 0.dp)
        .clearAndSetSemantics { contentDescription="微博样式预览" }) {
        PostCard(demo,{},{},{},{_,_->},{},{},{},{})
        // The sample uses the actual timeline renderer. Never open its menus or actions.
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures {} })
    }
    StyleSlider("字体大小",p.font,12..23) { store.change(p.copy(font=it)) }
    StyleSlider("文字行距",p.gap,-4..8) { store.change(p.copy(gap=it)) }
    HorizontalDivider(color=Tile)
    store.OptionRow(Option.CARDS,"卡片式布局")
    store.OptionRow(Option.AVATARS,"显示头像")
    if(p[Option.AVATARS]) Choice("头像形状",p.shape,listOf("圆形","圆角","方形")) {
        store.change(p.copy(shape=it))
    }
    store.OptionRow(Option.THEMED_NAMES,"昵称使用主题色")
    store.OptionRow(Option.SOURCE,"显示微博来源")
    store.OptionRow(Option.BADGES,"显示认证及会员图标")
    store.OptionRow(Option.ACTIONS,"显示底部操作栏","微博下方的转发、评论和赞等按钮")
}
