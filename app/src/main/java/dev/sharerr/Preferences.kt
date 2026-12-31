package dev.sharerr

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

enum class Option(val initial: Boolean = false) {
    UNIQUE_IMAGES(true), UNIQUE_VIDEOS(true),
    AVATARS(true), BADGES(true), CARDS(true), ACTIONS(true), SOURCE(true),
    // Read and round-trip old style keys. Rendering no longer depends on them.
    BOLD(true), INDENT, DIVIDERS,
    THEMED_NAMES, FEED_UPDATES(true), PRELOAD(true), SHOW_MEDIA(true),
    SHOW_COMMENT_PHOTO(true), DIM_IMAGES(true), TAP_CLOSE(true), DRAG_CLOSE(true), ORIGINAL(true),
    MOVIE_MUTED(true), VIDEO_GESTURES(true), PLAY_NEXT(true), FAB_LEFT, HIDE_NAV(true), SWIPE_BACK(true),
    FILTER(true), HIDE_REPOSTS, FILTER_QUOTED(true), FILTER_COMMENTS(true), FILTER_PROFILES(true),
    ENTER_SEND, FOLD_SUBSCRIPTIONS(true), VIBRATE, UNREAD(true), MENTIONS(true), COMMENTS(true), LIKES(true), DIRECT(true), SYSTEM_ALERTS,
    SAVE_SEARCH_HISTORY(true), SEARCH_HINTS(true), HIDE_HOT_SEARCH, FILTER_HOT_SEARCH(true), POSTER_ORIGINAL, POSTER_DARK,
    BROWSE_HISTORY(true), HOLD_LIKE, QUICK_REPOST, DO_NOT_DISTURB, SILENT_MESSAGES, SPECIAL_ALERTS, FOLLOW_ALERTS, PHOTO_MARK
}

enum class Kind(val title: String) { WORD("关键词"), USER("用户"), SOURCE("来源") }
data class Rule(val kind: Kind, val value: String, val active: Boolean = true) {
    fun matches(uid: String, name: String, body: String, source: String): Boolean {
        if (!active || value.isBlank()) return false
        return when (kind) {
            Kind.WORD -> body.contains(value,true)
            Kind.USER -> uid == value || name.equals(value.removePrefix("@"),true)
            Kind.SOURCE -> source.contains(value,true)
        }
    }
}

data class Preferences(
    val day: String="水鸭青", val night: String="夜间黑", val mode: String="夜间",
    val font: Int=15, val gap: Int=0, val shape: String="圆形", val flags: Map<Option,Boolean> = emptyMap(), val choices:Map<String,String> = emptyMap()
) {
    operator fun get(option: Option) = flags[option] ?: option.initial
    fun with(option: Option, on: Boolean) = copy(flags=flags+(option to on))
    internal fun withTheme(name:String):Preferences {
        val dark=name in nights
        val nextMode=when(mode) {
            "系统","定时" -> mode
            else -> if(dark) "夜间" else "日间"
        }
        return if(dark) copy(mode=nextMode,night=name) else copy(mode=nextMode,day=name)
    }
    fun choice(name:String,fallback:String)=choices[name] ?: fallback
    fun number(name:String,fallback:Int)=choices[name]?.toIntOrNull() ?: fallback
    fun with(name:String,value:String)=copy(choices=choices+(name to value))
    fun asJson() = JSONObject().apply {
        put("day",day); put("night",night); put("mode",mode); put("font",font); put("gap",gap); put("shape",shape)
        put("choices",JSONObject(choices))
        flags.forEach { (option,v) -> put(option.name,v) }
    }.toString()
    companion object {
        fun read(json: String): Preferences = runCatching {
            val data = JSONObject(json)
            Preferences(data.optString("day","水鸭青"),data.optString("night","夜间黑"),
                data.optString("mode","夜间"),data.optInt("font",15).coerceIn(12,23),
                data.optInt("gap").coerceIn(-4,8),data.optString("shape","圆形"),
                Option.entries.filter { data.has(it.name) }.associateWith { data.optBoolean(it.name,it.initial) },
                data.optJSONObject("choices")?.let { c -> c.keys().asSequence().associateWith { c.optString(it) } }.orEmpty())
        }.getOrDefault(Preferences())
    }
}

class PreferenceStore(context: Context, namespace: String="reader") {
    private val prefs = context.getSharedPreferences(namespace,Context.MODE_PRIVATE)
    var config by mutableStateOf(Preferences.read(prefs.getString("options","").orEmpty()))
        private set
    var rules by mutableStateOf(emptyList<Rule>())
        private set
    private var owner = ""

    fun change(next: Preferences) {
        config=next
        prefs.edit { putString("options",next.asJson()) }
    }
    fun select(uid: String) {
        owner=uid
        rules = runCatching {
            val data=JSONArray(prefs.getString("rules_$uid","[]"))
            (0 until data.length()).mapNotNull { index ->
                val item = data.optJSONObject(index) ?: return@mapNotNull null
                val kind = Kind.entries.find { it.name == item.value("type") } ?: return@mapNotNull null
                Rule(kind,item.value("value"),item.optBoolean("enabled",true))
            }
        }.getOrDefault(emptyList())
    }
    fun updateRules(list: List<Rule>) {
        if (owner.isBlank()) return
        rules = list.map { it.copy(value=it.value.trim()) }.filter { it.value.isNotEmpty() }
            .distinctBy { it.kind to it.value.lowercase() }
        val data = JSONArray()
        rules.forEach { data.put(JSONObject().put("type",it.kind.name).put("value",it.value).put("enabled",it.active)) }
        prefs.edit { putString("rules_$owner",data.toString()) }
    }
    fun forget(uid: String) {
        prefs.edit { remove("rules_$uid") }
        if (uid==owner) { owner=""; rules=emptyList() }
    }
}

