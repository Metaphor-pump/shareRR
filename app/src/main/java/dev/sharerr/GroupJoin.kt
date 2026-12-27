package dev.sharerr

import org.json.JSONObject

internal enum class GroupAccess { DIRECT, REVIEW, SPECIAL, FULL, FOLLOW, FAN }

internal fun groupAccess(data:JSONObject):GroupAccess {
    val limit=data.optInt("max_member")
    if(limit>0 && data.optInt("member_count")>=limit) return GroupAccess.FULL
    val affinity=data.optJSONArray("affi_friendship")?.optInt(0,-1) ?: -1
    if((data.optJSONArray("affiliation")?.length() ?: 0)>0) {
        when(data.optInt("affi_join_type")) {
            1 -> if(affinity==0) return GroupAccess.FOLLOW
            2 -> if(affinity in 0..1) return GroupAccess.FAN
        }
    }
    return when(data.optInt("validate_type",-1)) {
        1 -> GroupAccess.DIRECT
        4 -> GroupAccess.SPECIAL
        else -> GroupAccess.REVIEW
    }
}

internal fun membership(data:JSONObject?,id:String):Boolean? {
    if(data==null || data.optInt("error_code")!=0 || data.has("error")) return null
    return when(data.value(id)) {
        "true","1" -> true
        "false","0" -> false
        else -> null
    }
}

internal fun reasonLength(text:String)=(text.length+text.count { it.code>255 }+1)/2

internal fun joinFields(link:ChatGroupLink,access:GroupAccess,reason:String):Map<String,String> {
    val fields=mapOf("id" to link.id,"source" to "209678993")
    return when(access) {
        GroupAccess.DIRECT -> fields
        GroupAccess.REVIEW -> {
            val msg=reason.trim()
            require(msg.isNotEmpty() && reasonLength(msg)<=50)
            fields+("msg" to msg)
        }
        else -> error("当前群不开放普通入群申请")
    }
}

internal sealed interface JoinResult {
    data object Joined:JoinResult
    data object Pending:JoinResult
    data object Unknown:JoinResult
    data class Rejected(val message:String):JoinResult
}

// A successful application can still be waiting for review. Only membership unlocks the chat.
internal suspend fun joinGroup(link:ChatGroupLink,access:GroupAccess,reason:String,
                               check:suspend ()->Boolean?,submit:suspend (Map<String,String>)->JSONObject?):JoinResult {
    val fields=joinFields(link,access,reason)
    if(check()==true) return JoinResult.Joined
    val reply=submit(fields)
    if(check()==true) return JoinResult.Joined
    if(reply==null) return JoinResult.Unknown
    val error=reply.value("error").ifBlank { reply.value("error_msg") }
    if(error.isNotBlank() || reply.optInt("error_code")!=0 || reply.value("result") in listOf("0","false")) {
        return JoinResult.Rejected(error.takeIf { it.isNotBlank() && it.length<=120 && '<' !in it } ?: "微博未接受入群申请")
    }
    return if(access==GroupAccess.REVIEW && (reply.flag("result") || reply.flag("ok") || reply.flag("success")))
        JoinResult.Pending else JoinResult.Unknown
}
