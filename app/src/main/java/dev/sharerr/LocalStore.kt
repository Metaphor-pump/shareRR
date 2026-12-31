package dev.sharerr

import android.content.Context
import androidx.core.content.edit
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class LocalStore(context: Context, val namespace: String = "accounts") {
    private val prefs = context.getSharedPreferences(namespace, Context.MODE_PRIVATE)
    private val root = context.noBackupFilesDir
    var active: String
        get() = prefs.getString("active", "").orEmpty()
        set(id) { prefs.edit { putString("active",id) } }

    fun accounts(): List<Account> = runCatching {
        val arr = JSONArray(prefs.getString("accounts","[]"))
        (0 until arr.length()).map {
            val a = arr.getJSONObject(it)
            Account(a.getString("uid"),a.getString("name"),a.value("avatar"),a.getString("profile"))
        }
    }.getOrDefault(emptyList())

    fun saveAccounts(users: List<Account>, selected: String) {
        val records = JSONArray()
        users.forEach { a ->
            records.put(JSONObject().put("uid",a.uid).put("name",a.name)
                .put("avatar",a.avatar).put("profile",a.profile))
        }
        prefs.edit { putString("accounts",records.toString()); putString("active",selected) }
    }

    fun groups(uid: String): List<Group> = runCatching {
        Group.parse(JSONArray(prefs.getString("groups_$uid","[]")))
    }.getOrDefault(emptyList())
    fun groups(uid: String, groups: List<Group>) {
        val items = JSONArray()
        groups.forEach { items.put(JSONObject().put("gid",it.gid).put("name",it.title)
            .put("member_count",it.memberCount).put("visible",if(it.locked) -1 else 0)) }
        prefs.edit { putString("groups_$uid",items.toString()) }
    }
    internal fun localGroups(uid:String):List<Group> = runCatching {
        val array=JSONArray(prefs.getString("localGroups_$uid","[]"))
        List(array.length()) { i ->
            val row=array.getJSONObject(i)
            val names=row.getJSONObject("members")
            Group.local(row.getString("id"),row.getString("title"),
                names.keys().asSequence().filter {it.matches(digits)}.associateWith { names.value(it) })
        }
    }.getOrDefault(emptyList())
    internal fun saveGroup(uid:String,group:Group,remove:Boolean=false) {
        require(group.local)
        val groups=localGroups(uid).toMutableList()
        val pos=groups.indexOfFirst {it.name==group.name}
        when {
            remove -> groups.removeAll {it.name==group.name}
            pos<0 -> groups.add(group)
            else -> groups[pos]=group
        }
        val arr=JSONArray(groups.map { g -> JSONObject().put("id",g.name).put("title",g.title).put("members",JSONObject(g.members!!)) })
        prefs.edit {
            putString("localGroups_$uid",arr.toString())
            if(remove) {
                remove("pos_${uid}_${group.name}")
                remove("pos_${uid}_${group.name}_offset")
            }
        }
    }
    fun arranged(uid:String,server:List<Group> = groups(uid)):List<Group> {
        val names=runCatching { JSONObject(prefs.getString("names_$uid","{}").orEmpty()) }.getOrDefault(JSONObject())
        val order=prefs.getString("order_$uid","").orEmpty().split(',')
        return (server+localGroups(uid)).mapNotNull { g ->
            val label=names.optString(g.name,g.title)
            if(label.isBlank()) null else g.withTitle(label)
        }.sortedBy { order.indexOf(it.name).takeIf { n -> n>=0 } ?: Int.MAX_VALUE }
    }
    fun order(uid:String,list:List<Group>) {
        prefs.edit { putString("order_$uid",list.joinToString(",") { it.name }) }
    }
    fun alias(uid:String,g:Group,title:String) {
        val names=JSONObject(prefs.getString("names_$uid","{}").orEmpty())
        prefs.edit { putString("names_$uid",names.put(g.name,title).toString()) }
    }
    fun resetGroups(uid:String) { prefs.edit { remove("names_$uid");remove("order_$uid") } }
    internal fun menu(uid:String)=GroupMenuPrefs(prefs.getBoolean("grid_$uid",true),
        prefs.getStringSet("hiddenDefaults_$uid",emptySet()).orEmpty().toSet())
    internal fun menu(uid:String,menu:GroupMenuPrefs) {
        prefs.edit {
            putBoolean("grid_$uid",menu.grid)
            putStringSet("hiddenDefaults_$uid",menu.hidden)
        }
    }
    fun group(uid: String) = (Group.entries + arranged(uid)).firstOrNull { it.name == prefs.getString("group_$uid","") } ?: Group.ALL
    fun group(uid: String, group: Group) { prefs.edit { putString("group_$uid",group.name) } }
    fun anchor(uid: String, group: Group): Anchor {
        val key = "pos_${uid}_${group.name}"
        return Anchor(prefs.getString(key,"").orEmpty(),prefs.getInt(key+"_offset",0))
    }
    fun anchor(uid: String, group: Group, value: Anchor) {
        val key = "pos_${uid}_${group.name}"
        prefs.edit { putString(key,value.id); putInt(key+"_offset",value.offset) }
    }

    private fun file(profile: String, group: Group) =
        AtomicFile(File(root, "home-$profile" + (group.gid?.let { "-$it" } ?: "") + ".json"))
    @Synchronized fun save(profile: String, value: Timeline, group: Group = Group.ALL) {
        val target = file(profile, group)
        val data = TimelineCodec.encode(value)
        val output = target.startWrite()
        try {
            output.write(data.toByteArray())
            target.finishWrite(output)
        } catch (e: Exception) {
            target.failWrite(output)
            throw e
        }
    }
    // A decoded empty group is a cache hit. Only missing or unreadable data needs a fetch.
    @Synchronized internal fun snapshot(profile: String, group: Group): Timeline? = runCatching {
        TimelineCodec.decode(file(profile, group).readFully().decodeToString())
    }.getOrNull()
    fun load(profile: String, group: Group = Group.ALL): Timeline = snapshot(profile,group) ?: Timeline()

    private fun stagedFile(profile:String)=AtomicFile(File(root,"home-$profile.pending"))
    internal fun stage(account:Account,group:Group,base:Timeline,page:Page) {
        val bytes=JSONObject().put("group",group.name).put("head",base.posts.firstOrNull()?.id.orEmpty())
            .put("at",System.currentTimeMillis()).put("page",TimelineCodec.encode(Timeline(page.posts,page.next)))
            .toString().toByteArray()
        val target=stagedFile(account.profile)
        val out=target.startWrite()
        try { out.write(bytes);target.finishWrite(out) }
        catch(e:Exception) { target.failWrite(out);throw e }
    }
    internal fun staged(account:Account,group:Group,base:Timeline):Page?=runCatching {
        val json=JSONObject(stagedFile(account.profile).readFully().decodeToString())
        if(json.value("group")!=group.name || json.value("head")!=base.posts.firstOrNull()?.id.orEmpty() ||
            System.currentTimeMillis()-json.getLong("at") !in 0..3600000L) return null
        TimelineCodec.decode(json.getString("page")).let { Page(it.posts,it.next) }
    }.getOrNull()
    private fun homeFiles(profile: String) = root.listFiles().orEmpty().filter {
        it.name.startsWith("home-$profile.") || it.name.startsWith("home-$profile-")
    }
    @Synchronized fun removePost(account:Account,id:String) {
        (listOf(Group.ALL)+groups(account.uid)).forEach { selected ->
            val old=load(account.profile,selected)
            if(old.posts.any { it.id==id })
                save(account.profile,old.copy(posts=old.posts.filterNot { it.id==id }),selected)
        }
    }
    @Synchronized fun bytes(profile: String) = homeFiles(profile).sumOf { it.length() }
    @Synchronized fun clearCache(profile: String) { homeFiles(profile).forEach { it.delete() } }

    @Synchronized fun discard(a: Account) {
        clearCache(a.profile)
        prefs.edit {
            remove("grid_${a.uid}")
            remove("hiddenDefaults_${a.uid}")
            remove("names_${a.uid}")
            remove("order_${a.uid}")
            remove("group_${a.uid}")
            remove("groups_${a.uid}")
            remove("localGroups_${a.uid}")
            prefs.all.keys.filter { it.startsWith("pos_${a.uid}_") }.forEach { remove(it) }
        }
    }
}

