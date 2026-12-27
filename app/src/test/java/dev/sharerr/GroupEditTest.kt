package dev.sharerr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class GroupEditTest {
    private val person=Person("77","作者")
    private val groups=Group.parse(JSONArray("""[{"gid":12,"name":"同学"},{"gid":13,"name":"朋友"},{"gid":14,"name":"同事"}]"""))
    private val local=Group.local("local-12345678-0000-0000-0000-000000000000","仅本机")
    private val edit=GroupEdit()
    private fun toggle(g:Group) = edit.toggle(g,person.uid)
    private fun snapshot(vararg joined:String)=MemberGroups(groups,joined.toSet())
    private fun noWrite():Nothing=throw AssertionError("unexpected write")
    @Test fun noSubmitForRevertedTapsAndPreviouslyAchievedGoals()=runBlocking {
        edit.load {snapshot("13")}
        toggle(groups[1]);toggle(groups[1])
        assertFalse(edit.dirty)
        toggle(groups.first())
        assertTrue(edit.checked(groups.first(),person.uid))
        assertTrue(edit.save(person,{ emptyList() },{snapshot("12","13")},{noWrite()},{noWrite()}))
        assertFalse(edit.dirty)
    }
    @Test fun interruptedBatchReadsBackAndRetriesOnlyUnconfirmedItems()=runBlocking {
        edit.load {snapshot("13")}
        groups.forEach(::toggle)
        toggle(local)
        var saved:Group?=null
        var current=snapshot("13")
        val log=mutableListOf<Submission>()
        assertFalse(edit.save(person,{listOf(local)},{current},{
            log+=it
            if(log.size==1) current=snapshot("12","13") else error("timeout")
        },{saved=it}))
        assertNull(saved)
        assertTrue(edit.dirty)
        assertNotNull(edit.failure)
        assertEquals(listOf(membership("77","12",true),membership("77","13",false)),log)
        assertTrue(edit.save(person,{listOf(local)},{current},{
            log+=it
            current=if(it.fields["gid"]=="13") snapshot("12") else snapshot("12","14")
        },{saved=it}))
        assertEquals(listOf("12","13","13","14"),log.map { it.fields["gid"] })
        assertEquals(mapOf("77" to "作者"),saved?.members)
        assertFalse(edit.dirty)
    }
    @Test fun lostResponseDoesNotRepeatAcceptedMutation()=runBlocking {
        var network=true
        var current=snapshot()
        edit.load {current}
        toggle(groups.first())
        assertFalse(edit.save(person,{emptyList()},{if(network) current else error("offline")},{
            current=snapshot("12")
            network=false
            error("no reply")
        },{noWrite()}))
        assertTrue(edit.dirty)
        assertTrue(edit.save(person,{emptyList()},{current},{noWrite()},{noWrite()}))
        assertFalse(edit.dirty)
    }
    @Test fun cancellationStopsRemainingPostsAndLocalWrites()=runBlocking {
        edit.load {snapshot()}
        groups.forEach(::toggle)
        var calls=0
        try {
            edit.save(person,{emptyList()},{snapshot()},{calls++;throw CancellationException()},{noWrite()})
            fail()
        } catch(_:CancellationException) {}
        assertEquals(1,calls)
        assertFalse(edit.saving)
        assertTrue(edit.dirty)
    }
    @Test fun staleGroupIdIsNeverReplacedByPosition()=runBlocking {
        edit.load {snapshot()}
        toggle(groups.first())
        toggle(groups.last())
        val fresh=MemberGroups(groups.drop(1).reversed(),emptySet())
        assertFalse(edit.save(person,{emptyList()},{fresh},{noWrite()},{noWrite()}))
        assertTrue(edit.dirty)
        assertTrue(edit.checked(groups.last(),person.uid))
        assertFalse(edit.checked(groups[1],person.uid))
    }
    @Test fun localChangesWorkEvenWhenRemoteIsUnavailable()=runBlocking {
        edit.load {error("offline")}
        toggle(local)
        var saved:Group?=null
        assertTrue(edit.save(person,{listOf(local.members(mapOf("11" to "已有")))},{noWrite()},{noWrite()},{saved=it}))
        assertEquals(mapOf("11" to "已有","77" to "作者"),saved?.members)
        assertFalse(edit.dirty)
    }
    @Test fun newlyCreatedGroupIsStagedOnceAndCanBeDeselected()=runBlocking {
        edit.created("14")
        edit.load {snapshot("13")}
        assertTrue(edit.checked(groups.last(),person.uid))
        assertTrue(edit.dirty)
        toggle(groups.last())
        edit.load {snapshot("13")}
        assertFalse(edit.dirty)
    }
    @Test fun malformedMemberListCannotBecomeAConfirmedRemoval() {
        fun item(fragment:String)=org.json.JSONObject("""{"ok":1,"data":{"lists":[{"gid":"12","name":"同学"}]$fragment}}""")
        assertTrue(MemberGroups.parse(item("")).joined.isEmpty())
        assertThrows(RemoteIssue::class.java) { MemberGroups.parse(item(""","listed":{"lists":[{}]}""")) }
        assertThrows(RemoteIssue::class.java) { MemberGroups.parse(item(""","listed":{"lists":"other"}""")) }
    }
    @Test fun updatingNameKeepsTheSessionButOtherProfilesOrUsersDoNot() {
        val account=Account("1","旧昵称","","a")
        assertTrue(account.sameSession(account.copy(name="新昵称",avatar="updated")))
        assertFalse(account.sameSession(account.copy(uid="2")))
        assertFalse(account.sameSession(account.copy(profile="b")))
        assertFalse(account.sameSession(null))
    }
}
