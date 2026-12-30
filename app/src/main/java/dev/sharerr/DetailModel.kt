package dev.sharerr

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlinx.coroutines.*

interface DetailApi {
    suspend fun show(account: Account, id: String): Post
    suspend fun expand(account: Account, post: Post): Post
    suspend fun thread(account: Account, query: ThreadQuery): ThreadPage
    suspend fun upload(account: Account,uri: android.net.Uri):String = error("Image uploads unavailable")
    suspend fun submit(account: Account, action: Submission)
    fun close()
}

class ThreadState(
    val section: Section,
    val id: String,
    private val account: Account,
    private val api: DetailApi,
    scope: CoroutineScope,
    root: Entry? = null,
    val highlight: String? = null
) {
    private val jobs = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    val list = LazyListState()
    var parent by mutableStateOf(root)
    var entries by mutableStateOf(root?.replies.orEmpty())
    var total by mutableStateOf(root?.replyCount)
    var chronological by mutableStateOf(section == Section.CHILD)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var started by mutableStateOf(false)
    var next by mutableStateOf<Cursor?>(Cursor())
    var anchored by mutableStateOf(false)
    var entered=false
    var origin:androidx.compose.ui.geometry.Rect?=null
    var localOrder by mutableStateOf(false)
    fun sort() {
        chronological=!chronological
        if(section==Section.COMMENT) {
            localOrder=false
            fetch(true)
        }
    }
    private var job: Job? = null
    private var retryFromStart = false
    internal var onCount: ((Int) -> Unit)?=null

    fun retry() = fetch(retryFromStart)

    fun fetch(reset: Boolean = false) {
        if (loading && !reset) return
        val cursor = if (reset) Cursor() else next ?: return
        job?.cancel()
        retryFromStart = cursor.page == 1
        started = true
        loading = true
        error = null
        job = jobs.launch {
            try {
                val byTime=section==Section.COMMENT && chronological && !localOrder
                val page=try {api.thread(account,ThreadQuery(id,section,cursor,byTime))}
                catch(e:RemoteIssue) {
                    if(!byTime || cursor.page!=1 || e.kind !in setOf(RemoteIssue.Kind.FORMAT,RemoteIssue.Kind.WEB)) throw e
                    localOrder=true
                    api.thread(account,ThreadQuery(id,section,cursor))
                }
                ensureActive()
                val previous = if (cursor.page == 1) emptyList() else entries
                val preview = if (section == Section.CHILD && cursor.page == 1)
                    parent?.replies?.filter { it.id == highlight }.orEmpty() else emptyList()
                val joined = (previous + page.entries + preview).distinctBy { it.id }
                entries = joined
                parent = page.root ?: parent
                total = page.total ?: total
                if(cursor.page==1) page.total?.let { onCount?.invoke(it) }
                next = if (previous.size == joined.size || (page.total != null && joined.size >= page.total)) null else page.next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? RemoteIssue)?.message ?: "加载失败，请稍后重试"
            } finally {
                if (isActive) loading = false
            }
        }
    }
    fun close() { jobs.cancel() }
}

