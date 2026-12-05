package com.carcam.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Finishes every video that was cut off, however it happened: the app killed or updated, a crash,
 * the battery running out. It runs when the app starts, after an update or a restart of the phone,
 * and, should the app die while recording, from a job the phone keeps for it.
 */
object Leftovers {
    /** Videos this run of the app is writing or closing. They look cut off and must be left alone. */
    val writing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private const val JOB = 7
    private const val SOON_MS = 60_000L

    /** Blocks; call off the main thread. */
    @Synchronized
    fun finishAll(context: Context) {
        RecordingFiles.unfinished(context).forEach { (uri, name) -> if (name !in writing) finish(context, uri, name) }
    }

    @Synchronized
    fun finish(context: Context, uri: android.net.Uri, name: String) {
        // Counted before starting, so that a video which brings the app down is not tried for ever.
        RecordingFiles.noteTry(context, name)
        if (!Finisher.finish(context, uri, name)) RecordingFiles.giveUpFinishing(context, name)
    }

    /**
     * To be called every little while during a recording: the job is put off each time, so it
     * only ever runs if the calls stop.
     */
    fun watch(context: Context) {
        val job = JobInfo.Builder(JOB, ComponentName(context, RepairJob::class.java))
            .setMinimumLatency(SOON_MS)
            .setOverrideDeadline(2 * SOON_MS)
            .build()
        runCatching { context.getSystemService(JobScheduler::class.java).schedule(job) }
    }
}

class RepairJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "repair") {
            runCatching { Leftovers.finishAll(applicationContext) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

/** The phone has restarted, or the app has just been updated. */
class RepairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        thread(name = "repair") {
            runCatching { Leftovers.finishAll(context.applicationContext) }
            pending.finish()
        }
    }
}
