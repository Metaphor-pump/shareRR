package dev.sharerr

import org.json.JSONObject

enum class Verification(val label:String) {
    NONE(""), GOLD("金V"), YELLOW("个人认证"), BLUE("机构认证"), GRAY("灰V"), STAR("微博达人"), PINK("微博女郎")
}

data class Identity(val mark:Verification=Verification.NONE,val rank:Int=0,val superVip:Boolean=false) {
    internal fun json()=JSONObject().put("mark",mark.name).put("rank",rank).put("super",superVip)

    companion object {
        fun fallback(verified:Boolean)=if(verified) Identity(Verification.YELLOW) else Identity()
        internal fun restore(obj:JSONObject?,verified:Boolean):Identity {
            val mark=Verification.entries.firstOrNull { it.name==obj?.value("mark") } ?: return fallback(verified)
            val rank=obj?.optInt("rank")?.takeIf { it in 1..10 } ?: 0
            return Identity(mark,rank,rank>0 && obj?.flag("super")==true)
        }
    }
}

internal fun JSONObject.identity():Identity {
    val type=optInt("verified_type",-1)
    val ext=optInt("verified_type_ext",0)
    val mark=when {
        !flag("verified") -> when(type) {
            220 -> Verification.STAR
            10 -> Verification.PINK
            else -> Verification.NONE
        }
        type==0 && ext==1 -> Verification.GOLD
        type in 1..7 && ext== -1 -> Verification.GRAY
        type==3 && ext==53 -> Verification.STAR
        type in 1..7 -> Verification.BLUE
        else -> Verification.YELLOW
    }
    // Levels survive expiry on the mobile site. Only active memberships have a crown.
    val rank=optInt("mbrank").takeIf { it in 1..10 && optInt("mbtype")>2 } ?: 0
    return Identity(mark,rank,rank>0 && flag("svip"))
}

enum class FanTier(val label:String) { IRON("铁粉"), GOLD("金粉"), DIAMOND("钻粉") }
data class FanBadge(val tier:FanTier,val level:Int,val icon:String="",val withCrown:Boolean=false) {
    val label get()=tier.label+level.takeIf { it>0 }?.toString().orEmpty()
}

private val fanCode=Regex("""([123])_([0-9]{1,2})""")
private val fanImage=Regex("""member_(0|v{1,2}ip[0-9]+)_bigfan([123]_[0-9]{1,2})\.png""")

// The same person can have a different fan level under each post's author.
internal fun JSONObject.fanBadge():FanBadge? {
    val badges=optJSONArray("comment_badge") ?: return null
    for(i in 0 until badges.length()) {
        val row=badges.optJSONObject(i) ?: continue
        if(row.value("name")!="loyal_fans") continue
        val url=safeImage(row.value("pic_url"))
        val image=fanImage.matchEntire(url.substringBefore('?').substringAfterLast('/'))
        val code=fanCode.matchEntire(row.value("type_and_level").ifBlank {image?.groupValues?.get(2).orEmpty()}) ?: continue
        val tier=FanTier.entries[code.groupValues[1].toInt()-1]
        val level=code.groupValues[2].toInt()
        val icon=url.takeIf { image==null || image.groupValues[2]==code.value }.orEmpty()
        return FanBadge(tier,level,icon,icon.isNotEmpty() && image!=null && image.groupValues[1]!="0")
    }
    return null
}
