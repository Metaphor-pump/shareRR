package dev.sharerr

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.*
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

const val HOME = "https://m.weibo.cn/"
const val SIGN_IN = "https://passport.weibo.com/sso/signin?entry=wapsso&source=wapssowb&url=https%3A%2F%2Fm.weibo.cn%2F"
private const val CONFIG = HOME + "api/config"
fun trusted(uri: Uri): Boolean {
    val host = uri.host?.lowercase() ?: return false
    return uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
        listOf("weibo.cn", "weibo.com", "sina.cn", "sina.com.cn").any { host == it || host.endsWith(".$it") }
}

abstract class WeiboClient : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        request.isForMainFrame && !trusted(request.url)

    protected abstract fun recover(view: WebView)

    final override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        recover(view)
        return true
    }
}

object BrowserProfiles {
    val multiple get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, profile: String): WebView = WebView(context).apply {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.setProfile(this, profile)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
        }
    }

    private fun cookies(profile: String): CookieManager =
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) ProfileStore.getInstance().getOrCreateProfile(profile).cookieManager
        else CookieManager.getInstance()

    suspend fun persist(profile: String) {
        val jar = cookies(profile)
        withContext(Dispatchers.IO) { jar.flush() }
    }

    fun forget(profile: String) {
        cookies(profile).removeAllCookies { }
        if (!multiple) WebStorage.getInstance().deleteAllData()
    }

    // AndroidX cannot delete an already loaded profile. Prune unused ones at next cold start.
    fun prune(keep: Set<String>) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        val store = ProfileStore.getInstance()
        store.allProfileNames.filter { it.startsWith("rr_") && it !in keep }.forEach {
            runCatching { store.deleteProfile(it) }
        }
    }
}

private fun networkError() = RemoteIssue(RemoteIssue.Kind.NETWORK, "网络连接失败，请稍后重试")
private fun webError() = RemoteIssue(RemoteIssue.Kind.WEB, "微博需要网页确认，请打开网页版继续")

// Separate from the visible sign-in page. No JavaScript bridge or cookie extraction.
// Same-origin JSON requests, with an account check before explicit submissions.
class WeiboWeb(private val context: Context) : Weibo, DetailApi, ProfileApi, MessageApi, SearchApi, LibraryApi {
    private val gate = Mutex()
    private var browser: WebView? = null
    private var active: String? = null
    private var sequence = 0L

    override fun close() {
        browser?.apply { stopLoading(); destroy() }
        browser = null
        active = null
    }

    private suspend fun WebView.eval(code: String): String = suspendCancellableCoroutine { pending ->
        evaluateJavascript(code) { if (pending.isActive) pending.resume(it ?: "null") }
    }