// Save only the render model. Do not persist raw server responses or session details.
object TimelineCodec {
    private fun Post.record(): JSONObject = JSONObject().put("id",id).put("authorId",authorId)
        .put("author",author).put("avatar",avatar).put("verified",verified).put("mutual",mutual)
        .put("time",time).put("source",source).put("html",html).put("pics",JSONArray(pics))
        .put("video",video).put("repost",repost?.record()).put("shares",shares)
        .put("comments",comments).put("likes",likes)
        .put("fullPics",JSONArray(fullPics)).put("longText",longText).put("liked",liked).put("favorited",favorited).put("region",region)
        .put("canEdit",canEdit).put("editable",editableText).put("pictureIds",JSONArray(pictureIds)).put("feature",feature?.json()).put("audience",visibleCode)
        .put("identity",identity.json()).put("place",place?.json())
        .put("media",JSONArray(media.map { it.snapshot() }))

    private fun JSONObject.restore(): Post {
        val pics = getJSONArray("pics")
        val full = optJSONArray("fullPics") ?: pics
        val feature=optJSONObject("feature")
        val legacy=feature?.takeIf { it.value("type")=="网页" }?.pagePlace()
        return Post(getString("id"),value("authorId"),value("author"),safeImage(value("avatar")),
            optBoolean("verified"),optBoolean("mutual"),optLong("time"),value("source"),value("html"),
            (0 until pics.length()).map { safeImage(pics.getString(it)) }, optBoolean("video"),
            optJSONObject("repost")?.restore(),optInt("shares"),optInt("comments"),optInt("likes"),
            (0 until pics.length()).map { safeImage(full.optString(it)).ifBlank { safeImage(pics.getString(it)) } },
            optBoolean("longText"),optBoolean("liked"),value("region"),optJSONArray("media")?.restoreMedia().orEmpty(),flag("favorited"),
            flag("canEdit"),value("editable"),optJSONArray("pictureIds")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty(),if(legacy==null) feature?.feature() else null,optInt("audience",-1),
            Identity.restore(optJSONObject("identity"),flag("verified")),optJSONObject("place")?.pagePlace() ?: legacy)
    }

    fun encode(value: Timeline): String {
        val pages = JSONArray()
        val posts = value.posts.take(2000)
        posts.chunked(200).forEach { chunk -> pages.put(JSONArray(chunk.map { it.record() })) }
        val truncated = value.posts.size > posts.size
        return JSONObject().put("pages",pages)
            .put("next", if (truncated) posts.last().id else value.next)
            .put("end",!truncated && value.end).toString()
    }
    fun decode(data: String): Timeline {
        val json = JSONObject(data)
        val pages = json.getJSONArray("pages")
        val posts = buildList {
            for (i in 0 until pages.length()) {
                val page = pages.getJSONArray(i)
                for (j in 0 until page.length()) add(page.getJSONObject(j).restore())
            }
        }
        return Timeline(posts,json.value("next").ifBlank { null },json.optBoolean("end"))
    }
}
