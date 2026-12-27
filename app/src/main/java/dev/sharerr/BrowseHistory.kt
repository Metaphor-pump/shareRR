package dev.sharerr

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.*
import org.json.JSONObject

// One serialized queue orders writes, deletes and subsequent opens. Signed video
// URLs, credentials and messaging data never go into this database.
internal class BrowseHistory(context:Context,private val namespace:String) {
    private class Db(app:Context):SQLiteOpenHelper(app,"recent-reading.db",null,1) {
        override fun onCreate(db:SQLiteDatabase) {
            db.execSQL("""CREATE TABLE visits(
                owner TEXT NOT NULL, kind TEXT NOT NULL, item TEXT NOT NULL, stamp INTEGER NOT NULL,
                hits INTEGER NOT NULL, body TEXT NOT NULL, terms TEXT NOT NULL,
                PRIMARY KEY(owner,kind,item))""")
            db.execSQL("CREATE INDEX recent_visit ON visits(owner,kind,stamp DESC)")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int) {}
    }
    private val app=context.applicationContext
    private val db get()=synchronized(BrowseHistory::class.java) { shared ?: Db(app).also { shared=it } }
    private fun owner(uid:String)="$namespace:$uid"
    private fun record(uid:String,type:String,key:String,build:()->Pair<String,String>) {
        if(!uid.matches(digits) || !key.matches(digits)) return
        writer.launch {
            runCatching {
                val (body,label)=build()
                val args=arrayOf(owner(uid),type,key)
                val database=db.writableDatabase
                database.beginTransaction()
                try {
                    val count=database.rawQuery("SELECT hits FROM visits WHERE owner=? AND kind=? AND item=?",args)
                        .use { if(it.moveToFirst()) it.getInt(0) else 0 }
                    database.insertWithOnConflict("visits",null,ContentValues().apply {
                        put("owner",args[0]);put("item",key);put("kind",type)
                        put("stamp",System.currentTimeMillis());put("body",body);put("terms",label)
                        put("hits",count+1)
                    },SQLiteDatabase.CONFLICT_REPLACE)
                    database.execSQL("""DELETE FROM visits WHERE rowid IN
                        (SELECT rowid FROM visits WHERE owner=? AND kind=? ORDER BY stamp DESC LIMIT -1 OFFSET ?)""",
                        arrayOf<Any>(args[0],type,if(type=="post") 500 else 100))
                    database.setTransactionSuccessful()
                } finally { database.endTransaction() }
            }
        }
    }
    fun read(uid:String,p:Post) {
        if(p.authorId.isBlank() && p.html.isBlank()) return
        record(uid,"post",p.id) {
            TimelineCodec.encode(Timeline(listOf(p))) to listOfNotNull(p,p.repost).joinToString(" ") { it.author+" "+plain(it.html) }
        }
    }
    fun visit(uid:String,p:Person) {
        if(uid==p.uid) return
        record(uid,"user",p.uid) {
            JSONObject().put("id",p.uid).put("screen_name",p.name).put("profile_image_url",p.face)
                .put("description",p.bio).put("verified",p.verified.isNotEmpty()).toString() to p.name
        }
    }
    fun clear(uid:String,kind:String?=null,id:String?=null):Deferred<Int> = writer.async {
        val args=listOfNotNull(owner(uid),kind,id).toTypedArray()
        val where="owner=?"+(if(kind!=null) " AND kind=?" else "")+(if(id!=null) " AND item=?" else "")
        db.writableDatabase.delete("visits",where,args)
    }
    suspend fun results(uid:String,users:Boolean,query:String):List<SearchHit> = withContext(serial) {
        val sort=if(users) "hits DESC,stamp DESC" else "stamp DESC"
        db.readableDatabase.rawQuery("SELECT body FROM visits WHERE owner=? AND kind=? AND instr(lower(terms),lower(?))>0 ORDER BY "+sort,
            arrayOf(owner(uid),if(users) "user" else "post",query.trim())).use { cursor ->
            buildList {
                while(cursor.moveToNext()) {
                    val body=cursor.getString(0)
                    runCatching {
                        if(users) FoundUser.parse(JSONObject(body)) else FoundPost(TimelineCodec.decode(body).posts.first())
                    }.getOrNull()?.let { add(it) }
                }
            }
        }
    }
    companion object {
        private var shared:Db?=null
        private val serial=Dispatchers.IO.limitedParallelism(1)
        private val writer=CoroutineScope(SupervisorJob()+serial)
    }
}
