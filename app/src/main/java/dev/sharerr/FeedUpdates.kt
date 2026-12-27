package dev.sharerr

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

// Only count posts preceding the previous head. A re-ordered older post isn't an update.
internal fun Timeline.unseen(page:Page):List<Post> {
    val known=posts.mapTo(hashSetOf()) { it.id }
    val newest=posts.firstOrNull()?.time ?: 0L
    return page.posts.takeWhile { it.id!=posts.firstOrNull()?.id }
        .distinctBy { it.id }.filter { it.id !in known && (it.time==0L || it.time>=newest) }
}

internal fun scheduleFeedChecks(context:Context,enabled:Boolean) {
    val manager=WorkManager.getInstance(context)
    val key="timeline-check"
    if(!enabled) manager.cancelUniqueWork(key)
    else manager.enqueueUniquePeriodicWork(key,ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<FeedCheckWorker>(15,TimeUnit.MINUTES)
            .setInitialDelay(15,TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build())
}

// Never overwrite the user's saved reading position or the visible feed in the background.
class FeedCheckWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result {
        val store=LocalStore(applicationContext)
        val account=store.accounts().find { it.uid==store.active } ?: return Result.success()
        val group=store.group(account.uid)
        fun enabled()=PreferenceStore(applicationContext,store.namespace+"-reader").config[Option.FEED_UPDATES]
        if(!enabled()) return Result.success()
        val cached=store.snapshot(account.profile,group) ?: return Result.success()
        try {
            val page=withContext(Dispatchers.Main) {
                val client=WeiboWeb(applicationContext)
                try {
                    if(client.check(account.profile)==account.uid) client.feed(account,group,null) else null
                } finally { client.close() }
            } ?: return Result.success()
            currentCoroutineContext().ensureActive()
            if(enabled() && store.active==account.uid && account in store.accounts() && store.group(account.uid)==group)
                store.stage(account,group,cached,page)
        } catch(c:CancellationException) { throw c }
        catch(_:Exception) { /* Keep the previous snapshot until the next scheduled check. */ }
        return Result.success()
    }
}
