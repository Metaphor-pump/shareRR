package dev.sharerr

import androidx.core.net.toUri

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*

@Composable internal fun WhileReading(key: Any?, active: Boolean, interval: Long, immediate: Boolean=true, action: ()->Unit) {
    val lifecycle=(LocalContext.current as? LifecycleOwner)?.lifecycle ?: return
    val current by rememberUpdatedState(action)
    LaunchedEffect(key,active,lifecycle,interval,immediate) {
        if (active) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if(!immediate) delay(interval)
            while(isActive) {
                current()
                delay(interval)
            }
        }
    }
}

@Composable internal fun ObserveMessages(home: HomeModel) {
    val c=home.messages
    val prefs=home.settings.config
    val context=LocalContext.current.applicationContext
    // An offline opening defers the first unread poll until its normal interval.
    // The message API checks the account independently of the timeline session.
    val ready=(home.verified || (home.firstFeed.presented && home.issue==null)) &&
        c!=null && home.page==null && !home.managing
    WhileReading(c,ready && prefs[Option.UNREAD],60_000,immediate=home.verified) { c?.poll() }
    if(home.live) LaunchedEffect(home.user,prefs[Option.FEED_UPDATES]) {
        scheduleFeedChecks(context,home.user!=null && prefs[Option.FEED_UPDATES])
    }
    if (home.live) LaunchedEffect(c,prefs) {
        MessageAlerts.schedule(context,c!=null && prefs[Option.UNREAD] && prefs[Option.SYSTEM_ALERTS],prefs)
        if (c!=null) MessageAlerts.show(context,c.account,prefs,c.unread)
    }
}

internal fun Preferences.systemType(type:Option)=choice("notify-"+type.name,this[type].toString())=="true"

// Preserve the previous per-type notification setting when first changing just the badge.
internal fun Preferences.withBadge(type:Option,on:Boolean)=
    with("notify-"+type.name,systemType(type).toString()).with(type,on)

internal fun Unread.forNotification(p:Preferences)=filtered(p.copy(flags=p.flags+
    listOf(Option.MENTIONS,Option.COMMENTS,Option.LIKES,Option.DIRECT,Option.FOLLOW_ALERTS)
        .associateWith { p.systemType(it) }))

