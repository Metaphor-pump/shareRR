package dev.sharerr

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.*

private fun CoroutineScope.child() = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))

class InboxList(val kind: InboxKind) {
    val list = LazyListState()
    var rows by mutableStateOf(emptyList<InboxItem>())
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var next by mutableIntStateOf(1)
    var refreshing by mutableStateOf(false)
    var retryOlder=false

    fun merge(page: InboxPage, n: Int) {
        val previous=if(n==1) emptyList() else rows
        rows=(previous+page.rows).distinctBy { it.key }
        next=if (page.more && rows.size>previous.size) n+1 else 0
        loaded=true
    }
}

// One instance belongs to one browser profile. Conversation content is never saved to the timeline.
class MessageCenter(val account: Account, private val api: MessageApi, owner: CoroutineScope,
                    private val changed: (Unread)->Unit) {
    private val jobs=owner.child()
    val lists=InboxKind.entries.associateWith { InboxList(it) }
    internal fun groupNotifications()=GroupNotifications(account,api,jobs)
    internal val rooms=InboxList(InboxKind.CHATS)
    internal fun fetchRooms() {
        if(rooms.loading) return
        rooms.loading=true
        rooms.error=null
        jobs.launch {
            try {
                val joined=api.groupsForChat(account)
                ensureActive()
                rooms.merge(InboxPage(joined,false),1)
            } catch(c:CancellationException) { throw c }
            catch(_:Exception) { rooms.error="群列表获取失败，暂时显示已加载的群" }
            finally { rooms.loading=false }
        }
    }
    private val openedGroups=mutableSetOf<String>()
    internal fun leftGroup(peer:ChatPeer) {
        openedGroups.remove(peer.key)
        rooms.rows=rooms.rows.filterNot { it.key==peer.key }
        chats.rows=chats.rows.filterNot { it.key==peer.key }
        groupApplications.remove(peer.id)
    }
    internal val groupApplications=mutableStateMapOf<String,JoinResult>()
    val chats get()=lists.getValue(InboxKind.CHATS)
    internal var options:ConversationSettings?=null
    internal var server by mutableStateOf(Unread())
        private set
    internal var checkedAt by mutableLongStateOf(0L)
        private set
    private var seenFollows=0
    internal fun seenFollows() {seenFollows=server.follows;update()}
    private val seen=mutableMapOf<InboxKind,Int>()
    var unread by mutableStateOf(Unread())
        private set
    var countError by mutableStateOf(false)
        private set
    internal var checking by mutableStateOf(false)
        private set
    private var followUp=false
    internal var checkAfterReading:()->Boolean={ false }
    private fun readBack() {
        if(!checkAfterReading()) return
        if(checking) followUp=true else poll()
    }

    private fun update() {
        val offsets=Unread(seen,seenFollows)
        if(checkedAt>0L) options?.rememberSeen(server,offsets)
        unread=server.after(offsets)
        changed(unread)
    }
    fun poll(restoreServerCounts:Boolean=false) {
        if (checking) return
        checking=true
        jobs.launch {
            try {
                val fresh=api.unread(account)
                ensureActive()
                val prior=if(restoreServerCounts) Unread() else options?.offsets(fresh)
                if(prior!=null) {
                    seen.clear()
                    seen.putAll(prior.counts)
                    seenFollows=prior.follows
                } else {
                    seen.keys.removeAll { fresh[it]<server[it] }
                    if(fresh.follows<server.follows) seenFollows=0
                }
                server=fresh
                checkedAt=System.currentTimeMillis()
                countError=false
                update()
                if(restoreServerCounts) fetch(InboxKind.CHATS)
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) { countError=true }
            finally {
                checking=false
                if(followUp && isActive) { followUp=false;poll() }
            }
        }
    }
    fun dismiss() {
        seenFollows=server.follows
        seen.putAll(server.counts)
        lists.values.filter { it.kind.conversations }.forEach { list ->
            list.rows=list.rows.map { it.copy(unread=0) }
        }
        update()
    }

    fun fetch(kind: InboxKind, older: Boolean=false,background:Boolean=false) {
        val list=lists.getValue(kind)
        val n=if(older) list.next else 1
        if (list.loading || list.refreshing || n==0) return
        list.retryOlder=older
        if(background) list.refreshing=true else list.loading=true
        list.error=null
        jobs.launch {
            try {
                val page=api.inbox(account,kind,n)
                ensureActive()
                // Newly joined groups can be absent from the first inbox page.
                val recent=if(kind==InboxKind.CHATS && n==1) list.rows.filter { it.key in openedGroups } else emptyList()
                if(background && list.loaded) {
                    list.rows=(page.rows+list.rows).distinctBy { it.key }
                } else list.merge(page,n)
                if(recent.isNotEmpty()) list.rows=(list.rows+recent).distinctBy { it.key }
                if (n==1 && !kind.conversations) {
                    seen[kind]=server[kind]
                    update()
                    if(kind.counter.isNotEmpty()) readBack()
                }
            } catch(c: CancellationException) { throw c }
            catch(e: Exception) {
                if(!background || (e as? RemoteIssue)?.kind==RemoteIssue.Kind.EXPIRED)
                    list.error=if ((e as? RemoteIssue)?.kind==RemoteIssue.Kind.EXPIRED) "请重新登录后再查看消息"
                    else "暂时无法加载${kind.label}"
            } finally { list.loading=false;list.refreshing=false }
        }
    }

    fun conversation(peer: ChatPeer):ChatModel {
        var first=true
        val count=lists.getValue(if(peer.stranger) InboxKind.STRANGERS else InboxKind.CHATS)
            .rows.firstOrNull { it.key==peer.key }?.unread ?: 0
        return ChatModel(account,peer,api,jobs,initialUnread=count) { newest ->
            val kind=if(peer.stranger) InboxKind.STRANGERS else InboxKind.CHATS
            val list=lists.getValue(kind)
            val current=list.rows.firstOrNull { it.key==peer.key }
            if(peer.group) openedGroups.add(peer.key)
            if(current==null && peer.group) {
                val actor=Entry(peer.id,"",peer.name,peer.face,newest?.preview.orEmpty(),newest?.time ?: 0L,"",0,false,false)
                list.rows=listOf(InboxItem(peer.key,actor,peer=peer))+list.rows
            }
            if (current!=null) {
                if(current.unread>0) {
                    seen[kind]=minOf(server[kind],(seen[kind] ?: 0)+current.unread)
                    update()
                }
                val actor=if(newest==null) current.actor else current.actor.copy(
                    text=newest.preview,created=newest.time)
                list.rows=list.rows.map { if(it.key==peer.key) it.copy(actor=actor,unread=0) else it }
            }
            if(first || (current?.unread ?: 0)>0) readBack()
            first=false
        }
    }
    fun close() { jobs.cancel(); api.close() }
}

