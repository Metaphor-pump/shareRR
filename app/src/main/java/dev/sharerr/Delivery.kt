package dev.sharerr

import androidx.core.net.toUri

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

internal fun plannedTime(stamp:Long)=SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(Date(stamp))

internal fun chooseTime(c:Context,model:PublishModel) {
    val date=Calendar.getInstance().apply {
        if(model.scheduled>0) timeInMillis=model.scheduled else add(Calendar.MINUTE,10)
    }
    DatePickerDialog(c,{_,year,month,day ->
        TimePickerDialog(c,{_,h,min ->
            date.set(year,month,day,h,min,0)
            date.set(Calendar.MILLISECOND,0)
            if(date.timeInMillis>System.currentTimeMillis()+30_000) {
                model.scheduled=date.timeInMillis
                model.destinations=listOf(model.account)
                model.error=null
            } else Toast.makeText(c,"请选择至少一分钟后的时间",Toast.LENGTH_SHORT).show()
        },date.get(Calendar.HOUR_OF_DAY),date.get(Calendar.MINUTE),true).show()
    },date.get(Calendar.YEAR),date.get(Calendar.MONTH),date.get(Calendar.DAY_OF_MONTH)).apply {
        datePicker.minDate=System.currentTimeMillis()
        show()
    }
}

// Each confirmed job owns a new immutable draft key. Edits never modify a queued post.
internal object Delivery {
    private const val START=1000000
    internal val running=mutableStateListOf<String>()
    internal var revision by mutableIntStateOf(0)
    fun queue(c:Context,store:PublishStore,m:PublishModel):Boolean {
        if(m.scheduled<=System.currentTimeMillis() || !m.ready || m.kind!=PublishKind.NEW || m.editing ||
            m.destinations!=listOf(m.account)) { m.error="请重新选择定时时间和当前账号";return false }
        val original=m.key
        val name="draft-NEW---"+UUID.randomUUID()
        m.key=name
        val saved=try { store.save(m,m.scheduled) } finally {m.key=original}
        if(!saved) return false
        val ok=runCatching {
            val scheduler=c.getSystemService(JobScheduler::class.java)
            val existing=scheduler.allPendingJobs.map { it.id }.toSet()
            val id=generateSequence { kotlin.random.Random.nextInt(START,Int.MAX_VALUE) }.first { it !in existing }
            val info=PersistableBundle().apply {
                putString("uid",m.account.uid)
                putString("draft",name)
                putLong("time",m.scheduled)
            }
            val job=JobInfo.Builder(id,ComponentName(c,PublishJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency((m.scheduled-System.currentTimeMillis()).coerceAtLeast(1))
                .setPersisted(true).setExtras(info).build()
            scheduler.schedule(job)==JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
        if(!ok) {
            store.changeSchedule(name,m.scheduled,0L)
            store.clear(name)
            m.error="系统未能安排定时任务，请重试"
            return false
        }
        store.clear(original)
        revision++
        return true
    }
    fun cancel(c:Context,store:PublishStore,row:SavedDraft) {
        if(row.key in running) return
        if(store.changeSchedule(row.key,row.scheduled,0L)) {
            val jobs=c.getSystemService(JobScheduler::class.java)
            jobs.allPendingJobs.filter { it.id>=START && it.extras.getString("draft")==row.key }
                .forEach {jobs.cancel(it.id)}
            revision++
        }
    }
    suspend fun execute(store:PublishStore,key:String,stamp:Long,api:DetailApi,user:Account,live:()->Boolean) {
        val record=store.details(key) ?: return
        if(record.optString("owner")!=user.profile || stamp<=0L || !live()) return
        val delay=System.currentTimeMillis()-stamp
        // Claim before any upload. On timeout, kill, or an ambiguous acknowledgement,
        // leave an unsent/unknown draft for manual review instead of replaying a write.
        if(!store.changeSchedule(key,stamp,-1L)) return
        running+=key
        revision++
        try {
            if(delay !in -1500L..86_400_000L) return
            val row=SavedDraft.parse(key,record)
            require(row.type==PublishKind.NEW && !row.editing)
            val files=record.getJSONArray("images")
            require(files.length()<=PublishKind.NEW.images)
            val ids=List(files.length()) { i ->
                currentCoroutineContext().ensureActive()
                check(live())
                api.upload(user,files.getString(i).toUri())
            }
            currentCoroutineContext().ensureActive()
            check(live() && store.details(key)?.optLong("schedule")==-1L)
            api.submit(user,publishRequest(null,null,row.text,ids,row.audience,false))
            store.clear(key)
        } finally {
            running-=key
            revision++
        }
    }
}

class PublishJob:JobService() {
    private val tasks=mutableMapOf<Int,Job>()
    override fun onStartJob(params:JobParameters):Boolean {
        val accounts=LocalStore(applicationContext)
        val uid=params.extras.getString("uid") ?: return false
        val key=params.extras.getString("draft") ?: return false
        val user=accounts.accounts().firstOrNull { it.uid==uid } ?: return false
        val stamp=params.extras.getLong("time")
        val store=PublishStore(applicationContext,accounts.namespace,uid)
        tasks[params.jobId]=CoroutineScope(Dispatchers.Main).launch {
            val client=WeiboWeb(applicationContext)
            try {
                Delivery.execute(store,key,stamp,client,user) { accounts.accounts().any {it.uid==uid && it.profile==user.profile} }
            } catch(cancel:CancellationException) { throw cancel }
              catch(_:Exception) { /* The draft remains visible with a review warning. */ }
            finally {
                client.close()
                tasks.remove(params.jobId)
                if(isActive) jobFinished(params,false)
            }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        tasks.remove(params.jobId)?.cancel()
        return false
    }
}

@Composable internal fun PublishAccounts(home:HomeModel,m:PublishModel,close:()->Unit) {
    val options=home.users.filterNot {it in m.delivered}
    var targets by remember {mutableStateOf(m.destinations.filter { it in options })}
    AlertDialog(onDismissRequest=close,title={Text("选择发布账号")},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("发送前会再次确认。定时发布仅使用当前账号。",fontSize=13.sp,color=Muted)
            options.forEach { target ->
                val on=target in targets
                Row(Modifier.fillMaxWidth().clickable { targets=if(on) targets-target else targets+target },
                    verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(on,null,Modifier.padding(12.dp))
                    Text(target.name+" · "+target.uid)
                }
            }
        }
    },confirmButton={TextButton(enabled=targets.isNotEmpty(),onClick={
        m.destinations=targets
        m.scheduled=0
        close()
    }) { Text("确定") }},dismissButton={TextButton(onClick=close){Text("取消")}})
}
