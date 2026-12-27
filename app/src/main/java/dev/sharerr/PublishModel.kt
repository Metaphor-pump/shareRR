package dev.sharerr

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal enum class PublishKind(val title:String,val limit:Int,val images:Int=1) {
    NEW("发微博",2000,18), REPOST("转发微博",500), COMMENT("发评论",140), REPLY("回复评论",140)
}

internal enum class Audience(val label:String,val code:Int) {
    PUBLIC("公开",0), FRIENDS("好友圈",6), PRIVATE("仅自己可见",1)
}

internal fun publishLength(text:String):Int {
    var units=0
    var i=0
    val value=text.trim()
    while(i<value.length) {
        val code=value.codePointAt(i)
        units+=if(code<128) 1 else 2
        i+=Character.charCount(code)
    }
    return (units+1)/2
}

private fun publishKind(draft:Draft?)=when(draft?.section) {
    null -> PublishKind.NEW
    Section.REPOST -> PublishKind.REPOST
    Section.CHILD -> PublishKind.REPLY
    Section.COMMENT -> PublishKind.COMMENT
    Section.LIKE -> error("Invalid editor")
}

internal fun publishRequest(draft:Draft?,postId:String?,text:String,ids:List<String>,audience:Audience,dual:Boolean):Submission {
    val kind=publishKind(draft)
    require(ids.size<=kind.images && ids.all { it.isNotBlank() && ',' !in it })
    require(publishLength(text)<=kind.limit)
    val content=text.trim().ifBlank {
        when {
            kind==PublishKind.REPOST -> "转发微博"
            ids.isEmpty() -> error("内容不能为空")
            kind==PublishKind.NEW -> "分享图片"
            else -> "图片评论"
        }
    }
    val base=draft?.action(requireNotNull(postId),content)
        ?: Submission("/api/statuses/update",mapOf("content" to content))
    val fields=base.fields.toMutableMap()
    if(ids.isNotEmpty()) fields["picId"]=ids.joinToString(",")
    if(kind==PublishKind.NEW && audience!=Audience.PUBLIC) fields["visible"]=audience.code.toString()
    if(kind!=PublishKind.NEW && dual) fields["dualPost"]="1"
    return base.copy(fields=fields)
}

internal fun editRequest(account:Account,post:Post,body:String):Submission {
    require(post.id.matches(digits) && post.authorId==account.uid && post.canEdit && body.isNotBlank())
    val original=post.repost
    val fields=mutableMapOf("content" to body.trim(),"editId" to post.id)
    if(original!=null) {
        require(original.id.matches(digits))
        fields["id"]=original.id
        fields["mid"]=original.id
    }
    if(post.pictureIds.isNotEmpty()) {
        require(post.pictureIds.all { it.matches(Regex("[a-zA-Z0-9_-]{1,128}")) })
        fields["pids"]=post.pictureIds.joinToString(",")
    }
    return Submission(if(original!=null) "/api/statuses/repost" else "/api/statuses/update",fields)
}

