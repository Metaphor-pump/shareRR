package dev.sharerr

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class GroupMenuTest {
    private val owner=Account("12","自己","","test")
    private val groups=Group.parse(JSONArray("""[
        {"gid":"61","name":"甲","member_count":5},
        {"gid":"62","name":"乙"},
        {"gid":"63","name":"丙"}]"""))

    @Test fun originalGridBreakpoints() {
        assertEquals(3,groupColumns(320,600))
        assertEquals(4,groupColumns(360,780))
        assertEquals(4,groupColumns(320,280))
        assertEquals(6,groupColumns(780,360))
    }

    @Test fun menuKeepsAllAndOnlyRemovesTheMediaShortcutsFromQuickList() {
        val prefs=GroupMenuPrefs().show(GroupShortcut.ALL,false).show(GroupShortcut.ORIGINAL,false)
        assertEquals(listOf(GroupShortcut.ALL,GroupShortcut.MUTUAL),prefs.shortcuts(true))
        assertTrue(prefs.shortcuts(false).containsAll(listOf(GroupShortcut.PHOTO,GroupShortcut.VIDEO)))
        assertEquals(GroupShortcut.ALL,prefs.shortcuts(false).first())
        assertFalse(prefs.shortcuts(true).contains(GroupShortcut.ORIGINAL))
        assertTrue(prefs.show(GroupShortcut.ORIGINAL,true).shortcuts(true).contains(GroupShortcut.ORIGINAL))
    }

    @Test fun sortIsStagedAndKeepsFreshDirectoryValues() {
        val page=GroupDestination(owner,null)
        assertEquals(5,groups[0].memberCount)
        assertNull(groups[1].memberCount)
        assertTrue(page.move(groups,"g63",0))
        assertTrue(page.pending(groups))
        assertEquals(listOf("丙","甲","乙"),page.ordered(groups).map { it.title })
        val fresh=Group.parse(JSONArray("""[{"gid":61,"name":"新甲"},{"gid":63,"name":"丙"},{"gid":64,"name":"丁"}]"""))
        assertEquals(listOf("丙","新甲","丁"),page.ordered(fresh).map { it.title })
        assertTrue(page.move(groups,"g63",2))
        assertFalse(page.pending(groups))
        assertFalse(page.move(groups,"g63",-1))
    }

    @Test fun protectedRowsStayPut() {
        val page=GroupDestination(owner,null)
        val locked=Group.parse(JSONArray("""[{"gid":1,"name":"甲"},{"gid":2,"name":"乙","visible":-1},{"gid":3,"name":"丙"}]"""))
        assertFalse(page.move(locked,"g2",1))
        assertFalse(page.move(locked,"g1",1))
        assertFalse(page.move(locked,"g2",0))
        assertTrue(page.move(locked,"g1",2))
        assertEquals(listOf("丙","乙","甲"),page.ordered(locked).map { it.title })
    }

    @Test fun memberPagesStayScopedToOurOwnGroups() {
        val q=LibraryQuery(Shelf.FOLLOWS,owner.uid,groupId="0")
        assertTrue(q.path(owner).contains("containerid=231093_-_selfgroupfollow_-_0&"))
        assertTrue(q.copy(groupId="123").path(owner).contains("containerid=231093_-_selfgroupfollow_-_123&"))
        assertThrows(IllegalArgumentException::class.java) { q.copy(uid="999").path(owner) }
        assertThrows(IllegalArgumentException::class.java) { q.copy(groupId="1&uid=2").path(owner) }
    }
}
