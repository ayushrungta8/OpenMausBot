package com.openmausbot.companion.push

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import com.openmausbot.companion.core.APIError
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class ReplySyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val running = mutableMapOf<JobParameters, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val pairing = params.extras.getString(PAIRING) ?: return false
        val thread = params.extras.getString(THREAD) ?: return false
        val queuedAt = params.extras.getLong(QUEUED_AT)
        if (System.currentTimeMillis() - queuedAt > MAX_AGE) return false
        val session = (application as PreviewPushApp).session
        running[params] = scope.launch {
            val retry = try {
                withTimeoutOrNull(20_000L) { session.syncNotifiedThread(pairing, thread) } == null
            } catch (status: APIError.Status) {
                status.code == 429 || status.code >= 500
            } catch (_: IOException) {
                true
            }
            running.remove(params)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val PAIRING = "pairing"
        private const val THREAD = "thread"
        private const val QUEUED_AT = "queuedAt"
        private const val MAX_AGE = 4 * 60 * 60 * 1_000L

        internal fun schedule(context: Context, pairing: String, thread: String) {
            val id = "$pairing/$thread".hashCode() and Int.MAX_VALUE
            val extras = PersistableBundle().apply {
                putString(PAIRING, pairing)
                putString(THREAD, thread)
                putLong(QUEUED_AT, System.currentTimeMillis())
            }
            val request = JobInfo.Builder(id, ComponentName(context, ReplySyncJob::class.java))
                .setExtras(extras)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            context.getSystemService(JobScheduler::class.java)?.schedule(request)
        }
    }
}