class DetailModel(
    initial: Post, initialSection: Section, private val account: Account, private val api: DetailApi,
    owner: CoroutineScope, val origin: CardOrigin?=null, private val opened:(Post)->Unit={}, private val changed: (Post) -> Unit
) : Destination {
    private val jobs = CoroutineScope(owner.coroutineContext + SupervisorJob(owner.coroutineContext.job))
    var post by mutableStateOf(initial)
        private set
    private val threads = listOf(Section.COMMENT,Section.REPOST,Section.LIKE).associateWith {
        ThreadState(it,initial.id,account,api,jobs)
    }
    var selected by mutableStateOf(initialSection)
        private set
    val current get() = threads.getValue(selected)
    val comments get() = threads.getValue(Section.COMMENT)
    var entered=false
    var floor by mutableStateOf<ThreadState?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
    var bodyError by mutableStateOf<String?>(null)
    var updating by mutableStateOf(false)
        private set
    var pending by mutableStateOf(false)
        private set
    internal var editor by mutableStateOf<PublishModel?>(null)
        private set
    val draft get()=editor?.draft
    val text get()=editor?.text.orEmpty()

    private val expandedComments=mutableStateMapOf<String,String>()
    internal val expanding=mutableStateMapOf<String,Boolean>()
    internal val expansionFailed=mutableStateMapOf<String,Boolean>()

    internal fun resolved(row:Entry):Entry {
        if(row.expansion==null) return row
        val full=expandedComments[row.id] ?: return row
        return row.copy(text=full,expansion=null)
    }

    internal fun expandComment(row:Entry) {
        val expansion=row.expansion ?: return
        if(row.id in expanding || row.id in expandedComments) return
        expansionFailed.remove(row.id)
        if(expansion.full.isNotBlank()) {
            expandedComments[row.id]=expansion.full
            return
        }
        expanding[row.id]=true
        jobs.launch {
            try {
                val root=api.thread(account,ThreadQuery(row.id,Section.CHILD)).root
                ensureActive()
                if(root==null || root.id!=row.id || row.uid.isNotBlank() && root.uid.isNotBlank() && row.uid!=root.uid)
                    invalidResponse()
                val full=root.expansion?.full ?: root.text
                if(full.isBlank() || full==row.text) invalidResponse()
                expandedComments[row.id]=full
            } catch(c:CancellationException) { throw c }
            catch(_:Exception) { expansionFailed[row.id]=true }
            finally { expanding.remove(row.id) }
        }
    }

    private var tracked=false
    private var topicJob:Job?=null
    private fun updateTopic() {
        val reader=api as? LibraryApi ?: return
        val tag=post.feature?.takeIf { it.kind=="话题" && it.text.isEmpty() } ?: return
        // Keep this secondary read behind the body and the initial comment
        // request. Never delay opening the post or run it for feed cards.
        topicJob=jobs.launch {
            try {
                val label=withTimeoutOrNull(3500) {
                    reader.library(account,LibraryQuery(Shelf.TOPIC,title=tag.title)).topicHeader(tag.title)
                }.orEmpty()
                if(isActive && label.isNotEmpty() && post.feature==tag)
                    post=post.copy(feature=tag.copy(text=label))
            } catch(cancel:CancellationException) { throw cancel }
              catch(_:Exception) { /* The topic remains usable without a count. */ }
        }
    }
    internal fun reflect(value:Post) { post=post.synced(value) }
    init {
        for((section,tab) in threads) tab.onCount={ value ->
            val updated=when(section) {
                Section.COMMENT -> post.copy(comments=value)
                Section.REPOST -> post.copy(shares=value)
                Section.LIKE -> post.copy(likes=value)
                else -> post
            }
            if(updated!=post && post.authorId.isNotBlank()) {
                post=updated
                changed(updated)
            }
        }
        reloadBody()
        current.fetch()
    }

    private var pendingManagementRefresh=false
    internal fun afterWeb() {
        if(updating) pendingManagementRefresh=true else reloadBody()
    }
    fun reloadBody() {
        if (updating) return
        topicJob?.cancel()
        updating = true
        bodyError = null
        jobs.launch {
            try {
                val fresh = api.show(account,post.id)
                post = fresh
                if (post.longText) post = api.expand(account,post)
                val ref = post.repost
                if (ref?.longText == true) post = post.copy(repost=api.expand(account,ref))
                updateTopic()
                if(post.canEdit) changed(post)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                bodyError = when {
                    post.authorId.isBlank() && post.html.isBlank() -> "正文加载失败，点此重试"
                    post.longText || post.repost?.longText == true -> "全文加载失败，点此重试"
                    else -> "正在显示已加载的微博，点此重试"
                }
            } finally {
                updating=false
                if(!tracked && isActive) { tracked=true;opened(post) }
                if(isActive && pendingManagementRefresh) {
                    pendingManagementRefresh=false
                    reloadBody()
                }
            }
        }
    }
    fun count(s: Section) = threads[s]?.total ?: when (s) {
        Section.COMMENT -> post.comments
        Section.REPOST -> post.shares
        else -> post.likes
    }
    fun select(s: Section) {
        selected = s
        if (!current.started) current.fetch()
    }
    fun showReplies(root: Entry, reply: Entry? = null,source:androidx.compose.ui.geometry.Rect?=null) {
        floor?.close()
        floor = ThreadState(Section.CHILD,root.id,account,api,jobs,root,reply?.id).also { it.origin=source;it.fetch() }
    }
    fun closeReplies() {
        floor?.close()
        floor = null
    }
    fun compose(target:Draft,initialText:String="",origin:androidx.compose.ui.geometry.Rect?=null) {
        if(pending || editor!=null) return
        editor=PublishModel(account,target,post,initialText,api,jobs) { sent ->
            val dual=editor?.dual==true
            editor=null
            if(sent) {
                notice="发送成功"
                val section=if(target.section==Section.REPOST) Section.REPOST else Section.COMMENT
                val affected=if(dual) listOf(Section.REPOST,Section.COMMENT) else listOf(section)
                for(kind in affected) threads.getValue(kind).total=count(kind)+1
                post=post.copy(shares=count(Section.REPOST),comments=count(Section.COMMENT))
                changed(post)
                affected.forEach { threads.getValue(it).fetch(true) }
                floor?.fetch(true)
            }
        }.also {it.origin=origin}
    }
    internal fun changeAudience(to:Audience) {
        val existing=post
        if(existing.authorId!=account.uid || !existing.canEdit || pending || updating || existing.visibleCode==to.code ||
            existing.repost!=null || existing.visibleCode !in Audience.entries.map {it.code}) return
        pending=true
        jobs.launch {
            try {
                val fresh=api.show(account,existing.id)
                if(fresh.visibleCode!=existing.visibleCode || fresh.editableText.isBlank() || !fresh.canEdit ||
                    fresh.editableText!=existing.editableText || fresh.pictureIds!=existing.pictureIds ||
                    fresh.pics.isNotEmpty() && fresh.pictureIds.isEmpty() || fresh.authorId!=account.uid ||
                    fresh.id!=existing.id || fresh.repost!=null || fresh.video) {
                    notice="微博内容或权限发生变化，请刷新后核对"
                    return@launch
                }
                val edit=editRequest(account,fresh,fresh.editableText)
                api.submit(account,edit.copy(fields=edit.fields+("visible" to to.code.toString())))
                val confirmed=api.show(account,existing.id)
                if(confirmed.id==existing.id && confirmed.authorId==account.uid && confirmed.visibleCode==to.code) {
                    post=post.copy(visibleCode=to.code)
                    changed(post)
                    notice="已改为"+to.label
                } else notice="未确认可见范围，请到微博核对"
            } catch(cancel:CancellationException) {throw cancel}
              catch(e:Exception) {notice=(e as? RemoteIssue)?.message ?: "修改结果未确认，请先到微博核对"}
              finally {pending=false}
        }
    }
    fun editPost() {
        if(!post.canEdit || post.authorId!=account.uid || pending || editor!=null) return
        if(post.editableText.isBlank() || post.pics.isNotEmpty() && post.pictureIds.isEmpty()) {
            notice="未取得可编辑的原文或配图信息，请刷新后重试"
            return
        }
        val draft=if(post.repost==null) null else Draft(Section.REPOST)
        editor=PublishModel(account,draft,post,post.editableText,api,jobs,true) { sent ->
            editor=null
            if(sent) { notice="已提交修改";reloadBody() }
        }
    }
    fun quickRepost() {
        if(pending || editor!=null) return
        pending=true
        jobs.launch {
            try {
                api.submit(account,Draft(Section.REPOST).action(post.id,"转发微博"))
                val tab=threads.getValue(Section.REPOST)
                tab.total=count(Section.REPOST)+1
                post=post.copy(shares=count(Section.REPOST))
                changed(post)
                tab.fetch(true)
                notice="转发成功"
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { notice=(e as? RemoteIssue)?.message ?: "请刷新确认转发结果" }
            finally { pending=false }
        }
    }
    fun deleteComment(row:Entry,root:Entry?) {
        if(pending || !row.id.matches(digits) ||
            (account.uid!=row.uid && account.uid!=post.authorId && account.uid!=root?.uid)) return
        pending=true
        jobs.launch {
            try {
                api.submit(account,Submission("/comments/destroy",mapOf("cid" to row.id)))
                ensureActive()
                if(floor?.parent?.id==row.id) closeReplies()
                listOfNotNull(comments,floor).forEach { state ->
                    state.entries=state.entries.filterNot { it.id==row.id }.map { parent ->
                        if(parent.replies.none { it.id==row.id }) parent else parent.copy(
                            replies=parent.replies.filterNot { it.id==row.id },replyCount=(parent.replyCount-1).coerceAtLeast(0))
                    }
                    state.total=state.total?.minus(1)?.coerceAtLeast(0)
                    state.fetch(true)
                }
                post=post.copy(comments=comments.total ?: (post.comments-1).coerceAtLeast(0))
                changed(post)
                notice="已删除评论"
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { notice=(e as? RemoteIssue)?.message ?: "请刷新确认删除结果" }
            finally { pending=false }
        }
    }
    fun heart(item: Entry? = null) {
        if (pending || updating) return
        pending = true
        val before = item?.liked ?: post.liked
        val delta = if (before) -1 else 1
        jobs.launch {
            try {
                api.submit(account,Submission.heart(item?.id ?: post.id,item != null,before))
                if (item == null) {
                    post = post.copy(liked=!before,likes=(post.likes+delta).coerceAtLeast(0))
                    changed(post)
                    val likes = threads.getValue(Section.LIKE)
                    likes.total = post.likes
                    if (likes.started) likes.fetch(true)
                } else {
                    val updated = item.copy(liked=!before,likes=(item.likes+delta).coerceAtLeast(0))
                    listOfNotNull(threads[Section.COMMENT],floor).forEach { state ->
                        if (state.parent?.id == item.id) state.parent = updated
                        state.entries = state.entries.map { if (it.id == item.id) updated else it }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = (e as? RemoteIssue)?.message ?: "未确认结果，请先刷新查看" }
            finally { pending = false }
        }
    }
    override fun close() { jobs.cancel() }
}