internal class PublishModel(
    val account:Account,val draft:Draft?,val post:Post?,private val initial:String,
    private val api:DetailApi,owner:CoroutineScope,val editing:Boolean=false,private val finish:(Boolean)->Unit
) {
    var origin:androidx.compose.ui.geometry.Rect?=null
    val kind=publishKind(draft)
    var key="draft-${kind.name}-${post?.id.orEmpty()}-${draft?.target?.id.orEmpty()}"
    init { if(editing) key+="-edit" }
    private val jobs=CoroutineScope(owner.coroutineContext+SupervisorJob(owner.coroutineContext.job))
    var text by mutableStateOf(initial)
    var initialized=false
    var restored=false
    var cursor=initial.length
    var photos by mutableStateOf<List<Uri>>(emptyList())
        private set
    var video by mutableStateOf<Uri?>(null)
        private set
    fun attachVideo(uri:Uri) {
        if(pending || editing || kind!=PublishKind.NEW || photos.isNotEmpty() || uri.scheme!="content") return
        video?.let {removed+=it}
        scheduled=0L
        destinations=listOf(account)
        video=uri
    }
    fun removeVideo() {video?.let {removed+=it};video=null;error=null}
    var review by mutableIntStateOf(-1)
    var reviewSource:androidx.compose.ui.geometry.Rect?=null
    val removed=mutableSetOf<Uri>()
    fun replace(old:Uri,new:Uri) {
        check(!pending && old in photos)
        removed+=old
        photos=photos.map {if(it==old) new else it}
        uploaded.remove(old)
        error=null
    }
    var audience by mutableStateOf(Audience.PUBLIC)
    var dual by mutableStateOf(false)
    var progress by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var importing by mutableStateOf(false)
    val pending get()=progress!=null || importing
    val dirty get()=video!=null || text!=initial || photos.isNotEmpty() || audience!=Audience.PUBLIC || dual
    val ready get()=video==null && (!editing || (text.isNotBlank() && text!=initial)) && exitResult==null && !pending && publishLength(text)<=kind.limit &&
        (text.isNotBlank() || photos.isNotEmpty() || kind==PublishKind.REPOST)
    private val uploaded=mutableMapOf<Uri,String>()
    fun addImages(selected:List<Uri>) {
        if(video!=null || pending || selected.isEmpty()) return
        val valid=selected.filter { it.scheme=="content" }
        val items=(photos+valid).distinct()
        error=when {
            valid.size<selected.size -> "部分图片无法读取，请重新选择"
            items.size>kind.images -> "最多选择 ${kind.images} 张图片"
            else -> null
        }
        photos=items.take(kind.images)
    }
    fun remove(uri:Uri) {
        if(pending) return
        removed+=uri
        photos=photos-uri
        uploaded.remove(uri)
        error=null
    }
    fun move(from:Int,to:Int) {
        if(!pending && from in photos.indices && to in photos.indices)
            photos=photos.toMutableList().apply { add(to,removeAt(from)) }
    }
    var exitResult by mutableStateOf<Boolean?>(null)
        private set
    var animated=false
    private fun requestExit(sent:Boolean) {
        if(animated) exitResult=sent else finishNow(sent)
    }
    fun finishNow(sent:Boolean=exitResult==true) { finish(sent);close() }
    fun cancel() { if(!pending) requestExit(false) }
    fun close() { jobs.cancel() }

    // Upload only on explicit send. A failed image never produces a partial post.
    var scheduled by mutableLongStateOf(0L)
    var destinations by mutableStateOf(listOf(account))
    private var finished=emptySet<Account>()
    val delivered get()=finished
    fun send(onSuccess:()->Unit={}) {
        if(!ready) return
        val body=text
        val images=photos
        val visibility=audience
        val both=dual
        val targets=if(!editing && kind==PublishKind.NEW) destinations.distinctBy {it.uid} else listOf(account)
        if(targets.isEmpty() || scheduled!=0L) return
        progress="正在发送"
        error=null
        jobs.launch {
            try {
                for(target in targets) {
                    if(target in finished) continue
                    val label=if(targets.size>1) " · "+target.name else ""
                    val ids=images.mapIndexed { index,uri ->
                        progress="正在上传图片 ${index+1}/${images.size}"+label
                        if(target==account) uploaded[uri] ?: api.upload(target,uri).also { uploaded[uri]=it }
                        else api.upload(target,uri)
                    }
                    ensureActive()
                    progress="正在发送"+label
                    val request=if(editing) editRequest(target,requireNotNull(post),body)
                        else publishRequest(draft,post?.id,body,ids,visibility,both)
                    api.submit(target,request)
                    finished=finished+target
                }
            } catch(e:CancellationException) {
                throw e
            } catch(e:Exception) {
                error=(e as? RemoteIssue)?.message ?: if(progress?.startsWith("正在上传")==true)
                    "图片上传失败，请检查图片后重试" else "未确认发送结果，请先刷新核对"
                if(finished.isNotEmpty()) {
                    error="已成功发送至 "+finished.joinToString("、") {it.name}+"。其余账号："+error
                    destinations=targets.filterNot { it in finished }
                }
                return@launch
            } finally { progress=null }
            onSuccess()
            requestExit(true)
        }
    }
}

