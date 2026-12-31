package com.civicmaps.duress.session

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.civicmaps.duress.duress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/** Tells the server about each sign-off it has not heard of. True when none are left. */
suspend fun sendSignOffs(store: SessionStore, send: suspend (token: String) -> Boolean): Boolean {
    for (token in store.owed) if (send(token)) store.told(token)
    return store.owed.isEmpty()
}

/** Runs once there is a network. Android keeps it through a restart and tries again if it fails. */
class SignOffJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch { jobFinished(params, !sendSignOffs(duress.store, duress.api::signOff)) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.coroutineContext.cancelChildren()
        return true
    }

    companion object {
        private const val ID = 1

        fun schedule(context: Context) {
            val job = JobInfo.Builder(ID, ComponentName(context, SignOffJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
    }
}
