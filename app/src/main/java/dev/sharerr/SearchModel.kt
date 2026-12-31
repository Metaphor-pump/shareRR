package dev.sharerr

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.core.content.edit
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal fun recentSearches(previous: List<String>,keyword: String): List<String> {
    val term=searchTerm(keyword)
    return if(term.isEmpty()) previous else (listOf(term)+previous).distinct().take(8)
}

data class CachedBoard(val boards: List<HotBoard>, val saved: Long) {
    fun fresh(now: Long) = boards.isNotEmpty() && now-saved in 0L..179999L
}
interface SearchStorage {
    fun history(): List<String>
    fun saveHistory(terms: List<String>)
    fun cached(): CachedBoard
    fun cache(value: CachedBoard)
}
class SearchStore(context: Context, namespace: String, uid: String): SearchStorage {
    private val prefs=context.getSharedPreferences("$namespace-search-$uid",Context.MODE_PRIVATE)
    override fun history(): List<String> = runCatching {
        val values=JSONArray(prefs.getString("history","[]"))
        (0 until values.length()).map { searchTerm(values.optString(it)) }
            .filter(String::isNotBlank).distinct().take(8)
    }.getOrDefault(emptyList())

    override fun saveHistory(terms: List<String>) {
        prefs.edit { if(terms.isEmpty()) remove("history") else putString("history",JSONArray(terms).toString()) }
    }
    override fun cached()=runCatching {
        CachedBoard(HotBoard.restore(JSONArray(prefs.getString("hot","[]"))),prefs.getLong("saved",0))
    }.getOrDefault(CachedBoard(emptyList(),0))
    override fun cache(value: CachedBoard) {
        val hot=JSONArray(value.boards.map { board ->
            JSONObject().put("rising",board.rising).put("items",JSONArray(board.words.map(HotWord::asJson)))
        })
        prefs.edit { putString("hot",hot.toString());putLong("saved",value.saved) }
    }
    fun clear() { prefs.edit { clear() } }
}

enum class SearchMode { EDIT, RESULTS, RANKING }
class SearchList(val kind: SearchKind) {
    val list=LazyListState()
    var rows by mutableStateOf(emptyList<SearchHit>())
        private set
    var filter by mutableStateOf(SearchFilter())
    var facets by mutableStateOf(emptyList<SearchFacet>())
    var facet by mutableStateOf<SearchFacet?>(null)
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)
        private set
    var next by mutableStateOf<SearchCursor?>(SearchCursor())
        private set
    var error by mutableStateOf<RemoteIssue?>(null)
    var retryOlder=false
    fun merge(page: SearchPage,older: Boolean) {
        if(!older && (page.facets.isNotEmpty() || facet==null)) facets=page.facets
        val previous=if(older) rows else emptyList()
        val updated=(previous+page.rows).distinctBy { it.key }
        next=if(older && (page.next==next || updated.size==previous.size)) null else page.next
        rows=updated
        // The loading footer starts at index zero. Do not follow its key below the new results.
        if(!older) list.requestScrollToItem(0)
        loaded=true
    }
    internal fun remove(id:String) { rows=rows.filterNot { it is FoundPost && it.post.id==id } }
    fun replace(post: Post) {
        rows=rows.map { if(it is FoundPost) FoundPost(it.post.synced(post)) else it }
    }
}

