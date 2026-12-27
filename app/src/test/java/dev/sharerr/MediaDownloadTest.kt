package dev.sharerr

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class MediaDownloadTest {
    @Test fun upgradeDefaultsAndIndependentFolders() {
        val old=Preferences.read("""{"choices":{"feedQuality":"原图"}}""")
        assertTrue(SaveKind.IMAGE.target(old).unique)
        assertTrue(SaveKind.VIDEO.target(old).unique)
        val changed=old.with(SaveKind.IMAGE.pathKey,"content://folder/photos")
            .with(Option.UNIQUE_IMAGES,false)
        val p=Preferences.read(changed.asJson())
        assertEquals("content://folder/photos",SaveKind.IMAGE.target(p).tree)
        assertFalse(SaveKind.IMAGE.target(p).unique)
        assertEquals(SaveTarget(SaveKind.VIDEO),SaveKind.VIDEO.target(p))
    }

    @Test fun resizingAndCancellationReleasePermits()=runBlocking<Unit> {
        withTimeout(3000) {
            val slots=DownloadSlots(1)
            val first=launch(start=CoroutineStart.UNDISPATCHED) { slots.run { awaitCancellation() } }
            val started=CompletableDeferred<Unit>()
            val second=launch(start=CoroutineStart.UNDISPATCHED) {
                slots.run { started.complete(Unit);awaitCancellation() }
            }
            assertFalse(started.isCompleted)
            slots.resize(2)
            started.await()
            slots.resize(1)
            first.cancelAndJoin()
            val last=async(start=CoroutineStart.UNDISPATCHED) { slots.run { 42 } }
            assertFalse(last.isCompleted)
            second.cancelAndJoin()
            assertEquals(42,last.await())
        }
    }
}
