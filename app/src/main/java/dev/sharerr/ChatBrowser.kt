package dev.sharerr

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.*

internal enum class ChatFilter(val label:String) {
    ALL("全部"), PICTURES("图片"), LINKS("链接"), MINE("我发的")
}

// A search lives only as long as the page for this particular conversation.
// Use the chat's existing cursor, so opening a match never requires a second fetch.
internal class ChatBrowser(val chat:ChatModel, directory:Boolean, owner:CoroutineScope):Destination {
    private val scope=CoroutineScope(owner.coroutineContext+SupervisorJob(owner.coroutineContext.job))
    private var scan:Job?=null
    var members by mutableStateOf(directory)
        private set
    val list=LazyListState()
    var term by mutableStateOf("")
        private set
    var author by mutableStateOf<ChatParticipant?>(null)
        private set
    var filter by mutableStateOf(ChatFilter.ALL)
        private set
    var searching by mutableStateOf(false)
        private set
    var pages by mutableIntStateOf(0)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    private var roster by mutableStateOf(emptyList<ChatParticipant>())
    var loadingMembers by mutableStateOf(false)
        private set
    var memberError by mutableStateOf(false)
        private set

    init {
        if(directory && chat.peer.group) scope.launch {
            loadingMembers=true
            try { roster=chat.members() }
            catch(c:CancellationException) { throw c }
            catch(_:Exception) { memberError=true }
            finally { loadingMembers=false }
        }
    }

    private val known by derivedStateOf { (roster+chat.participants).distinctBy { it.uid } }
    val people by derivedStateOf {
        val key=term.trim()
        known.filter { key.isEmpty() || it.name.contains(key,true) || it.uid.contains(key) }
    }
    val matches by derivedStateOf {
        val key=term.trim()
        val sender=author?.uid
        chat.rows.filter { row ->
            (sender==null || row.uid==sender) && when(filter) {
                ChatFilter.ALL -> true
                ChatFilter.PICTURES -> row.photo.isNotBlank()
                ChatFilter.LINKS -> row.shares.isNotEmpty() || row.text.contains("https://",true) || row.text.contains("http://",true)
                ChatFilter.MINE -> row.uid==chat.account.uid
            } && (key.isEmpty() || row.readable.contains(key,true) || row.name.contains(key,true))
        }
    }
    fun stop() {
        scan?.cancel()
        scan=null
        searching=false
    }
    private fun reset() {
        stop()
        problem=null
        pages=0
        list.requestScrollToItem(0)
    }
    fun edit(value:String) {
        reset()
        term=value.take(120)
    }
    fun select(choice:ChatFilter) {
        reset()
        if(choice==ChatFilter.MINE) author=null
        filter=choice
    }
    fun messagesFrom(who:ChatParticipant?) {
        reset()
        members=false
        author=who
        filter=ChatFilter.ALL
        term=""
    }
    private fun size()=if(members) people.size else matches.size

    fun earlier() {
        if(!chat.loaded || !chat.more || chat.loading || searching || !scope.isActive) return
        problem=null
        pages=0
        searching=true
        val start=size()
        // Stop on the first new matching page. A sparse query never triggers
        // an unbounded background crawl. The reader can explicitly continue.
        scan=scope.launch {
            try {
                while(pages<5 && chat.more && size()==start) {
                    ensureActive()
                    val advanced=chat.readEarlier()
                    pages++
                    if(!advanced) break
                }
            } catch(e:CancellationException) {
                throw e
            } catch(_:Exception) {
                problem="加载较早记录失败，已保留当前结果"
            } finally {
                if(isActive) searching=false
            }
        }
    }
    override fun close() {
        stop()
        scope.cancel()
    }
}
