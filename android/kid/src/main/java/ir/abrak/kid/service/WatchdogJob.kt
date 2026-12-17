package ir.abrak.kid.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Brings GuardService back if the system killed it and nothing restarted it.
 * Some TVs (Sony "quick start" standby) kill background apps and wake up
 * without a BOOT_COMPLETED, which left ابرک closed for days: nothing counted
 * and کودک‌بان showed the TV offline. Runs about every 15 minutes, survives
 * reboots, and costs nothing when the service is already running.
 */
class WatchdogJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        runCatching { GuardService.start(this) }.onFailure { Log.w("Watchdog", "restart: ${it.message}") }
        if (params?.jobId == TV_ID) scheduleTv(this, force = true)
        return false
    }

    override fun onStopJob(params: JobParameters?) = true

    companion object {
        private const val ID = 4107
        private const val TV_ID = 4108

        fun schedule(c: Context) {
            if (ir.abrak.kid.KidApp.get(c).isTv) scheduleTv(c, force = false)
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(ID) != null) return
            runCatching {
                js.schedule(
                    JobInfo.Builder(ID, ComponentName(c, WatchdogJob::class.java))
                        .setPeriodic(15 * 60_000L)
                        .setPersisted(true)
                        .build(),
                )
            }.onFailure { Log.w("Watchdog", "schedule: ${it.message}") }
        }

        /**
         * A TV also gets a short chain: a one-off job about every 1-2 minutes
         * that schedules the next. Being persisted and overdue, it runs right
         * after a restart too, even where the TV doesn't deliver BOOT_COMPLETED
         * to ابرک (a restart used to leave the TV without any limits until
         * someone opened ابرک by hand).
         */
        fun scheduleTv(c: Context, force: Boolean) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (!force && js.getPendingJob(TV_ID) != null) return
            runCatching {
                js.schedule(
                    JobInfo.Builder(TV_ID, ComponentName(c, WatchdogJob::class.java))
                        .setMinimumLatency(60_000L)
                        .setOverrideDeadline(120_000L)
                        .setPersisted(true)
                        .build(),
                )
            }.onFailure { Log.w("Watchdog", "schedule tv: ${it.message}") }
        }
    }
}