    private suspend fun prepare(profile: String): WebView {
        val previous = browser
        if (previous != null && active == profile && previous.url == CONFIG) return previous
        close()
        val web = BrowserProfiles.create(context, profile)
        browser = web
        web.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        val success = CompletableDeferred<Boolean>()
        class RequestClient : WeiboClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (url == CONFIG) success.complete(true)
                else if (url != "about:blank") success.complete(false)
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) success.completeExceptionally(networkError())
            }
            override fun recover(view: WebView) {
                if (browser === view) { browser = null; active = null }
                view.destroy()
                success.completeExceptionally(networkError())
            }
        }
        web.webViewClient = RequestClient()
        web.loadUrl(CONFIG)
        if (!success.await() || web.url != CONFIG) throw webError()
        active = profile
        return web
    }

    private suspend fun get(profile: String, path: String) = request(profile,path,null,null)

    private suspend fun request(
        profile: String, path: String, action: Submission?, owner: String?,image: UploadImage?=null
    ): JSONObject = gate.withLock {
        require(listOf("/api/", "/feed/", "/comments/", "/statuses/", "/message/", "/profile/", "/friendships/").any(path::startsWith))
        try {
            withTimeout(if(image==null) 22_000L else 90_000L) {
                val web = prepare(profile)
                val key = "rr" + (++sequence)
                val body = if (action == null) "null" else JSONObject(action.fields).toString()
                val payload=if(image==null) "null" else {
                    require(path in setOf("/api/statuses/uploadPic","/api/chat/upload") && owner!=null && action!=null)
                    try {
                        for(chunk in image.chunks()) {
                            if(browser!==web || web.url!=CONFIG) throw webError()
                            val append="""(() => {
                                if (location.href !== '$CONFIG') return false;
                                (window.${key}Photo ||= []).push(Uint8Array.from(atob('$chunk'), c=>c.charCodeAt(0)));
                                return true;
                            })()"""
                            if(web.eval(append)!="true") throw webError()
                        }
                    } catch(error:Throwable) {
                        if(browser===web) close()
                        throw error
                    }
                    """new File(window.${key}Photo,'${image.filename}',{type:'${image.mime}'})"""
                }
                val js = """
                  (() => {
                    if (location.origin !== 'https://m.weibo.cn' || location.pathname !== '/api/config') return false;
                    const options = {mode:'same-origin', credentials:'same-origin', cache:'no-store',
                      headers:{'Accept':'application/json', 'X-Requested-With':'XMLHttpRequest'}};
                    const fields = $body;
                    const photo = $payload;
                    delete window.${key}Photo;
                    const send = async () => {
                      if (${owner != null}) {
                        const check = await fetch('/api/config',options);
                        if (!check.ok) return check;
                        const cfg = (await check.json()).data;
                        if (!cfg || !cfg.login || String(cfg.uid) !== ${JSONObject.quote(owner.orEmpty())} || (fields && !cfg.st))
                          return new Response('',{status:401});
                        if (!fields) return fetch(${JSONObject.quote(path)},options);
                        options.method='POST';
                        options.redirect='error';
                        if(photo) {
                          options.body=new FormData();
                          if(${path=="/api/chat/upload"}) {
                            options.body.append('file',photo);
                            Object.entries(fields).forEach(([k,v])=>options.body.append(k,v));
                          } else {
                            options.body.append('type','json');
                            options.body.append('pic',photo);
                          }
                          options.body.append('st',cfg.st);
                        } else options.body=new URLSearchParams({...fields,st:cfg.st});
                      }
                      return fetch(${JSONObject.quote(path)},options);
                    };
                    send().then(async r => {
                      if (r.status === 401) return 'expired';
                      if (!r.ok) return r.status >= 500 ? 'network' : 'web';
                      const text = await r.text();
                      if (!text.trimStart().startsWith('{')) return 'web';
                      if (location.pathname === ${JSONObject.quote(path)}) {
                        const data = JSON.parse(text).data;
                        if (!data || data.login == null) return 'web';
                        return JSON.stringify({data:{login:data.login,uid:data.uid}});
                      }
                      return text;
                    }).then(result => window.$key = result).catch(() => window.$key = 'network');
                    return true;
                  })()
                """.trimIndent()
                if (web.eval(js) != "true") throw webError()
                var raw: String
                do {
                    delay(120)
                    if (browser !== web || web.url != CONFIG) throw webError()
                    raw = web.eval("(() => { const r=window.$key; delete window.$key; return r || null })()")
                } while (raw == "null")
                withContext(Dispatchers.Default) {
                    when (val data = JSONTokener(raw).nextValue() as? String) {
                        "expired" -> expired()
                        "web" -> throw webError()
                        "network" -> throw networkError()
                        null -> invalidResponse()
                        else -> JSONObject(data)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            close()
            throw networkError()
        } catch (e: org.json.JSONException) {
            invalidResponse()
        } catch (e: RemoteIssue) {
            close()
            throw e
        }
    }

    override suspend fun hot(account: Account): List<HotBoard> {
        val result=get(account.profile,hotPath())
        return try {
            withContext(Dispatchers.Default) { HotBoard.parse(result) }
        } catch(e: RemoteIssue) {
            if(e.kind!=RemoteIssue.Kind.FORMAT) throw e
            HotBoard.parse(get(account.profile,hotPath(compact=true)))
        }
    }
    override suspend fun suggest(account: Account,term: String): SearchHints {
        val response=get(account.profile,suggestionPath(term))
        return withContext(Dispatchers.Default) { SearchHints.parse(response) }
    }
    override suspend fun results(account: Account,request: SearchRequest): SearchPage {
        val response=if(request.kind==SearchKind.FOLLOWING) readForAccount(account,request.path())
            else get(account.profile,request.path())
        return withContext(Dispatchers.Default) { SearchPage.parse(response,request) }
    }

    private suspend fun readForAccount(account: Account, path: String) = request(account.profile,path,null,account.uid)

    override suspend fun unread(account: Account) =
        Unread.parse(readForAccount(account,"/api/remind/unread?t=${System.currentTimeMillis()}"))

    override suspend fun inbox(account: Account, kind: InboxKind, page: Int): InboxPage {
        val json=readForAccount(account,kind.path(page))
        return withContext(Dispatchers.Default) { InboxPage.parse(json,kind,page) }
    }
    override suspend fun reviewApplication(account:Account,notice:GroupNotification,allow:Boolean) {
        reviewInGroup(context,account,notice,allow) {
            if(check(account.profile)!=account.uid) expired()
        }
    }

    override suspend fun groupNotifications(account:Account,before:String):List<GroupNotification> {
        if(check(account.profile)!=account.uid) expired()
        return loadGroupNotifications(context,account,before)
    }

    override suspend fun members(account:Account,peer:ChatPeer):List<ChatParticipant> {
        if(check(account.profile)!=account.uid) expired()
        return loadChatMembers(context,account,peer)
    }

    override suspend fun groupsForChat(account:Account):List<InboxItem> {
        if(check(account.profile)!=account.uid) expired()
        return loadJoinedGroups(context,account)
    }

    override suspend fun recall(account:Account,peer:ChatPeer,line:ChatLine) {
        recallWebIm(context,account,recallRequest(account,peer,line)) {
            if(check(account.profile)!=account.uid) expired()
        }
    }

    override suspend fun chat(account: Account, peer: ChatPeer, before: String, since: String): ChatPage {
        val json=readForAccount(account,peer.path(before,since))
        val page=withContext(Dispatchers.Default) { ChatPage.parse(json,peer) }
        return loadGroupContent(context,account,peer,before,page)
    }
    override suspend fun send(account: Account, peer: ChatPeer, text: String) {
        submit(account,peer.send(text))
    }

    override suspend fun sendGroupText(account:Account,peer:ChatPeer,text:String):ChatLine? {
        require(peer.group)
        val action=peer.send(text)
        return groupReceipt(request(account.profile,action.path,action,account.uid),peer,account.uid)
    }

    override suspend fun sendPhoto(account:Account,peer:ChatPeer,photo:Uri,caption:String) {
        val image=selectedImage(context.contentResolver,photo)
        val fields=mapOf((if(peer.group) "tochatid" else "tuid") to peer.id)
        val upload=Submission("/api/chat/upload",fields)
        val data=request(account.profile,upload.path,upload,account.uid,image).requireSuccess().optJSONObject("data") ?: invalidResponse()
        val ids=data.value("fids").takeIf { it.isNotBlank() } ?: invalidResponse()
        submit(account,peer.sendPhoto(ids,caption))
    }

    override suspend fun show(account: Account, id: String): Post {
        require(id.matches(digits))
        val item = get(account.profile,"/statuses/show?id=$id").requireSuccess().optJSONObject("data")
        return item?.asPost()?.takeIf { it.id == id } ?: invalidResponse()
    }

    override suspend fun expand(account: Account, post: Post): Post {
        if (!post.longText || !post.id.matches(digits)) return post
        val data = get(account.profile,"/statuses/extend?id=${post.id}").requireSuccess().optJSONObject("data")
        val full = data?.value("longTextContent")?.takeIf { it.isNotBlank() } ?: invalidResponse()
        return post.copy(html=full,longText=false)
    }

    override suspend fun thread(account: Account, query: ThreadQuery): ThreadPage {
        val json = get(account.profile,query.path())
        return withContext(Dispatchers.Default) { ThreadPage.parse(json,query) }
    }

    // Called only on an explicit user action. Never automatically replay a write.
    override suspend fun upload(account:Account,uri:Uri):String {
        val image=selectedImage(context.contentResolver,uri)
        val action=Submission("/api/statuses/uploadPic",emptyMap())
        val json=request(account.profile,action.path,action,account.uid,image).requireSuccess()
        val id=json.value("pic_id").ifBlank { json.optJSONObject("data")?.value("pic_id").orEmpty() }
        if(!id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) invalidResponse()
        return id
    }

    override suspend fun submit(account: Account, action: Submission) {
        val response = request(account.profile,action.path,action,account.uid).requireSuccess()
        if (response.optInt("ok") != 1 && !response.optBoolean("ok")) invalidResponse()
    }

    override suspend fun check(profile: String) = get(profile, "/api/config").userId()

    override suspend fun account(profile: String, uid: String): Account {
        val info = get(profile, "/api/container/getIndex?type=uid&value=$uid")
            .optJSONObject("data")?.optJSONObject("userInfo") ?: invalidResponse()
        if (info.value("id") != uid) invalidResponse()
        return Account(uid, info.value("screen_name").ifBlank { uid },
            safeImage(info.value("profile_image_url")), profile)
    }

    override suspend fun person(account: Account, uid: String): Person {
        require(uid.matches(digits))
        return Person.parse(get(account.profile,"/api/container/getIndex?type=uid&value=$uid"),uid)
    }
    override suspend fun profilePosts(account: Account,container: String,page: Int,since: String): ProfilePage {
        val json = get(account.profile,profilePath(container,page,since))
        return withContext(Dispatchers.Default) { ProfilePage.parse(json) }
    }

    override suspend fun library(account:Account,query:LibraryQuery)=
        request(account.profile,query.path(account),null,account.uid)

    override suspend fun memberships(account:Account,uid:String):JSONObject {
        require(uid.matches(digits))
        return request(account.profile,"/friendships/groups?uid=$uid",null,account.uid).requireSuccess()
    }

    override suspend fun createGroup(account:Account,name:String):String? {
        require(name.isNotBlank() && name.length<=16)
        val action=Submission("/friendships/groupscreate",mapOf("name" to name))
        val response=request(account.profile,action.path,action,account.uid).requireSuccess()
        if(!response.flag("ok")) invalidResponse()
        val group=response.optJSONObject("data") ?: return null
        return group.value("gid").ifEmpty { group.value("idstr") }.takeIf { it.matches(digits) }
    }

    override suspend fun groups(profile: String): List<Group> {
        val response = get(profile,"/api/config/list")
        val list = response.optJSONObject("data")?.optJSONArray("groups") ?: invalidResponse()
        return Group.parse(list)
    }
    override suspend fun feed(account: Account, group: Group, before: String?): Page {
        val json = get(account.profile, group.path(before))
        return withContext(Dispatchers.Default) { Page.parse(json) }
    }
}