data class Visibility(val prefs: Preferences, val rules: List<Rule>) {
    fun hide(post: Post, profile: Boolean=false): Boolean {
        if (!prefs[Option.FILTER] || (profile && !prefs[Option.FILTER_PROFILES])) return false
        if (post.repost != null && prefs[Option.HIDE_REPOSTS]) return true
        if (rules.isEmpty()) return false
        fun hit(p: Post) = hit(p.authorId,p.author,p.html,p.source)
        return hit(post) || (prefs[Option.FILTER_QUOTED] && post.repost?.let(::hit) == true)
    }
    private fun hit(uid: String,name: String,html: String,origin: String): Boolean {
        if (rules.isEmpty()) return false
        val body=if (rules.any { it.active && it.kind==Kind.WORD }) html.replace(tags,"") else ""
        val source=if (rules.any { it.active && it.kind==Kind.SOURCE }) origin.replace(tags,"") else ""
        return rules.any { it.matches(uid,name,body,source) }
    }
    fun hide(entry: Entry) = prefs[Option.FILTER] && prefs[Option.FILTER_COMMENTS] &&
        hit(entry.uid,entry.name,entry.text,entry.source)
    private companion object { val tags=Regex("<[^>]+>") }
}

internal val LocalReaderStore=staticCompositionLocalOf<PreferenceStore?> { null }
internal val LocalPrefs = compositionLocalOf { Preferences() }
internal val LocalVisibility = compositionLocalOf { Visibility(Preferences(),emptyList()) }

internal val themes = linkedMapOf("淡雅紫" to Color(0xff686ab0),"小草绿" to Color(0xff388f80),
    "夜间蓝" to Color(0xff304047),"夜间黑" to Color(0xff212121),"今夜白" to Color.White,
    "天空蓝" to Color(0xff6189cd),"知乎蓝" to Color(0xff1585cc),"水鸭青" to Color(0xff009688),
    "姨妈红" to Color(0xffd84232),"伊藤橙" to Color(0xffe58000),"绅士蓝" to Color(0xff4054b7),
    "基佬紫" to Color(0xff6935b9),"古铜棕" to Color(0xff996754),"A屏黑" to Color.Black,
    "微博蓝" to Color(0xff44688d))
internal val nights = listOf("夜间黑","夜间蓝","A屏黑")
internal data class Palette(val night: Boolean=true,val name: String="夜间黑") {
    val blue = name=="夜间蓝"
    val black = name=="A屏黑"
    val back = when { !night -> Color(0xfff3f4f6); blue -> Color(0xff1a2631); black -> Color.Black; else -> Color(0xff212121) }
    val card = when { !night -> Color.White; blue -> Color(0xff263642); black -> Color(0xff121212); else -> Color(0xff303030) }
    val title = if (night) Color.White else Color(0xff23262c)
    val ink = if (night) Color(0xffcecece) else Color(0xff30343a)
    val muted = if (night) Color(0xff9c9c9c) else Color(0xff68727e)
    val tile = if (night) androidx.compose.ui.graphics.lerp(back,card,.38f) else Color(0xfff0f2f4)
    val accent = if (night || name=="今夜白") Color(0xff009688) else themes[name] ?: Color(0xff009688)
    val link = if (night) Color(0xff51c9bd) else androidx.compose.ui.graphics.lerp(accent,Color.Black,.2f)
    val toolbar = if (night) back else themes[name] ?: Color.White
    val barText = if (!night && name=="今夜白") title else Color.White
}
internal val LocalPalette = compositionLocalOf { Palette() }
internal val Back: Color @Composable get() = LocalPalette.current.back
internal val CardBg: Color @Composable get() = LocalPalette.current.card
internal val Accent: Color @Composable get() = LocalPalette.current.accent
internal val Aqua: Color @Composable get() = LocalPalette.current.link
internal val Muted: Color @Composable get() = LocalPalette.current.muted
internal val Ink: Color @Composable get() = LocalPalette.current.ink
internal val Strong: Color @Composable get() = LocalPalette.current.title
internal val Tile: Color @Composable get() = LocalPalette.current.tile
internal val Toolbar: Color @Composable get() = LocalPalette.current.toolbar
internal val BarText: Color @Composable get() = LocalPalette.current.barText
internal val TealText: Color @Composable get() = if (LocalPalette.current.night) Color(0xff00b1a5) else Aqua

@Composable fun ReaderTheme(settings: PreferenceStore, content: @Composable ()->Unit) {
    val p=settings.config
    var minute by remember { mutableIntStateOf(clockMinute()) }
    WhileReading(p.mode,p.mode=="定时",30000L) { minute=clockMinute() }
    val night=when(p.mode) { "系统" -> isSystemInDarkTheme(); "夜间" -> true; "定时"->withinHours(minute,p.number("nightStart",1200),p.number("nightEnd",420)); else -> false }
    val palette=remember(p,night) { Palette(night,if(night) p.night else p.day) }
    val colors = (if (night) darkColorScheme() else lightColorScheme()).copy(
        primary=palette.link, onPrimary=if(night) Color.Black else Color.White,
        background=palette.back,surface=palette.back,onSurface=palette.title,surfaceContainerHigh=palette.card,
        onBackground=palette.title,secondary=palette.accent)
    CompositionLocalProvider(LocalReaderStore provides settings, LocalPrefs provides p, LocalVisibility provides Visibility(p,settings.rules),
        LocalPalette provides palette) {
        MaterialTheme(colorScheme=colors,content=content)
    }
}