// The picker grants scoped access to selected images. Only an explicitly saved
// draft keeps the permission beyond this session.
internal class PublishStore(context:Context,namespace:String,private val uid:String) {
    private val app=context.applicationContext
    private val resolver=app.contentResolver
    private val file=context.getSharedPreferences("$namespace-publish",Context.MODE_PRIVATE)
    private fun key(name:String)="$uid:$name"
    fun recent(kind:String):List<String> = runCatching {
        val list=JSONArray(file.getString(key(kind),"[]"))
        List(list.length()) { list.getString(it) }
    }.getOrDefault(emptyList())
    fun record(kind:String,term:String) {
        val items=(listOf(term)+recent(kind)).distinct().take(32)
        file.edit { putString(key(kind),JSONArray(items).toString()) }
    }
    private fun images(data:JSONObject):List<Uri> {
        val items=data.optJSONArray("images") ?: return emptyList()
        return List(items.length()) { items.optString(it).toUri() }.filter { it.scheme=="content" }
    }
    private fun allImages()=file.all.filterKeys { it.substringAfter(':').startsWith("draft-") }.values.flatMap {
        runCatching { val data=JSONObject(it.toString());images(data)+listOfNotNull(data.value("video").takeIf(String::isNotBlank)?.toUri()) }.getOrDefault(emptyList())
    }.toSet()
    private fun isCopy(uri:Uri)=uri.authority==app.packageName+".postimages" &&
        when(uri.pathSegments.firstOrNull()) {
            "draft_images" -> uri.lastPathSegment.orEmpty().matches(Regex("[0-9a-f-]{36}[.]img"))
            "draft_videos" -> uri.lastPathSegment.orEmpty().matches(Regex("[0-9a-f-]{36}[.]mp4"))
            else -> false
        }
    fun discardCopies(uris:List<Uri>) { release(uris.filter(::isCopy).toSet()) }
    private fun release(unused:Set<Uri>) {
        for(uri in unused-allImages()) runCatching {
            if(isCopy(uri)) java.io.File(app.filesDir,(if(uri.pathSegments.first()=="draft_images") "draft-images/" else "draft-videos/")+uri.lastPathSegment).delete()
            else resolver.releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    fun drafts():List<SavedDraft> = file.all.mapNotNull { (name,value) ->
        if(!name.startsWith(key("draft-"))) null else runCatching {
            SavedDraft.parse(name.removePrefix(key("")),JSONObject(value.toString()))
        }.getOrNull()
    }.sortedByDescending { it.stamp }
    // A scheduling claim must check commit()'s boolean result. KTX edit(commit=true) returns Unit.
    @android.annotation.SuppressLint("UseKtx")
    private fun commitDraft(name:String,data:JSONObject)=file.edit().putString(key(name),data.toString()).commit()
    fun save(m:PublishModel,future:Long=0):Boolean {
        val previous=allImages()
        return try {
            m.photos.filterNot(::isCopy).forEach { resolver.takePersistableUriPermission(it,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val data=JSONObject().put("text",m.text).put("images",JSONArray(m.photos.map { it.toString() }))
                .put("editing",m.editing).put("audience",m.audience.name).put("dual",m.dual).put("time",System.currentTimeMillis())
            m.video?.let { require(future==0L && isCopy(it));data.put("video",it.toString()) }
            if(future>0) data.put("schedule",future).put("owner",m.account.profile)
            m.post?.let { data.put("post",TimelineCodec.encode(Timeline(listOf(it)))) }
            m.draft?.target?.let { data.put("target",JSONObject().put("id",it.id).put("uid",it.uid)
                .put("name",it.name).put("text",it.text.take(1500))) }
            if(future>0) check(commitDraft(m.key,data))
            else file.edit { putString(key(m.key),data.toString()) }
            release(previous)
            true
        } catch(_:Exception) {
            release(m.photos.filterNot(::isCopy).toSet()-previous)
            m.error="无法保留这张图片的读取权限，请移除图片后再保存草稿"
            false
        }
    }
    fun restore(m:PublishModel) {
        val raw=file.getString(key(m.key),null) ?: return
        runCatching {
            val data=JSONObject(raw)
            require(m.editing==data.optBoolean("editing"))
            m.audience=Audience.valueOf(data.getString("audience"))
            m.dual=data.optBoolean("dual")
            m.text=data.getString("text")
            m.cursor=m.text.length
            m.restored=true
            m.addImages(images(data))
            if(data.has("video")) m.attachVideo(data.getString("video").toUri().also { require(isCopy(it)) })
        }.onFailure { m.error="读取草稿失败" }
    }
    internal fun details(name:String)=file.getString(key(name),null)?.let { JSONObject(it) }
    internal fun changeSchedule(name:String,expected:Long,next:Long):Boolean {
        val record=details(name) ?: return false
        if(record.optLong("schedule")!=expected) return false
        return commitDraft(name,record.put("schedule",next))
    }
    fun clear(name:String?=null) {
        val before=allImages()
        val keys=if(name==null) file.all.keys.filter { it.startsWith("$uid:") } else listOf(key(name))
        file.edit { keys.forEach { remove(it) } }
        release(before)
    }
}