internal object MessageAlerts {
    const val OPEN="dev.sharerr.OPEN_MESSAGES"
    private const val CHANNEL="messages"
    private const val ID=9205
    fun allowed(c: Context,prefs:Preferences=Preferences()): Boolean {
        if (Build.VERSION.SDK_INT>=33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return false
        val service=c.getSystemService(NotificationManager::class.java)
        return service.areNotificationsEnabled() && service.getNotificationChannel(channel(prefs))?.importance!=NotificationManager.IMPORTANCE_NONE
    }
    fun schedule(c: Context, enabled: Boolean,prefs:Preferences=Preferences()) {
        val jobs=c.getSystemService(JobScheduler::class.java)
        if (!enabled || !allowed(c,prefs)) {
            jobs.cancel(ID)
            cancel(c)
        } else if(jobs.getPendingJob(ID)?.intervalMillis!=prefs.interval()) {
            jobs.schedule(JobInfo.Builder(ID,ComponentName(c,UnreadJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(prefs.interval()).build())
        }
    }
    fun cancel(c: Context) {
        c.getSystemService(NotificationManager::class.java).apply { cancel(ID);cancel(ID+1) }
        c.getSharedPreferences("alerts",Context.MODE_PRIVATE).edit { remove("last") }
    }
    private fun channel(p:Preferences)=when {
        p[Option.SILENT_MESSAGES] -> "messages_quiet"
        p[Option.VIBRATE] -> "messages_vibrate"
        else -> CHANNEL
    }
    private fun channel(c:Context,p:Preferences):String {
        val silent=p[Option.SILENT_MESSAGES]
        val key=channel(p)
        val channel=NotificationChannel(key,if(silent)"静音消息" else if(p[Option.VIBRATE]) "未读消息（振动）" else "未读消息",
            if(silent) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT)
        channel.enableVibration(!silent && p[Option.VIBRATE])
        if(silent) channel.setSound(null,null)
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return key
    }
    fun special(c:Context,user:Account,p:Preferences,posts:List<Post>,authors:Set<String>) {
        if(authors.isEmpty() || !p[Option.SPECIAL_ALERTS] || !p[Option.UNREAD] ||
           !p[Option.SYSTEM_ALERTS] || !allowed(c,p)) return
        val key="watch-"+user.profile
        val file=c.getSharedPreferences("alerts",Context.MODE_PRIVATE)
        val time=file.getLong(key,0)
        val now=System.currentTimeMillis()
        val matches=posts.filter { it.authorId in authors && it.time in (time+1)..now }
        if(time==0L || matches.isEmpty()) { if(time==0L) file.edit {putLong(key,now)};return }
        if(!p.quiet()) {
            val post=matches.maxBy { it.time }
            val open=Intent(c,MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                .setData((HOME+"detail/"+post.id).toUri())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val action=PendingIntent.getActivity(c,ID+1,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notice=Notification.Builder(c,channel(c,p)).setSmallIcon(R.drawable.ic_unread)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentTitle("特别关注")
                .setContentText("有 ${matches.size} 条新微博").setContentIntent(action).setAutoCancel(true).build()
            try { c.getSystemService(NotificationManager::class.java).notify(ID+1,notice) }
            catch(_:SecurityException) { return }
        }
        file.edit { putLong(key,matches.maxOf { it.time }) }
    }
    fun show(c: Context, user: Account, settings: Preferences, counts: Unread) {
        val unread=counts.forNotification(settings)
        if (!settings[Option.SYSTEM_ALERTS] || !allowed(c,settings)) return
        if (unread.total==0) {
            c.getSystemService(NotificationManager::class.java).cancel(ID)
            c.getSharedPreferences("alerts",Context.MODE_PRIVATE).edit {remove("last")}
            return
        }
        if(settings.quiet()) return
        val flags=c.getSharedPreferences("alerts",Context.MODE_PRIVATE)
        val state=user.profile+(if(unread.includeFollows) unread.follows.toString() else "")+"-"+InboxKind.entries.joinToString(",") { unread[it].toString() }
        if (flags.getString("last",null)==state) return
        val manager=c.getSystemService(NotificationManager::class.java)
        val channelId=channel(c,settings)
        val intent=Intent(c,MainActivity::class.java).setAction(OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open=PendingIntent.getActivity(c,ID,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alert=Notification.Builder(c,channelId).setSmallIcon(R.drawable.ic_unread)
            .setContentTitle("ShareRR").setContentText("有 ${unread.total} 条未读消息")
            .setContentIntent(open).setAutoCancel(true).setNumber(unread.total)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).build()
        try {
            manager.notify(ID,alert)
            flags.edit { putString("last",state) }
        } catch (_: SecurityException) { /* Permission may have changed while the count was loading. */ }
    }
}

// JobService runs on the main thread, as required by the account's WebView.
// Only counts are requested. Android may defer periodic work in power saving modes.
class UnreadJob: JobService() {
    private var task: Job?=null
    override fun onStartJob(params: JobParameters): Boolean {
        val store=LocalStore(this)
        val account=store.accounts().find { it.uid==store.active } ?: return false
        fun config()=PreferenceStore(this,store.namespace+"-reader").config
        val p=config()
        if(!p[Option.UNREAD] || !p[Option.SYSTEM_ALERTS] || !MessageAlerts.allowed(this,p) || p.quiet()) return false
        task=CoroutineScope(Dispatchers.Main).launch {
            val client=WeiboWeb(applicationContext)
            try {
                val counts=client.unread(account)
                ensureActive()
                if(store.active==account.uid && account in store.accounts())
                    MessageAlerts.show(applicationContext,account,config(),counts.after(
                        ConversationSettings(applicationContext,store.namespace,account.uid).offsets(counts)))
                if(p[Option.SPECIAL_ALERTS] && store.active==account.uid) {
                    val authors=ReadingFlags(applicationContext,store.namespace).apply { select(account.uid) }.special
                    if(authors.isNotEmpty() && client.check(account.profile)==account.uid) {
                        val feed=client.feed(account,Group.ALL,null)
                        if(store.active==account.uid && account in store.accounts())
                            MessageAlerts.special(applicationContext,account,config(),feed.posts,authors)
                    }
                }
            } catch(c: CancellationException) { throw c }
            catch (_: Exception) { /* Next scheduled check can recover without retrying a login. */ }
            finally {
                client.close()
                if(isActive) jobFinished(params,false)
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return false
    }
}
