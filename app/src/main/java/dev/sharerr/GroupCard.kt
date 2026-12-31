package dev.sharerr

import org.json.JSONObject

internal data class GroupPerson(val uid:String,val name:String,val face:String)
internal data class GroupCard(val name:String,val face:String,val owner:String,val summary:String,
                              val count:Int,val limit:Int,val people:List<GroupPerson>,val access:GroupAccess,val joined:Boolean?=null,val bulletin:String="",
    val admins:Set<String> = emptySet(),val inviteDisabled:Boolean=false,val maxAdmins:Int=10,
    val superAdmins:Set<String> = emptySet(),val muted:Boolean?=null,val bulletinLink:String="") {
    fun role(uid:String)=when(uid) {
        owner -> "群主"
        in superAdmins -> "超级管理员"
        in admins -> "管理员"
        else -> ""
    }
    fun manages(uid:String)=uid==owner || uid in admins || uid in superAdmins
}

internal fun groupCard(data:JSONObject,id:String):GroupCard? {
    if(data.value("id")!=id || data.optInt("error_code")!=0 || data.has("error") || data.opt("result")==false) return null
    val name=data.value("name").ifBlank { data.value("system_name") }
    if(name.isBlank()) return null
    val rows=data.optJSONArray("member_infos")
    val owner=data.value("owner")
    val people=(0 until (rows?.length() ?: 0)).mapNotNull { index ->
        val row=rows?.optJSONObject(index) ?: return@mapNotNull null
        val uid=row.value("uid").ifBlank { row.value("id") }
        if(!uid.matches(digits) || uid=="0") return@mapNotNull null
        GroupPerson(uid,row.value("screen_name").ifBlank { uid },safeImage(row.value("profile_image_url")))
    }.distinctBy { it.uid }.sortedByDescending { it.uid==owner }
    fun ids(key:String):Set<String> {
        val array=data.optJSONArray(key) ?: return emptySet()
        return (0 until array.length()).mapNotNull { index ->
            val item=array.optJSONObject(index)
            (item?.value("uid")?.ifBlank { item.value("id") } ?: array.optString(index))
                .takeIf {it.matches(digits) && !it.startsWith("0")}
        }.toSet()
    }
    val face=sequenceOf("round_avatar","avatar_large","avatar").map { safeImage(data.value(it)) }.firstOrNull { it.isNotEmpty() }.orEmpty()
    return GroupCard(name,face,owner,data.value("summary").trim(),data.optInt("member_count",-1),data.optInt("max_member",-1),people,groupAccess(data),
        bulletin=data.optJSONObject("bulletin")?.value("content").orEmpty().trim(),
        admins=ids("admins"),superAdmins=ids("emeccs"),inviteDisabled=data.flag("disable_invite"),
        maxAdmins=data.optInt("global_max_admin",10).coerceAtLeast(1),
        muted=when(data.optInt("user_custom_msg_setting",-1)) { 0->true;1->false;else->null },
        bulletinLink=data.optJSONObject("bulletin")?.value("scheme").orEmpty())
}
