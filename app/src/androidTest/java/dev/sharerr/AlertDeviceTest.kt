package dev.sharerr

import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class AlertDeviceTest {
    @Test fun emulatorOnlyOptInAndPrivateCount() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(android.os.Build.MODEL.contains("sdk_gphone") && MessageAlerts.allowed(c))
        assumeTrue(LocalStore(c).accounts().isEmpty())
        val manager=c.getSystemService(NotificationManager::class.java)
        val jobs=c.getSystemService(JobScheduler::class.java)
        val fake=Account("71","隔离测试账号","","rr_test")
        val prefs=Preferences().with(Option.SYSTEM_ALERTS,true).with(Option.LIKES,false)
        val input=Unread(mapOf(InboxKind.MENTION to 2,InboxKind.LIKES to 5))
        try {
            MessageAlerts.schedule(c,true)
            val job=jobs.allPendingJobs.single { it.service.className==UnreadJob::class.java.name }
            assertTrue(job.isPeriodic)
            assertEquals(900000L,job.intervalMillis)
            MessageAlerts.show(c,fake,prefs,input)
            Thread.sleep(650)
            val record=manager.activeNotifications.single { it.notification.channelId=="messages" }
            assertEquals("有 2 条未读消息",record.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertEquals(Notification.VISIBILITY_PRIVATE,record.notification.visibility)
            MessageAlerts.show(c,fake,prefs,input)
            Thread.sleep(400)
            assertEquals(record.postTime,manager.activeNotifications.single { it.notification.channelId=="messages" }.postTime)
        } finally { MessageAlerts.schedule(c,false) }
        Thread.sleep(300)
        assertTrue(jobs.allPendingJobs.none { it.service.className==UnreadJob::class.java.name })
        assertTrue(manager.activeNotifications.none { it.notification.channelId=="messages" })
    }
}
