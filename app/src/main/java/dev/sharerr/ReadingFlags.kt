package dev.sharerr

import android.content.Context
import androidx.compose.runtime.*
import androidx.core.content.edit

internal class ReadingFlags(context:Context,namespace:String) {
    private val file=context.getSharedPreferences("$namespace-reading",Context.MODE_PRIVATE)
    var special by mutableStateOf<Set<String>>(emptySet())
        private set
    var pinned by mutableStateOf("")
        private set
    fun pin(id:String) {
        if(uid.isBlank() || (id.isNotBlank() && !id.matches(digits))) return
        pinned=id
        file.edit {putString("pin-$uid",id)}
    }
    var topics by mutableStateOf<Map<String,String>>(emptyMap())
        private set
    fun bookmark(title:String,container:String) {
        if(uid.isBlank() || title.isBlank() || title.length>120) return
        topics=if(title in topics) topics-title else topics+(title to container)
        file.edit { putString("topics-$uid",org.json.JSONObject(topics).toString()) }
    }
    private var uid=""
    private var read by mutableStateOf(emptySet<String>())
    fun select(owner:String) {
        uid=owner
        pinned=file.getString("pin-$uid","").orEmpty()
        topics=runCatching {val d=org.json.JSONObject(file.getString("topics-$uid","{}").orEmpty()); d.keys().asSequence().associateWith {d.value(it)} }.getOrDefault(emptyMap())
        special=file.getStringSet("special-$uid",emptySet()).orEmpty().toSet()
        read=file.getString("seen-$uid","").orEmpty().split(',').filter { it.matches(digits) }.toSet()
    }
    fun toggle(target:String) {
        if(!target.matches(digits)) return
        special=if(target in special) special-target else special+target
        file.edit { putStringSet("special-$uid",special) }
    }
    fun seen(id:String)=id in read
    fun mark(id:String) {
        if(id in read) return
        read=(listOf(id)+read).take(2000).toSet()
        file.edit { putString("seen-$uid",read.joinToString(",")) }
    }
    fun clearSeen() {
        read=emptySet()
        file.edit { remove("seen-$uid") }
    }
    fun forget(owner:String) {
        file.edit { remove("pin-$owner");remove("topics-$owner");remove("special-$owner");remove("seen-$owner") }
        if(uid==owner) { uid="";pinned="";topics=emptyMap();special=emptySet();read=emptySet() }
    }
}
