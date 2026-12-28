package dev.sharerr

import org.json.JSONObject

internal data class GroupPerson(val uid:String,val name:String,val face:String)
internal data class GroupCard(val name:String,val face:String,val owner:String,val summary:String,
                              val count:Int,val limit:Int,val people:List<GroupPerson>,val access:GroupAccess,val joined:Boolean?=null,val bulletin:String="")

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
    val face=sequenceOf("round_avatar","avatar_large","avatar").map { safeImage(data.value(it)) }.firstOrNull { it.isNotEmpty() }.orEmpty()
    return GroupCard(name,face,owner,data.value("summary").trim(),data.optInt("member_count",-1),data.optInt("max_member",-1),people,groupAccess(data),
        bulletin=data.optJSONObject("bulletin")?.value("content").orEmpty().trim())
}
