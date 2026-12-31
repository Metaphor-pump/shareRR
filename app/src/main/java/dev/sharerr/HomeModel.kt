package dev.sharerr

import androidx.core.net.toUri

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.util.UUID

enum class WebSync { NONE, PROFILE, LIST, GROUPS, POST }
data class WebPage(val url: String, val title: String, val profile: String, val signIn: Boolean = false,
                   val sync:WebSync=WebSync.NONE,val origin:androidx.compose.ui.geometry.Rect?=null)
class HomeModel(app: Application, private val web: Weibo, private val store: LocalStore,
                private val detailReader: DetailApi = WeiboWeb(app),
                private val people: ProfileApi = WeiboWeb(app),
                private val messaging: MessageApi? = if(web is WeiboWeb) WeiboWeb(app) else web as? MessageApi) : AndroidViewModel(app) {
    constructor(app: Application): this(app, WeiboWeb(app), LocalStore(app))
    var users by mutableStateOf(store.accounts())
        private set
    var user by mutableStateOf(users.find { it.uid == store.active } ?: users.firstOrNull())
        private set
    // A title and its posts belong to one frame, including when disk or network is slow.
    internal var firstFeed by mutableStateOf(FeedOpening())
        private set
    private data class Feed(val group: Group, val snapshot: Timeline? = null)
    private var feed by mutableStateOf(Feed(Group.ALL))
    private val emptyTimeline=Timeline()
    // Only inactive streams for this account. All local filters share the friends stream.
    private val recentFeeds=LinkedHashMap<String?,Timeline>()
    val group get()=feed.group
    val timeline get()=feed.snapshot ?: emptyTimeline
    var groups by mutableStateOf(emptyList<Group>())
        private set
    internal var groupMenu by mutableStateOf(GroupMenuPrefs())
        private set
    internal fun updateGroupMenu(next:GroupMenuPrefs) {
        val active=user ?: return
        groupMenu=next
        store.menu(active.uid,next)
    }
    var switchingTo by mutableStateOf<Group?>(null)
        private set
    var failedGroup by mutableStateOf<Group?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var verified by mutableStateOf(false)
        private set
    var issue by mutableStateOf<RemoteIssue?>(null)
        private set
    var managing by mutableStateOf(user == null)
    var page by mutableStateOf<WebPage?>(null)
        private set
    var signing by mutableStateOf(false)
        private set
    var signMessage by mutableStateOf("")
        private set
    var movie by mutableStateOf<Movie?>(null)
        private set
    internal var linkedPhotos by mutableStateOf<Preview?>(null)

    fun play(post: Post, index: Int) {
        if (user == null) return
        val clips = post.media.filter { it.video }.ifEmpty {
            listOf(Attachment("legacy","","",video=true))
        }
        if (index in clips.indices) movie = Movie(post.id,post.author + "的微博视频",clips,index)
    }
    internal suspend fun videoComments(movie:Movie):List<String> {
        val active=user ?: return emptyList()
        val comments=detailReader.thread(active,ThreadQuery(movie.postId,Section.COMMENT)).entries
        if(!active.sameSession(user) || this.movie!==movie) return emptyList()
        val rules=Visibility(settings.config,settings.rules)
        return comments.filterNot { rules.hide(it) }.map { plain(it.text).replace('\n',' ').take(45) }
            .filter { it.isNotBlank() }
    }
    suspend fun renew(request: Movie, selected: Int): Attachment? {
        val active = user ?: return null
        val fresh = detailReader.show(active,request.postId)
        if (!active.sameSession(user) || movie !== request) return null
        val clips = fresh.media.filter { it.video }
        if (request.clips.singleOrNull()?.key == "legacy" && clips.isNotEmpty()) {
            // Version 0.2 cached only a video flag. Recover the entire playlist before playback.
            movie = request.copy(clips=clips,index=0)
            updateFeeds(fresh.id) { rows -> rows.map { parent ->
                when (fresh.id) {
                    parent.id -> fresh
                    parent.repost?.id -> parent.copy(repost=fresh)
                    else -> parent
                }
            } }
            return null
        }
        return request.match(fresh,selected)
    }
    fun closeMovie() {
        movie = null
        releaseReaders()
    }
    private var resolving:Job?=null
    internal fun expandShort(url:String) {
        val account=user ?: return
        val origin=current
        val tab=homeTab
        val selected=group
        resolving?.cancel()
        resolving=viewModelScope.launch {
            val target=try { withTimeoutOrNull(6500) { resolveShortLink(url,::shortRedirect) } }
                catch(c:CancellationException) { throw c }
                catch(_:Exception) { null }
            ensureActive()
            if(account.sameSession(user) && current===origin && homeTab==tab && group==selected &&
                !managing && settingsPage==null && page==null && movie==null && editor==null && detail?.editor==null)
                followLink(target ?: ReadingTarget.Web(url,false))
        }
    }
    fun openStatus(link: String) {
        val id = statusId(link) ?: return
        if (user == null || page != null || managing || movie != null) return
        settingsPage=null
        val cached = timeline.posts.firstOrNull { it.id == id }
        showPost(cached ?: Post(id,"","加载中…","",false,false,0,"","",emptyList(),false,null,0,0,0))
    }

    val settings=PreferenceStore(app,store.namespace+"-reader")
    var settingsPage by mutableStateOf<SettingsPage?>(null)
    private val details = mutableStateListOf<Destination>()
    // Home pages live below the detail stack. Keep them account-scoped even when
    // the pager disposes a distant page or a second detail replaces its source.
    private val tabPages=mutableStateMapOf<String,Destination>()
    internal var homeTab by mutableStateOf("时间线")
        private set
    internal val overlay get()=details.lastOrNull()
    internal val underlay get()=details.getOrNull(details.lastIndex-1)
    val current get()=overlay ?: tabPages[homeTab]
    val previous get()=underlay ?: if(details.size==1) tabPages[homeTab] else null
    private val destinations get()=details+tabPages.values
    internal fun tabPage(title:String)=tabPages[title]

    // Pager prefetch may prepare a UI, but must not fetch data or record a visit.
    internal fun prepareTab(title:String):Destination? {
        tabPages[title]?.let { return it }
        val account=user ?: return null
        val result=when(title) {
            "搜索" -> SearchModel(account,editorSearch() ?: return null,searchStore(account.uid),
                viewModelScope,{settings.config},autoLoad=false)
            "我的微博" -> profilePage(account,account.uid,account.name,account.avatar,null,autoLoad=false)
            "草稿箱" -> DraftDestination(publishStore(account.uid))
            "扫一扫" -> ScanPage()
            else -> {
                val shelf=when(title) {
                    "收藏" -> Shelf.FAVORITES
                    "浏览历史" -> Shelf.HISTORY
                    "特别关注" -> Shelf.SPECIAL
                    "热门微博" -> Shelf.HOT
                    else -> return null
                }
                LibraryModel(LibraryQuery(shelf),account,history,collections,viewModelScope,flags,autoLoad=false)
            }
        }
        tabPages[title]=result
        return result
    }

    internal fun selectTab(title:String) {
        if(user==null || title=="发微博" || title !in bottomItems) return
        homeTab=title
        if(title=="消息") {
            messages?.let {
                it.fetch(InboxKind.CHATS)
                if(settings.config[Option.UNREAD]) it.poll()
            }
        } else when(val tab=prepareTab(title)) {
            is SearchModel -> tab.enterTab()
            is ProfileModel -> if(tab.initialLoading) tab.fetch(true)
            is LibraryModel -> if(!tab.started || tab.local) tab.fetch(true)
            is DraftDestination -> tab.revision++
        }
    }

    internal fun keepTabs(titles:List<String>) {
        if(homeTab !in titles) homeTab="时间线"
        (tabPages.keys-titles.toSet()).forEach { tabPages.remove(it)?.close() }
    }
    var messages by mutableStateOf<MessageCenter?>(null)
        private set
    val live get()=web is WeiboWeb
    fun openMessages() {
        if (user==null || page!=null || movie!=null || editor!=null || detail?.editor!=null) return
        clearDetails()
        managing=false
        selectTab("消息")
    }
    private fun searchStore(uid: String)=SearchStore(getApplication(),store.namespace,uid)
    internal fun searchTopic(title:String) {
        val name=title.trim().trim('#').trim()
        if(name.isBlank()) return
        if(name.endsWith("[超话]")) library(Shelf.TOPIC,title=title)
        else search("#$name#",SearchKind.ALL,fromTopic=true)
    }
    fun search(keyword: String="",kind:SearchKind?=null,fromTopic:Boolean=false) {
        val a=user ?: return
        if(page!=null || movie!=null || managing) return
        val active=current as? SearchModel
        if(fromTopic && active?.mode==SearchMode.RESULTS && active.keyword==keyword && active.selected==kind) return
        if(active!=null && !fromTopic) {
            if(keyword.isNotBlank()) active.submit(keyword,kind)
            return
        }
        val api=if(live) WeiboWeb(getApplication<Application>()) else web as? SearchApi ?: return
        details.add(SearchModel(a,api,searchStore(a.uid),viewModelScope,{settings.config},keyword,kind,fromTopic))
    }
    internal fun groupNotifications() {
        messages?.let { details.add(it.groupNotifications()) }
    }
    internal fun receipts() {
        messages?.let {details.add(ReceiptPage(it))}
    }
    fun notice(kind: InboxKind) {
        messages?.let { details.add(NoticeDestination(it,kind)) }
    }
    internal suspend fun verifyGroupAccount(account:Account,link:ChatGroupLink) {
        if(web.check(account.profile)!=account.uid || !account.sameSession(user) || current!==link) expired()
    }
    internal fun showChatGroup(link:ChatGroupLink) {
        if(user!=null && current!=link) details.add(link)
    }
    fun chat(peer: ChatPeer,origin:androidx.compose.ui.geometry.Rect?=null) {
        val prior=details.getOrNull(details.lastIndex-1) as? ChatModel
        if(peer.group && (current as? ChatGroupLink)?.id==peer.id && prior?.peer?.key==peer.key) {
            closePost()
            return
        }
        messages?.let { details.add(it.conversation(peer).also { chat -> chat.origin=origin }) }
    }
    internal fun chatTools(chat:ChatModel,directory:Boolean=false) {
        if(chat.account.sameSession(user) && current===chat && (!directory || chat.peer.group))
            details.add(ChatBrowser(chat,directory,viewModelScope))
    }
    internal fun chatsFor(id:String)=ConversationSettings(getApplication(),store.namespace,id)
    internal val conversations get()=messages?.options
    private fun forgetMessages() {
        messages?.close()
        messages=null
    }
    internal var editor by mutableStateOf<PublishModel?>(null)
        private set
    internal fun publishStore(uid:String)=PublishStore(getApplication(),store.namespace,uid)
    internal fun editorSearch():SearchApi?=if(live) WeiboWeb(getApplication<Application>()) else web as? SearchApi ?: detailReader as? SearchApi
    internal var incoming by mutableStateOf<SharedInput?>(null)
    internal fun stories(video:Boolean) {if(user!=null) details.add(StoryPage(video))}
    internal fun read(f:Feature,by:String,origin:androidx.compose.ui.geometry.Rect?=null) {
        if(user!=null) details.add(FeaturePage(f,by,origin))
    }
    internal fun articleFromWeb(source:WebPage,result:Feature) {
        if(page!==source || user?.profile!=source.profile || source.signIn) return
        val open=current as? FeaturePage
        if(open!=null && open.page.link==source.url && open.page.kind=="文章") {
            open.page=open.page.copy(body=result.body)
            open.list.requestScrollToItem(0)
        } else read(result,"")
    }
    internal fun openFeature(url:String,title:String,sync:WebSync=WebSync.NONE,origin:androidx.compose.ui.geometry.Rect?=null) {
        val active=user ?: return
        if(!trusted(url.toUri())) return
        cancelFeed()
        page=WebPage(url,title,active.profile,sync=sync,origin=origin)
    }
    internal fun scan() { if(user!=null) details.add(ScanPage()) }
    internal fun drafts() {
        val active=user ?: return
        details.add(DraftDestination(publishStore(active.uid)))
    }
    internal fun importVideo(m:PublishModel,src:android.net.Uri) {
        if(m.pending || editor!==m || !m.account.sameSession(user) || m.photos.isNotEmpty() || m.delivered.isNotEmpty()) return
        m.importing=true
        m.error=null
        viewModelScope.launch {
            try {
                val file=copyVideo(getApplication(),src)
                m.importing=false
                if(m.account.sameSession(user) && editor===m) m.attachVideo(file)
                else publishStore(m.account.uid).discardCopies(listOf(file))
            } catch(cancel:CancellationException) {throw cancel}
              catch(_:Exception) {m.error="视频导入失败，请选择不超过 512 MB 的可读取视频"}
              finally {m.importing=false}
        }
    }
    internal fun openDraft(row:SavedDraft?=null,shared:SharedInput?=null) {
        val active=user ?: return
        if(editor!=null || detail?.editor!=null) return
        val publish=publishStore(active.uid)
        val model=PublishModel(active,row?.draft,row?.post,"",detailReader,viewModelScope,row?.editing==true) { sent ->
            editor=null
            (current as? DraftDestination)?.let { it.revision++ }
            if(sent && active.sameSession(user)) {
                notify("发送成功")
                refresh()
                if(detail?.post?.id==row?.post?.id) detail?.reloadBody()
            }
        }
        model.key=row?.key ?: model.key+"-"+UUID.randomUUID()
        if(shared!=null) {
            model.initialized=true
            model.text=shared.text
            model.cursor=shared.text.length
            if(shared.photos.isNotEmpty()) {
                if(shared.photos.size>model.kind.images) {
                    notify("单条微博最多接收 "+model.kind.images+" 张图片，请重新选择")
                    incoming=null
                    model.close()
                    return
                }
                model.importing=true
                viewModelScope.launch {
                    val copied=mutableListOf<android.net.Uri>()
                    try {
                        withContext(Dispatchers.IO) {
                            for(uri in shared.photos) {
                                ensureActive()
                                copied+=importImage(getApplication(),uri)
                            }
                        }
                        model.importing=false
                        if(active.sameSession(user) && editor===model) model.addImages(copied) else publish.discardCopies(copied)
                    } catch(e:Exception) {
                        publish.discardCopies(copied)
                        model.error="图片读取失败，请重新选择图片"
                    } finally { model.importing=false }
                }
            }
        }
        editor=model
        shared?.video?.let { importVideo(model,it) }
        if(shared!=null) incoming=null
    }
    fun writePost() {
        val active=user ?: return
        if(editor!=null || overlay!=null) return
        editor=PublishModel(active,null,null,"",detailReader,viewModelScope) { sent ->
            editor=null
            if(sent && active.sameSession(user)) {
                android.widget.Toast.makeText(getApplication<Application>(),"发送成功",android.widget.Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
    }
    val detail get() = details.lastOrNull() as? DetailModel
    val profile get() = current as? ProfileModel
    internal fun pinLocal(row:Post) {
        if(row.authorId!=user?.uid || !row.id.matches(digits)) return
        flags.pin(if(flags.pinned==row.id) "" else row.id)
        destinations.filterIsInstance<ProfileModel>().filter {it.seed.uid==row.authorId}.forEach {
            it.pinned=row.takeIf {flags.pinned==row.id}
        }
        notify(if(flags.pinned==row.id) "已在本机个人主页置顶" else "已取消本机置顶")
    }
    fun showPerson(uid: String, name: String="", face: String="", origin: androidx.compose.ui.geometry.Rect?=null) {
        val account=user ?: return
        if (!uid.matches(digits) || uid=="0" || profile?.person?.uid==uid) return
        details.add(profilePage(account,uid,name,face,origin))
    }
    private fun profilePage(account:Account,uid:String,name:String,face:String,
                            origin:androidx.compose.ui.geometry.Rect?,autoLoad:Boolean=true):ProfileModel {
        val known=(listOfNotNull(detail?.post)+timeline.posts).flatMap { listOfNotNull(it,it.repost) }
            .filter { it.authorId == uid }.distinctBy { it.id }
        val first=known.firstOrNull()
        val seed=Person(uid,name.ifBlank { first?.author ?: "个人主页" },face.ifBlank { first?.avatar.orEmpty() })
        return ProfileModel(seed,account,people,viewModelScope,known,origin,autoLoad=autoLoad,localPin={ rows ->
            val id=flags.pinned
            if(uid==account.uid && id.isNotEmpty()) {
                val candidate=rows.firstOrNull {it.id==id} ?: known.firstOrNull {it.id==id} ?: detailReader.show(account,id)
                candidate.takeIf { it.authorId==account.uid && account.sameSession(user) && flags.pinned==id }
            } else null
        }) {
            if(account.sameSession(user) && settings.config[Option.BROWSE_HISTORY]) history.visit(account.uid,it)
        }
    }
    fun showPost(post: Post, tab: Section = Section.COMMENT,origin: CardOrigin?=null) {
        val active = user ?: return
        if (detail?.post?.id == post.id) return
        if(settings.config[Option.BROWSE_HISTORY]) flags.mark(post.id)
        details.add(DetailModel(post,tab,active,detailReader,viewModelScope,origin,opened={ row ->
            if(active.sameSession(user) && settings.config[Option.BROWSE_HISTORY]) history.read(active.uid,row)
        }) { changed -> if(active.sameSession(user)) reflect(changed) })
    }
    internal fun reflect(changed:Post) {
        destinations.forEach {
            when(it) {
                is SearchModel -> it.lists.values.forEach { list -> list.replace(changed) }
                is ProfileModel -> it.reflect(changed)
                is DetailModel -> it.reflect(changed)
                is LibraryModel -> it.update(changed)
            }
        }
        updateFeeds(changed.id) { rows -> rows.map { it.synced(changed) } }
    }
    private fun updateFeeds(id:String,change:(List<Post>)->List<Post>) {
        fun update(data:Timeline)=if(data.posts.any { it.id==id || it.repost?.id==id })
            data.copy(posts=change(data.posts)) else data
        feed.snapshot?.let { feed=feed.copy(snapshot=update(it)) }
        recentFeeds.replaceAll { _,data -> update(data) }
    }
    internal val history=BrowseHistory(app,store.namespace)
    internal val flags=ReadingFlags(app,store.namespace)
    internal val collections get()= (detailReader as? LibraryApi) ?: web as? LibraryApi
    internal fun library(kind:Shelf,uid:String="",title:String="",container:String="",groupId:String="",place:PostPlace?=null) {
        val active=user ?: return
        val query=LibraryQuery(kind,uid,title,topicId=container,groupId=groupId,place=place)
        val opened=(current as? LibraryModel)?.base
        if(opened==query || place!=null && opened?.place?.container==place.container) return
        details.add(LibraryModel(query,active,history,collections,viewModelScope,flags))
    }
    internal var operations by mutableStateOf<Set<String>>(emptySet())
        private set
    internal fun notify(text:String) {
        android.widget.Toast.makeText(getApplication<Application>(),text,android.widget.Toast.LENGTH_SHORT).show()
    }
    internal fun action(key:String,run:suspend (Account)->Unit) {
        val active=user ?: return
        val id=active.uid+":"+key
        if(id in operations) return
        operations=operations+id
        viewModelScope.launch {
            try { run(active) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if(active.sameSession(user)) notify((e as? RemoteIssue)?.message ?: "操作未确认，请刷新后核对")
            } finally { operations=operations-id }
        }
    }
    internal fun applyChange(key:String,request:Submission,success:()->Unit) {
        action(key) { active ->
            detailReader.submit(active,request)
            if(active.sameSession(user)) success()
        }
    }
    internal fun deletePost(post:Post) {
        val account=user ?: return
        if(post.authorId!=account.uid || !post.id.matches(digits)) return
        applyChange("delete-"+post.id,Submission("/profile/delMyblog",mapOf("mid" to post.id))) {
            if(flags.pinned==post.id) flags.pin("")
            if(detail?.post?.id==post.id) closePost()
            updateFeeds(post.id) { rows -> rows.filterNot { it.id==post.id } }
            destinations.forEach {
                when(it) {
                    is ProfileModel -> it.removePost(post.id)
                    is LibraryModel -> it.update(post,true)
                    is SearchModel -> it.lists.values.forEach { list -> list.remove(post.id) }
                }
            }
            history.clear(account.uid,"post",post.id)
            viewModelScope.launch(Dispatchers.IO) { store.removePost(account,post.id) }
            notify("已删除微博")
        }
    }
    internal fun favorite(post:Post) {
        if(!post.id.matches(digits)) return
        val url=if(post.favorited) "destroyfav" else "createfav"
        applyChange("fav-"+post.id,Submission("/api/statuses/"+url,mapOf("id" to post.id))) {
            reflect(post.copy(favorited=!post.favorited))
            notify(if(post.favorited) "已取消收藏" else "已收藏")
            destinations.filterIsInstance<LibraryModel>().filter { it.kind==Shelf.FAVORITES }.forEach { it.fetch(true) }
        }
    }
    internal fun follow(person:Person) {
        if(!person.uid.matches(digits) || person.uid==user?.uid) return
        val path=if(person.following) "destory" else "create"
        applyChange("follow-"+person.uid,Submission("/api/friendships/"+path,mapOf("uid" to person.uid))) {
            destinations.filterIsInstance<ProfileModel>().forEach {
                if(it.person.uid==person.uid) it.setFollowed(!person.following)
            }
            destinations.filterIsInstance<LibraryModel>().forEach { it.follow(person.uid,!person.following) }
            notify(if(person.following) "已取消关注" else "已关注")
        }
    }
    fun closePost() {
        if (details.isNotEmpty()) details.removeAt(details.lastIndex).close()
        else if(homeTab!="时间线") selectTab("时间线")
        releaseReaders()
    }
    private fun releaseReaders() {
        if(details.isNotEmpty()) return
        if(tabPages.values.none { it is LibraryModel }) detailReader.close()
        if(tabPages.values.none { it is ProfileModel }) people.close()
    }
    private fun clearDetails() {
        keepTabs(emptyList())
        linkedPhotos=null
        editor?.close()
        editor=null
        movie = null
        details.forEach { it.close() }
        details.clear()
        settingsPage=null
        people.close()
        detailReader.close()
    }

    internal var newPage by mutableStateOf<Page?>(null)
        private set
    private var checkingFeed:Job?=null
    private fun clearProbe() {
        checkingFeed?.cancel()
        newPage=null
    }
    internal fun checkFeed(savedOnly:Boolean=false) {
        val account=user ?: return
        val selected=group
        val base=timeline
        if(loading || switchingTo!=null || checkingFeed?.isActive==true || page!=null || !settings.config[Option.FEED_UPDATES]) return
        checkingFeed=viewModelScope.launch {
            try {
                val result=if(savedOnly) withContext(Dispatchers.IO) { store.staged(account,selected,base) } ?: return@launch
                    else {
                        if(web.check(account.profile)!=account.uid) return@launch
                        web.feed(account,selected,null)
                    }
                ensureActive()
                if(account.sameSession(user) && group==selected && settings.config[Option.FEED_UPDATES] &&
                    timeline.posts.firstOrNull()?.id==base.posts.firstOrNull()?.id && (!savedOnly || newPage==null))
                    newPage=result.takeIf { timeline.unseen(it).isNotEmpty() }
            } catch(c:CancellationException) { throw c }
            catch(_:Exception) { /* A failed check must not interrupt reading. */ }
        }
    }
    internal fun acceptFeed(next:Timeline) {
        val account=user ?: return
        val selected=group
        clearProbe()
        feed=feed.copy(snapshot=next)
        issue=null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { store.save(account.profile,next,selected) }
            } catch(_:java.io.IOException) {
                if(account.sameSession(user)) notify("时间线已更新，但无法保存本地缓存")
            }
        }
    }
    private var feedJob: Job? = null
    private var loginJob: Job? = null
    private var generation = 0
    val multiple = BrowserProfiles.multiple

    init {
        if (web is WeiboWeb) BrowserProfiles.prune(users.map { it.profile }.toSet())
        user?.let(::select)
    }

    private fun cancelFeed(reuseSession: Boolean=false) {
        clearProbe()
        generation++
        val running=feedJob?.isActive==true
        feedJob?.cancel()
        switchingTo=null
        failedGroup=null
        loading=false
        if (!reuseSession || running) web.close()
    }

    fun select(a: Account) {
        resolving?.cancel()
        clearDetails()
        cancelFeed()
        if (!a.sameSession(messages?.account)) {
            forgetMessages()
            if (live) MessageAlerts.cancel(getApplication())
            messages=messaging?.let { api -> MessageCenter(a,api,viewModelScope) { counts ->
                if (live && a.sameSession(user)) MessageAlerts.show(getApplication(),a,settings.config,counts)
            }.also {center ->
                center.options=chatsFor(a.uid)
                center.checkAfterReading={settings.config[Option.UNREAD]}
            } }
        }
        user = a
        settings.select(a.uid)
        flags.select(a.uid)
        store.active = a.uid
        managing = false
        verified = false
        issue = null
        groups = store.arranged(a.uid)
        groupMenu = store.menu(a.uid)
        firstFeed=FeedOpening()
        recentFeeds.clear()
        feed = Feed(store.group(a.uid))
        loading = true
        val version = generation
        feedJob = viewModelScope.launch {
            val selected=group
            load(a,version,false,false,opening=selected)
            // A cached opening stays offline, including the group directory.
            if (selected.gid==null && version==generation && verified) syncDirectory(a,version)
        }
    }

    private suspend fun syncDirectory(a:Account,version:Int):List<Group>? {
        try {
            val fresh=web.groups(a.profile)
            if(version!=generation) return null
            store.groups(a.uid,fresh)
            groups=store.arranged(a.uid,fresh)
            return groups
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { return null } // An unavailable directory does not invalidate a saved group.
    }

    private fun showGroup(a: Account,next: Group,data: Timeline?) {
        if (next.gid!=group.gid) {
            feed.snapshot?.let { recentFeeds[group.gid]=it }
            // Bound both small groups and long reading sessions, oldest first.
            while (recentFeeds.size>8 || recentFeeds.values.sumOf { it.posts.size }>4000)
                recentFeeds.remove(recentFeeds.keys.first())
        }
        clearProbe()
        feed=Feed(next,data)
        switchingTo=null
        store.group(a.uid,next)
    }

    internal fun manageGroups(person:Person?=null,origin:androidx.compose.ui.geometry.Rect?=null) {
        user?.let { details.add(GroupDestination(it,person,origin)) }
    }
    private fun checkGroupPage(dest:GroupDestination) {
        if(user?.sameSession(dest.account)!=true || current!==dest || page!=null) throw CancellationException()
    }
    internal suspend fun readMembership(dest:GroupDestination):MemberGroups {
        checkGroupPage(dest)
        val response=collections?.memberships(dest.account,requireNotNull(dest.person).uid) ?: invalidResponse()
        checkGroupPage(dest)
        return MemberGroups.parse(response)
    }
    internal fun createGroup(dest:GroupDestination,name:String) {
        if(dest.busy || dest.edit.loading || current!==dest || page!=null) return
        action("create-group") { active ->
            checkGroupPage(dest)
            dest.creating=true
            try {
                val api=collections ?: invalidResponse()
                val gid=api.createGroup(active,name)
                checkGroupPage(dest)
                if(dest.person!=null) dest.edit.created(gid)
                dest.revision++
                refreshGroups()
            } finally { dest.creating=false }
        }
    }
    internal fun saveMembership(dest:GroupDestination) {
        val person=dest.person ?: return
        if(current!==dest || page!=null || dest.busy || !dest.edit.dirty) return
        action("group-membership") { active ->
            checkGroupPage(dest)
            val touched=mutableSetOf<String>()
            try {
                dest.saved=dest.edit.save(person,{groups},{readMembership(dest)}, { change ->
                    checkGroupPage(dest)
                    touched.add(change.fields.getValue("gid"))
                    detailReader.submit(active,change)
                }) { local ->
                    checkGroupPage(dest)
                    localGroup(local)
                }
            } finally {
                if(user?.sameSession(active)==true && group.gid in touched) refresh()
            }
        }
    }
    private fun applyGroups(a:Account) {
        groups=store.arranged(a.uid)
        if(group.gid!=null || group.local) {
            val renamed=groups.firstOrNull { it.name==group.name }
            if(renamed!=null) feed=feed.copy(group=renamed) else choose(Group.ALL)
        }
    }
    internal fun localGroup(g:Group,delete:Boolean=false) {
        val a=user ?: return
        store.saveGroup(a.uid,g,delete)
        applyGroups(a)
    }
    internal fun saveGroupOrder(page:GroupDestination) {
        val a=user ?: return
        if(current!==page || !a.sameSession(page.account)) return
        groups=page.ordered(groups)
        store.order(a.uid,groups)
        page.order=null
    }
    internal fun labelGroup(group:Group,name:String) {
        val a=user ?: return
        store.alias(a.uid,group,name)
        applyGroups(a)
    }
    internal fun resetGroups() {
        val a=user ?: return
        store.resetGroups(a.uid)
        applyGroups(a)
        refreshGroups()
    }
    internal fun refreshGroups() {
        action("sync-groups") { a ->
            val latest=web.groups(a.profile)
            if(a.sameSession(user)) { store.groups(a.uid,latest);applyGroups(a) }
        }
    }
    fun choose(next: Group) {
        val a=user ?: return
        if (next==switchingTo) return
        if (group.gid==next.gid && (feed.snapshot!=null || (loading && switchingTo==null))) {
            // Local filters can reuse the current server feed, including a pending refresh.
            if (switchingTo!=null) cancelFeed(reuseSession=true)
            if (failedGroup!=null) { failedGroup=null; issue=null }
            showGroup(a,next,feed.snapshot)
            return
        }
        // A group switch is local to this account. Keep the visible list, settings,
        // group directory and account session until the target has real content.
        cancelFeed(reuseSession=true)
        val version=generation
        issue=null
        recentFeeds.remove(next.gid)?.let {
            showGroup(a,next,it)
            return
        }
        switchingTo=next
        loading=true
        feedJob=viewModelScope.launch {
            load(a,version,false,false,opening=next)
        }
    }
    suspend fun cacheSize(type: CacheKind, clear: Boolean): Long {
        val active = user ?: return 0
        if (type==CacheKind.FEED && clear) {
            cancelFeed()
            recentFeeds.clear()
            feed=Feed(group)
            issue=null
        }
        return withContext(Dispatchers.IO) {
            when (type) {
                CacheKind.FEED -> {
                    if (clear) store.clearCache(active.profile)
                    store.bytes(active.profile)
                }
                CacheKind.IMAGE -> imageCacheSize(getApplication(),clear)
                CacheKind.VIDEO -> VideoEngine.cacheSize(getApplication(),clear)
            }
        }
    }

    fun anchor(uid: String, g: Group) = store.anchor(uid,g)
    fun rememberPosition(uid: String, g: Group, a: Anchor) {
        if (a.id.isNotBlank() && users.any { it.uid == uid }) store.anchor(uid,g,a)
    }

    fun retryFeed() = failedGroup?.let(::choose) ?: refresh()

    fun refresh(older: Boolean = false, onRefreshed: (() -> Unit)? = null) {
        val a = user ?: return
        if (loading || page != null || (older && (timeline.end || timeline.next == null))) return
        val version = generation
        failedGroup=null
        loading = true
        if(!older) clearProbe()
        feedJob = viewModelScope.launch { load(a,version,older,false,onRefreshed=onRefreshed) }
    }

    private suspend fun load(a: Account, version: Int, older: Boolean, checkOnly: Boolean, opening:Group?=null,
                             onRefreshed: (() -> Unit)? = null) {
        issue = null
        val switching=switchingTo!=null
        var selected=opening ?: group
        // A saved page (even an empty one) skips the network. Only FeedScreen can
        // decide when the images at the restored position are ready to present.
        suspend fun restore():Boolean {
            val cached=withContext(Dispatchers.IO) { store.snapshot(a.profile,selected) }
            if(version!=generation) return true
            if(cached==null) return false
            showGroup(a,selected,cached)
            return true
        }
        try {
            if(opening!=null && restore()) return
            if(!verified) {
                if(web.check(a.profile)!=a.uid) expired()
                if(version!=generation) return
                verified=true
                BrowserProfiles.persist(a.profile)
            }
            if(checkOnly || version!=generation) return
            if(opening?.gid!=null && !switching) {
                // Only a cache miss needs to resolve a renamed or removed server group.
                val directory=withTimeoutOrNull(2500) { syncDirectory(a,version) }
                if(version!=generation) return
                if(directory!=null) {
                    selected=directory.firstOrNull { it.gid==opening.gid } ?: Group.ALL
                    if(selected==Group.ALL && restore()) return
                }
            }
            val response=web.feed(a,selected,if(older) timeline.next else null)
            if(version!=generation) return
            val merged=(if(opening==null) timeline else emptyTimeline).merge(response,older)
            if(opening!=null) showGroup(a,selected,merged) else feed=feed.copy(snapshot=merged)
            if(!older) onRefreshed?.invoke()
            if(live && !older && selected==Group.ALL)
                MessageAlerts.special(getApplication(),a,settings.config,response.posts,flags.special)
            withContext(Dispatchers.IO) { store.save(a.profile,merged,selected) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (version == generation) {
                if(opening!=null && !switching && selected!=group) showGroup(a,selected,null)
                failedGroup=switchingTo
                switchingTo=null
                issue = e as? RemoteIssue ?: RemoteIssue(RemoteIssue.Kind.NETWORK,"加载未完成，请重试")
                if (issue?.kind == RemoteIssue.Kind.EXPIRED) verified = false
            }
        } finally {
            if (version == generation) loading = false
        }
    }

    fun open(path: String, title: String, sync:WebSync=WebSync.NONE,origin:androidx.compose.ui.geometry.Rect?=null) {
        val a = user ?: return
        cancelFeed()
        page = WebPage(HOME + path, title, a.profile,sync=sync,origin=origin)
    }
    fun reportComment(id: String) {
        val account=user ?: return
        if (!id.matches(digits)) return
        cancelFeed()
        page=WebPage("https://service.account.weibo.com/reportspamobile?rid=$id&type=2&from=40000","投诉",account.profile)
    }
    fun login() {
        if (signing || page != null) return
        cancelFeed()
        val profile = "rr_" + UUID.randomUUID()
        signMessage = ""
        page = WebPage(SIGN_IN, "登录微博", profile, true)
    }
    fun probe(manual: Boolean) {
        val current = page?.takeIf { it.signIn } ?: return
        if (signing) return
        signing = true
        signMessage = ""
        loginJob = viewModelScope.launch {
            try {
                val uid = web.check(current.profile)
                val existing = users.firstOrNull { it.uid == uid }
                if (existing == null && users.size >= 10) {
                    signMessage = "最多可登录 10 个账号"
                    return@launch
                }
                BrowserProfiles.persist(current.profile)
                val a = try {
                    withTimeoutOrNull(6_000) { web.account(current.profile,uid) }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                    ?: Account(uid,existing?.name ?: uid,existing?.avatar.orEmpty(),current.profile)
                if (page != current) return@launch
                val replaced = users.filter { !multiple || it.uid == uid || it.profile == current.profile }
                users = (users - replaced.toSet()) + a
                store.saveAccounts(users,a.uid)
                page = null
                select(a)
                replaced.forEach { old ->
                    if (old.profile != a.profile) {
                        if (old.uid!=a.uid) searchStore(old.uid).clear()
                        if (multiple) BrowserProfiles.forget(old.profile)
                        viewModelScope.launch(Dispatchers.IO) { store.discard(old) }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (manual || (e as? RemoteIssue)?.kind != RemoteIssue.Kind.EXPIRED)
                    signMessage = when ((e as? RemoteIssue)?.kind) {
                        RemoteIssue.Kind.EXPIRED -> "尚未检测到登录，请完成微博验证后重试"
                        else -> "暂时无法确认登录，请检查网络后重试"
                    }
            } finally {
                if (page == current || page == null) signing = false
            }
        }
    }
    fun leaveWeb() {
        val opened = page ?: return
        loginJob?.cancel()
        web.close()
        page = null
        signing = false
        if (opened.signIn && (multiple || users.isEmpty()) && users.none { it.profile == opened.profile }) {
            BrowserProfiles.forget(opened.profile)
        }
        verified = false
        if (user != null && !managing) {
            val a = user ?: return
            val version = generation
            loading = true
            val owner=current
            feedJob = viewModelScope.launch {
                load(a,version,false,feed.snapshot!=null && issue == null)
                fun stillHere()=verified && version==generation && page==null && !managing &&
                    a.sameSession(user) && a.profile==opened.profile && current===owner
                if(!stillHere()) return@launch
                // Only return from an explicit management surface. Do not infer
                // operations from arbitrary links, redirects or WebView titles.
                when(opened.sync) {
                    WebSync.NONE -> Unit
                    WebSync.GROUPS -> if(owner is GroupDestination) {
                        owner.revision++
                        refreshGroups()
                    }
                    WebSync.LIST -> if(owner is LibraryModel && owner.kind in setOf(Shelf.FANS,Shelf.TOPIC)) {
                        owner.fetch(true)
                        if(owner.kind==Shelf.FANS) (previous as? ProfileModel)?.takeIf { it.seed.uid==a.uid }?.fetch(true)
                        else (previous as? LibraryModel)?.takeIf { it.kind==Shelf.SUPER }?.fetch(true)
                    }
                    WebSync.POST -> if(owner is DetailModel && owner.post.authorId==a.uid) {
                        owner.afterWeb()
                        (previous as? ProfileModel)?.takeIf { it.seed.uid==a.uid }?.fetch(true)
                    }
                    WebSync.PROFILE -> if(owner is ProfileModel) owner.afterWeb { person ->
                        if(stillHere()) {
                            if(person.uid==a.uid) refreshIdentity(a,person)
                            else destinations.filterIsInstance<LibraryModel>().forEach { it.follow(person.uid,person.following) }
                        }
                    }
                }
            }
        }
    }

    private fun refreshIdentity(active:Account,person:Person) {
        val revised=active.copy(name=person.name.ifBlank {active.name},avatar=person.face.ifBlank {active.avatar})
        if(revised==active || !active.sameSession(user)) return
        val updated=users.map { if(active.sameSession(it)) revised else it }
        store.saveAccounts(updated,active.uid)
        users=updated
        user=revised
    }

    fun logout(a: Account) {
        if (a.sameSession(user)) {
            clearDetails()
            forgetMessages()
            cancelFeed()
            if (live) MessageAlerts.cancel(getApplication())
        }
        history.clear(a.uid)
        flags.forget(a.uid)
        chatsFor(a.uid).clear()
        publishStore(a.uid).clear()
        searchStore(a.uid).clear()
        settings.forget(a.uid)
        users = users.filterNot { it.uid == a.uid }
        BrowserProfiles.forget(a.profile)
        viewModelScope.launch(Dispatchers.IO) { store.discard(a) }
        if (a.sameSession(user)) {
            user = users.firstOrNull()
            recentFeeds.clear()
            feed = Feed(Group.ALL)
            user?.let(::select) ?: run { managing = true }
        }
        store.saveAccounts(users,user?.uid.orEmpty())
    }
    override fun onCleared() { clearDetails(); forgetMessages(); web.close() }
}
