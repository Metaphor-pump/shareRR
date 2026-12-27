package dev.sharerr

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CancellationException

internal class GroupDestination(val account:Account,val person:Person?,val origin:Rect?=null):Destination {
    val edit=GroupEdit()
    // Keep only IDs while sorting. A directory update can rename or remove a row mid-edit.
    var order by mutableStateOf<List<String>?>(null)
    fun ordered(groups:List<Group>):List<Group> {
        val pending=order ?: return groups
        val index=pending.withIndex().associate { it.value to it.index }
        val movable=groups.filterNot { it.locked }.sortedBy { index[it.name] ?: Int.MAX_VALUE }.iterator()
        return groups.map { if(it.locked) it else movable.next() }
    }
    fun move(groups:List<Group>,name:String,to:Int):Boolean {
        val rows=ordered(groups).toMutableList()
        val from=rows.indexOfFirst { it.name==name }
        if(from<0 || from==to || to !in rows.indices || rows[from].locked || rows[to].locked) return false
        rows.add(to,rows.removeAt(from))
        order=rows.map { it.name }.takeUnless { rows==groups }
        return true
    }
    fun pending(groups:List<Group>)=if(person!=null) edit.dirty else ordered(groups)!=groups
    var revision by mutableIntStateOf(0)
    var discard by mutableStateOf(false)
    var saved by mutableStateOf(false)
    var creating by mutableStateOf(false)
    val busy get()=edit.saving || creating
    override fun close() {}
}

// A checkbox records a target value rather than a sequence of taps. The server
// supports individual membership changes, so partial success must be visible.
internal class GroupEdit {
    var remote by mutableStateOf<MemberGroups?>(null)
        private set
    private var targets by mutableStateOf(emptyMap<String,Boolean>())
    val dirty get()=targets.isNotEmpty()
    val remaining get()=targets.size
    fun pending(group:Group)=group.name in targets
    private val cloud get()=targets.filterKeys { it.startsWith("g") }
    var saving by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    private var selectNew:String?=null

    private fun current(group:Group,uid:String)=if(group.local) uid in group.members.orEmpty()
        else group.gid in remote?.joined.orEmpty()
    fun checked(group:Group,uid:String)=targets[group.name] ?: current(group,uid)
    fun toggle(group:Group,uid:String) {
        if(saving || !group.local && (loading || remote?.groups?.any { it.name==group.name }!=true)) return
        val value=!checked(group,uid)
        targets=if(value==current(group,uid)) targets-group.name else targets+(group.name to value)
    }
    fun created(gid:String?) { selectNew=gid }
    private fun reconcile(fresh:MemberGroups):Boolean {
        val names=fresh.groups.associateBy { it.name }
        val lost=cloud.keys.any { it !in names }
        remote=fresh
        targets=targets.filter { (name,want) ->
            name.startsWith("local-") || names[name]?.let { (it.gid in fresh.joined)!=want }==true
        }
        selectNew?.let { id ->
            if(id !in fresh.joined && "g$id" in names) targets=targets+("g$id" to true)
            selectNew=null
        }
        return !lost
    }
    suspend fun load(read:suspend ()->MemberGroups) {
        if(saving) return
        loading=true
        try {
            failure=if(reconcile(read())) null else "部分分组已不存在，请核对剩余选择"
        } catch(e:CancellationException) {throw e}
        catch(e:Exception) {failure=(e as? RemoteIssue)?.message ?: "微博分组读取失败"}
        finally {loading=false}
    }

    suspend fun save(person:Person,local:()->List<Group>,read:suspend ()->MemberGroups,
                     send:suspend (Submission)->Unit,store:(Group)->Unit):Boolean {
        if(saving || loading || !dirty) return false
        saving=true
        failure=null
        try {
            if(cloud.isNotEmpty()) {
                // GET before every explicit attempt. A previous POST may have
                // succeeded even when no reply reached the client.
                if(!reconcile(read())) {
                    failure="分组已变动，请核对剩余选择"
                    return false
                }
                val pending=cloud
                var error:String?=null
                for((key,add) in pending) {
                    try { send(membership(person.uid,key.removePrefix("g"),add)) }
                    catch(e:CancellationException) {throw e}
                    catch(e:Exception) {
                        error=(e as? RemoteIssue)?.message ?: "提交中断"
                        break
                    }
                }
                if(pending.isNotEmpty() && !reconcile(read())) {
                    failure="部分分组已不存在，请核对剩余选择"
                    return false
                }
                if(cloud.isNotEmpty()) {
                    failure=(error ?: "微博尚未确认全部变更")+"，请核对后再点确定"
                    return false
                }
            }
            val localGroups=local().filter {it.local}.associateBy { it.name }
            for((name,add) in targets) {
                val group=localGroups[name]
                if(group==null) {
                    targets=targets-name
                    failure="本机分组已变动，请核对剩余选择"
                    return false
                }
                val members=group.members.orEmpty()
                store(group.members(if(add) members+(person.uid to person.name) else members-person.uid))
                targets=targets-name
            }
            return true
        } catch(e:CancellationException) {throw e}
        catch(e:Exception) {
            failure=(e as? RemoteIssue)?.message ?: "无法确认分组状态，请重新读取后核对"
            return false
        } finally {saving=false}
    }
}