class SearchModel(private val account: Account,private val api: SearchApi,private val store: SearchStorage,
                  owner: CoroutineScope,private val config: ()->Preferences,initial: String="",kind:SearchKind?=null,val fromTopic:Boolean=false,
                  autoLoad:Boolean=true): Destination {
    private val jobs=CoroutineScope(owner.coroutineContext+SupervisorJob(owner.coroutineContext.job))
    private var resultJob: Job?=null
    private var suggestJob: Job?=null
    private var hotJob: Job?=null
    private var generation=0
    private var returnFromEdit=SearchMode.EDIT
    private var returnFromResults=SearchMode.EDIT
    var mode by mutableStateOf(SearchMode.EDIT)
        private set
    var history by mutableStateOf(store.history())
        private set
    var expanded by mutableStateOf(false)
    internal var focusRequested by mutableStateOf(false)
    var input by mutableStateOf("")
        private set
    var hints by mutableStateOf(SearchHints())
        private set
    var suggesting by mutableStateOf(false)
        private set
    var hintError by mutableStateOf(false)
        private set
    private var cached=store.cached()
    var boards by mutableStateOf(cached.boards)
        private set
    var ranking by mutableIntStateOf(0)
    val hotLists=List(2) { LazyListState() }
    var hotLoading by mutableStateOf(false)
        private set
    var hotError by mutableStateOf<RemoteIssue?>(null)
        private set
    var keyword by mutableStateOf("")
        private set
    var selected by mutableStateOf(SearchKind.ALL)
        private set
    var channels by mutableStateOf(SearchKind.entries.toList())
        private set
    var lists by mutableStateOf(newLists())
        private set
    val current get()=lists.getValue(selected)
    var searchId by mutableIntStateOf(0)
        private set
    private fun newLists()=SearchKind.entries.associateWith { SearchList(it) }
    init {
        if(initial.isNotBlank()) submit(initial,kind)
        else if(autoLoad && !config()[Option.HIDE_HOT_SEARCH]) refreshHot(false)
    }

    // A pager can measure a neighbour on a cancelled swipe. Load hot searches only on entry.
    internal fun enterTab() {
        history=store.history()
        if(mode==SearchMode.EDIT && input.isBlank() && !config()[Option.HIDE_HOT_SEARCH]) refreshHot(false)
    }

    private fun stopHints() {
        suggestJob?.cancel()
        hints=SearchHints()
        suggesting=false
        hintError=false
    }
    private fun stopResults() {
        generation++
        resultJob?.cancel()
        current.loading=false
    }
    private fun stopHot() {
        hotJob?.cancel()
        hotLoading=false
    }
    private fun editHome() {
        stopResults()
        stopHints()
        mode=SearchMode.EDIT
        returnFromEdit=SearchMode.EDIT
        focusRequested=false
        input=""
        if(!config()[Option.HIDE_HOT_SEARCH]) refreshHot(false)
    }
    fun edit() {
        if(mode==SearchMode.RANKING) editHome()
        focusRequested=true
        if(mode!=SearchMode.RESULTS) return
        stopResults()
        returnFromEdit=mode
        mode=SearchMode.EDIT
        type(keyword)
    }
    fun type(value: String) {
        if(mode!=SearchMode.EDIT) edit()
        input=value.take(120)
        stopHints()
        val word=searchTerm(input)
        if(word.isBlank()) {
            if(!config()[Option.HIDE_HOT_SEARCH]) refreshHot(false)
            return
        }
        stopHot()
        if(!config()[Option.SEARCH_HINTS]) return
        suggesting=true
        suggestJob=jobs.launch {
            delay(300)
            try {
                val response=api.suggest(account,word)
                ensureActive()
                hints=response
            } catch(e: CancellationException) { throw e }
            catch(_: Exception) { if(isActive) hintError=true }
            finally { if(isActive) suggesting=false }
        }
    }
    private fun changeHistory(words: List<String>) {
        history=words
        if(words.size<=2) expanded=false
        store.saveHistory(words)
    }
    fun remove(word: String)=changeHistory(history-word)
    fun clearHistory()=changeHistory(emptyList())
    fun showRanking() {
        stopHints()
        mode=SearchMode.RANKING
        refreshHot(false)
    }
    fun refreshHot(force: Boolean=true) {
        if(hotLoading || !force && cached.fresh(System.currentTimeMillis())) return
        hotLoading=true
        hotError=null
        hotJob=jobs.launch {
            try {
                val fresh=api.hot(account)
                ensureActive()
                if(fresh.isEmpty()) invalidResponse()
                ranking=ranking.coerceAtMost(fresh.lastIndex)
                boards=fresh
                cached=CachedBoard(fresh,System.currentTimeMillis())
                store.cache(cached)
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { if(isActive) hotError=e.asSearchError() }
            finally { if(isActive) hotLoading=false }
        }
    }
    fun submit(word: String=input,kind: SearchKind?=null) {
        val term=searchTerm(word)
        if(term.isBlank()) return
        val prev=mode
        val channel=kind ?: if(prev==SearchMode.EDIT && returnFromEdit==SearchMode.RESULTS) selected else SearchKind.ALL
        stopHints()
        stopResults()
        stopHot()
        if(config()[Option.SAVE_SEARCH_HISTORY]) changeHistory(recentSearches(history,term))
        if(prev==SearchMode.RANKING) returnFromResults=SearchMode.RANKING
        else if(prev==SearchMode.EDIT && returnFromEdit!=SearchMode.RESULTS) returnFromResults=SearchMode.EDIT
        keyword=term
        input=term
        mode=SearchMode.RESULTS
        lists=newLists()
        selected=channel
        currentPageKey=Any()
        searchId++
        load()
    }
    fun select(kind: SearchKind) {
        if(kind==selected || mode!=SearchMode.RESULTS) return
        stopResults()
        selected=kind
        if(!current.loaded) load()
    }
    fun refine(value:SearchFacet?) {
        if(current.facet==value || (value!=null && value !in current.facets)) return
        stopResults()
        current.facet=value
        current.list.requestScrollToItem(0)
        load()
    }
    fun load(older: Boolean=false) {
        val list=current
        if(mode!=SearchMode.RESULTS || list.loading) return
        val cursor=if(older) list.next ?: return else SearchCursor()
        val request=SearchRequest(keyword,selected,cursor,list.facet)
        val id=++generation
        list.loading=true
        list.error=null
        list.retryOlder=older
        resultJob=jobs.launch {
            try {
                val page=api.results(account,request)
                ensureActive()
                if(id!=generation) return@launch
                if(!older && page.channels.isNotEmpty()) {
                    // Only follow known channel IDs, never an arbitrary scheme from a card.
                    channels=(page.channels+SearchKind.entries).distinct()
                }
                list.merge(page,older)
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { if(isActive && id==generation) list.error=e.asSearchError() }
            finally { if(id==generation) list.loading=false }
        }
    }
    internal val rankingBehind get()=mode==SearchMode.RESULTS && returnFromResults==SearchMode.RANKING
    internal var currentPageKey:Any=Any()
        private set
    val directResults get()=fromTopic && mode==SearchMode.RESULTS
    val atRoot get()=directResults || mode==SearchMode.EDIT && returnFromEdit!=SearchMode.RESULTS && input.isEmpty()
    fun back(): Boolean {
        if(directResults) return false
        when(mode) {
            SearchMode.EDIT -> {
                if(returnFromEdit==SearchMode.RESULTS) {
                    stopHints();stopHot()
                    mode=SearchMode.RESULTS
                    input=keyword
                    if(!current.loaded) load()
                } else if(input.isNotEmpty()) type("") else return false
            }
            SearchMode.RESULTS -> {
                if(returnFromResults==SearchMode.RANKING) {
                    stopResults()
                    showRanking()
                } else editHome()
            }
            SearchMode.RANKING -> editHome()
        }
        return true
    }
    override fun close() {
        generation++
        jobs.cancel()
        api.close()
    }
}

private fun Exception.asSearchError()=this as? RemoteIssue ?:
    RemoteIssue(RemoteIssue.Kind.NETWORK,"网络连接失败，请稍后重试")