internal class ReceiptPage(val center:MessageCenter):Destination {
    override fun close() {}
}

class NoticeDestination(val center: MessageCenter, start: InboxKind): Destination {
    var selected by mutableStateOf(start)
    val categories=if(start in InboxKind.tabs) InboxKind.tabs else listOf(start)
    override fun close() {}
}

class ChatModel(val account: Account, val peer: ChatPeer, private val api: MessageApi,
                owner: CoroutineScope, private val initialUnread:Int=0, private val received:(ChatLine?)->Unit): Destination {
    private val jobs=owner.child()
    val list=LazyListState()
    internal var origin:androidx.compose.ui.geometry.Rect?=null
    var title by mutableStateOf(peer.name)
    var rows by mutableStateOf(emptyList<ChatLine>())
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var more by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var text by mutableStateOf("")
    internal fun mention(name:String) {
        if(peer.group && !sending && name.isNotBlank())
            text=text.trimEnd().let { if(it.isEmpty()) "" else "$it " }+"@$name "
    }
    var photo by mutableStateOf<android.net.Uri?>(null)
    var sending by mutableStateOf(false)
    var sendError by mutableStateOf<String?>(null)
    internal var reply by mutableStateOf<ChatLine?>(null)
    internal var recalling by mutableStateOf<String?>(null)
        private set
    internal var recallNotice by mutableStateOf<String?>(null)
    private val recalled=mutableSetOf<String>()
    internal fun canRecall(line:ChatLine)=line.uid==account.uid && line.id !in recalled && line.id!="0"
    private fun ChatLine.withdrawn()=copy(text="你撤回了一条消息",photo="",full="",extraPictures=emptyList(),shares=emptyList(),reference=null)
    internal fun recall(line:ChatLine) {
        if(recalling!=null || !canRecall(line) || line !in rows) return
        recalling=line.id
        recallNotice=null
        jobs.launch {
            try {
                api.recall(account,peer,line)
                ensureActive()
                recalled.add(line.id)
                if(reply?.id==line.id) reply=null
                rows=rows.map { if(it.id==line.id) it.withdrawn() else it }
                received(rows.firstOrNull())
            } catch(c:CancellationException) { throw c }
            catch(e:Exception) {
                recallNotice=if(e is RemoteIssue && e.kind!=RemoteIssue.Kind.FORMAT) e.message else "未确认撤回结果，请刷新后核对"
            } finally { recalling=null }
        }
    }
    var goToLatest by mutableIntStateOf(0)
    var participants by mutableStateOf(emptyList<ChatParticipant>())
        private set
    internal var roster by mutableStateOf(emptyMap<String,ChatParticipant>())
        private set
    internal suspend fun members()=api.members(account,peer).also { people ->
        currentCoroutineContext().ensureActive()
        jobs.ensureActive()
        roster=people.associateBy { it.uid }
    }
    internal var pendingMessages by mutableIntStateOf(0)
        private set
    internal fun atLatest() { pendingMessages=0 }
    var readBoundary by mutableStateOf("")
        private set
    var selectedLine by mutableStateOf("")
        private set
    internal var locating by mutableStateOf(false)
        private set
    private val linkedReplies=mutableMapOf<String,String>()
    private var awaitingQuote:Pair<String,String>?=null
    private var firstNewest=""
    internal val hasReadMarker get()=readBoundary.isNotBlank() || initialUnread>0 && firstNewest.isNotBlank()
    internal fun showReadMarker() {
        if(!hasReadMarker) return
        seek("尚未找到上次阅读位置") {
            readBoundary.takeIf { id -> id.isNotEmpty() && rows.any {it.id==id} }
        }
    }
    internal fun followQuote(line:ChatLine) {
        if(locating) return
        val quote=line.quoteBlock ?: return
        val target=linkedReplies[line.id] ?: quote.id
        seek("无法唯一定位原消息，可在聊天记录中继续查找") {
            val candidates=rows.dropWhile { it.id!=line.id }.drop(1)
            if(target.isNotBlank()) candidates.firstOrNull { it.id==target }?.id
            else candidates.singleOrNull { it.quote()==quote.label }?.id
        }
    }
    private fun seek(missing:String,match:()->String?) {
        if(locating) return
        match()?.let { locate(it);return }
        if(loading) { recallNotice="正在同步，请稍后再试"; return }
        locating=true
        jobs.launch {
            try {
                for(page in 1..5) {
                    if(!more) break
                    readEarlier()
                    match()?.let { locate(it);return@launch }
                }
                recallNotice=missing+if(more) "，可再次点击继续向前查找" else ""
            } catch(c:CancellationException) { throw c }
            catch(_:Exception) { recallNotice="消息加载失败，请重试" }
            finally { locating=false }
        }
    }
    fun locate(id:String) {
        val index=rows.indexOfFirst {it.id==id}
        if(index<0) return
        val viewport=list.layoutInfo.viewportSize.height
        list.requestScrollToItem(index,-viewport/3)
        goToLatest=0
        selectedLine=id
    }
    fun clearSelection(id:String) { if(id==selectedLine) selectedLine="" }
    private fun merge(page:ChatPage,older:Boolean) {
        if(page.title.isNotBlank() && (!older || title.isBlank())) title=page.title
        if(!loaded) {
            readBoundary=page.lastReadMid
            firstNewest=page.newestFirst.firstOrNull()?.id.orEmpty()
        }
        if(peer.group) {
            val people=LinkedHashMap<String,ChatParticipant>()
            fun add(item:ChatParticipant) {
                if(!item.uid.matches(digits) || item.uid=="0") return
                val prior=people[item.uid]
                people[item.uid]=if(prior==null) item else prior.copy(
                    name=prior.name.ifBlank {item.name},face=prior.face.ifBlank {item.face})
            }
            if(older) participants.forEach(::add)
            page.participants.forEach(::add)
            page.newestFirst.forEach {add(ChatParticipant(it.uid,it.name,it.face))}
            if(!older) participants.forEach(::add)
            participants=people.values.toList()
        }
        val incoming=page.newestFirst.map { if(it.id in recalled) it.withdrawn() else it }
        if(!older) awaitingQuote?.let { (content,source) ->
            incoming.firstOrNull { it.uid==account.uid && it.text==content && rows.none { old -> old.id==it.id } }?.let {
                linkedReplies[it.id]=source
                awaitingQuote=null
            }
        }
        val merged=when {
            incoming.isEmpty() -> rows
            older -> rows+incoming
            rows.isNotEmpty() && (rows.first().id!=serverCursor || !after(incoming.last().id,serverCursor)) -> {
                // An overlapping page can lag a send receipt or a newer poll.
                (incoming+rows).sortedWith(compareByDescending<ChatLine> { it.id.length }.thenByDescending { it.id })
            }
            else -> incoming+rows
        }.distinctBy { it.id }
        if(older || !loaded) more=merged.size>rows.size
        // New arrivals must not move the count-based marker while older pages load.
        if(readBoundary.isEmpty() && initialUnread>0 && (!loaded || older)) {
            val start=merged.indexOfFirst { it.id==firstNewest }
            if(start>=0 && initialUnread<merged.size-start) readBoundary=merged[start+initialUnread].id
        }
        if(!older && merged.size>rows.size) {
            if(selectedLine.isEmpty() && (!list.canScrollBackward || merged.first().uid==account.uid)) goToLatest++
            else pendingMessages+=merged.size-rows.size
        }
        rows=merged
        if(!older) received(rows.firstOrNull())
        loaded=true
    }
    internal suspend fun readEarlier():Boolean {
        if(!loaded || !more || loading || !jobs.isActive) return false
        val before=rows.lastOrNull()?.id ?: return false
        loading=true
        try {
            val page=api.chat(account,peer,before,"")
            currentCoroutineContext().ensureActive()
            jobs.ensureActive()
            merge(page,true)
            return more
        } finally { loading=false }
    }
    private var retryHistory=false
    private var refreshPending=false
    // Fetch from the last server page, not the send receipt. Other members may have posted meanwhile.
    private fun after(id:String,cursor:String)=id.length>cursor.length || id.length==cursor.length && id>cursor
    private var serverCursor=""
    init { fetch() }

    fun fetch(older: Boolean=false, automatic: Boolean=false) {
        if (loading || older && !more || automatic && (locating || retryHistory && error!=null)) return
        loading=true
        error=null
        retryHistory=older
        jobs.launch {
            try {
                val before=if(older) rows.lastOrNull()?.id.orEmpty() else ""
                val since=if(older) "" else serverCursor
                val page=api.chat(account,peer,before,since)
                ensureActive()
                merge(page,older)
                if(!older) page.newestFirst.firstOrNull()?.let {
                    if(after(it.id,serverCursor)) serverCursor=it.id
                }
            } catch(c: CancellationException) { throw c }
            catch (e: Exception) {
                error=if(peer.group && e is RemoteIssue && e.kind!=RemoteIssue.Kind.FORMAT) e.message
                    else if(older) "更早的消息加载失败" else "暂时无法获取会话，请重试"
            }
            finally {
                loading=false
                if(refreshPending && isActive) { refreshPending=false; fetch() }
            }
        }
    }
    fun retry() = fetch(retryHistory)
    fun send() {
        val draft=text.trim()
        val selected=photo
        if(!loaded || sending || (draft.isEmpty() && selected==null)) return
        val quoted=reply
        val content=if(quoted==null) draft else quoted.quote()+"\n"+draft
        sending=true
        sendError=null
        jobs.launch {
            try {
                val receipt=when {
                    selected!=null -> { api.sendPhoto(account,peer,selected,content); null }
                    peer.group -> api.sendGroupText(account,peer,content)
                    else -> { api.send(account,peer,content); null }
                }
                ensureActive()
                if(quoted!=null) awaitingQuote=content to quoted.id
                if(receipt!=null && rows.none { it.id==receipt.id })
                    merge(ChatPage(title,listOf(receipt)),false)
                if(photo==selected) photo=null
                if(text.trim()==draft) text=""
                if(reply==quoted) reply=null
                if(loading) refreshPending=true else fetch()
            } catch(c: CancellationException) { throw c }
            catch (e: Exception) {
                sendError=if(peer.group && e is RemoteIssue && e.kind in setOf(RemoteIssue.Kind.WEB,RemoteIssue.Kind.EXPIRED))
                    "${e.message}，已保留草稿" else "未确认发送结果，已保留草稿。请先刷新会话再决定是否重发。"
            } finally { sending=false }
        }
    }
    override fun close() { jobs.cancel() }
}
