package com.civicmaps.duress.session

import android.app.job.JobInfo
import android.app.job.JobScheduler
import com.civicmaps.duress.DuressApp
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SignOffJobTest {
    private val app = RuntimeEnvironment.getApplication() as DuressApp
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val store = SessionStore(File(app.filesDir, "test")) { key }

    @Test
    fun `a sign-off leaves a job that waits for a network and survives a restart`() {
        app.store.save(Session("t", "SMITH", "4821", "Example Council", "EXAMPLE"))
        app.signOff()
        val job = app.getSystemService(JobScheduler::class.java).allPendingJobs.single()
        assertEquals(JobInfo.NETWORK_TYPE_ANY, job.networkType)
        assertTrue(job.isPersisted)
    }

    @Test
    fun `each sign-off is sent until the server knows it`() = runBlocking {
        for (token in listOf("one", "two")) {
            store.save(Session(token, "SMITH", "4821", "Example Council", "EXAMPLE"))
            store.signOff()
        }
        assertFalse(sendSignOffs(store) { it == "two" })
        assertEquals(listOf("one"), store.owed)
        assertTrue(sendSignOffs(store) { true })
        assertTrue(sendSignOffs(store) { error("nothing is left to send") })
    }
}
