package com.pixel.intelligentsearch

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.PersistableBundle
import android.util.Log
import com.pixel.intelligentsearch.core.backup.AutoBackup
import com.pixel.intelligentsearch.core.currency.CurrencyRateWork
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.widget.WidgetDoodles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The app's background jobs, each with a fixed id, run by Android's JobScheduler through [AppJobService]. The service
 * isn't direct-boot aware, so a job never runs before the user's first unlock after a restart, while scheduling one
 * then is fine. A force stop cancels them all; [StartupSync] arranges them again at the next start.
 *
 * Retired ids, never to be given out again: 1005 (the countdown widget's midnight redraw) and 1008 and 1009 (the
 * Discover widget's redraw and calendar watch). One still waiting from an older version runs once into nothing.
 */
enum class AppJob(val id: Int) {
    AUTO_BACKUP(1001) {
        override suspend fun run(context: Context, extras: PersistableBundle) = AutoBackup.runScheduled(context)
    },
    CURRENCY_DAILY(1002) {
        override suspend fun run(context: Context, extras: PersistableBundle) = CurrencyRateWork.run(context, attempt = 0)
    },
    CURRENCY_FIRST_FETCH(1003) {
        override suspend fun run(context: Context, extras: PersistableBundle) = CurrencyRateWork.run(context, attempt = 0)
    },
    CURRENCY_RETRY(1004) {
        override suspend fun run(context: Context, extras: PersistableBundle) =
            CurrencyRateWork.run(context, extras.getInt(CurrencyRateWork.ATTEMPT, 1))
    },
    DOODLE_CHANGE(1006) {
        override suspend fun run(context: Context, extras: PersistableBundle) = WidgetDoodles.changeNow(context)
    },
    PALETTE_CHANGE(1007) {
        override suspend fun run(context: Context, extras: PersistableBundle) = WidgetPaletteWatch.changed(context)
    },
    /** Settings' Wellbeing tab: its daily summary brought up to date about once a day. */
    WELLBEING_CATCH_UP(1010) {
        override suspend fun run(context: Context, extras: PersistableBundle) =
            com.pixel.intelligentsearch.core.wellbeing.WellbeingCatchUp.run(context)
    },
    /** Incremental on-device FTS5 document text indexing for user-granted files while idle. */
    FILE_CONTENT_INDEX(1011) {
        override suspend fun run(context: Context, extras: PersistableBundle) {
            context.appEntryPoint.fileContentIndex().runScheduledIndex(context)
        }
    },
    /** One-off document backlog pass, rescheduled by itself only while it keeps making progress. */
    FILE_CONTENT_CATCH_UP(1012) {
        override suspend fun run(context: Context, extras: PersistableBundle) {
            context.appEntryPoint.fileContentIndex().runCatchUpDocs(context)
        }
    },
    /** One-off image text backlog pass while charging, rescheduled by itself only while it keeps making progress. */
    FILE_OCR_CATCH_UP(1013) {
        override suspend fun run(context: Context, extras: PersistableBundle) {
            context.appEntryPoint.fileContentIndex().runCatchUpOcr(context)
        }
    };

    abstract suspend fun run(context: Context, extras: PersistableBundle)

    /** Whether this job is waiting to run. */
    fun isPending(context: Context): Boolean = AppJobs.ours(context, context.jobScheduler()?.getPendingJob(id))

    /**
     * Schedules this job, replacing one already waiting (a running one is stopped), or with [keepExisting] leaving a
     * waiting one as it is, as long as it was scheduled with the same [revision]: raising a job's revision replaces a
     * waiting one set up by an older version. [setUp] may set extras of its own; the revision is added to them. A job
     * that can't be scheduled is logged.
     */
    fun schedule(
        context: Context,
        keepExisting: Boolean = false,
        revision: Int = 0,
        setUp: JobInfo.Builder.() -> Unit
    ) {
        runCatching {
            val scheduler = context.jobScheduler() ?: return
            if (keepExisting) {
                val pending = scheduler.getPendingJob(id)
                if (pending != null && AppJobs.ours(context, pending) && pending.extras.getInt(AppJobs.KEY_JOB_REVISION, 0) == revision) return
            }
            val builder = JobInfo.Builder(id, ComponentName(context, AppJobService::class.java)).apply(setUp)
            // The builder has no getter for extras: they are read back from a first build, then kept with the revision.
            val extras = PersistableBundle(builder.build().extras).apply { putInt(AppJobs.KEY_JOB_REVISION, revision) }
            scheduler.schedule(builder.setExtras(extras).build())
        }.onFailure { Log.w(AppJobs.TAG, "Couldn't schedule $name", it) }
    }

    fun cancel(context: Context) {
        runCatching { context.jobScheduler()?.cancel(id) }.onFailure { Log.w(AppJobs.TAG, "Couldn't cancel $name", it) }
    }

    companion object {
        fun byId(id: Int): AppJob? = entries.firstOrNull { it.id == id }
    }
}

internal object AppJobs {
    const val TAG = "AppJobs"

    /** The extra holding the revision a job was scheduled with, see [AppJob.schedule]. */
    const val KEY_JOB_REVISION = "app_job_revision"

    fun ours(context: Context, job: JobInfo?): Boolean =
        job?.service == ComponentName(context, AppJobService::class.java)

    /**
     * Removes what WorkManager, which versions before 2026-11-07 ran these jobs with, left behind: its jobs, which
     * name a service the app no longer has, and its database.
     */
    fun removeWorkManagerLeftovers(context: Context) {
        runCatching {
            val scheduler = context.jobScheduler() ?: return@runCatching
            for (job in scheduler.allPendingJobs) if (!ours(context, job)) scheduler.cancel(job.id)
        }.onFailure { Log.w(TAG, "Couldn't cancel WorkManager's jobs", it) }
        for (database in listOf(File(context.noBackupFilesDir, WORK_DATABASE), context.getDatabasePath(WORK_DATABASE))) {
            if (database.exists()) runCatching { SQLiteDatabase.deleteDatabase(database) }
        }
    }

    private const val WORK_DATABASE = "androidx.work.workdb"
}

private fun Context.jobScheduler(): JobScheduler? = getSystemService(JobScheduler::class.java)

/** Runs [AppJob]s, each on its own coroutine; one Android stops is cancelled and left for Android to run again. */
class AppJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val job = AppJob.byId(params.jobId) ?: return false
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                job.run(applicationContext, params.extras)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(AppJobs.TAG, "${job.name} failed", e)
            } finally {
                if (running.remove(params.jobId, coroutineContext[Job])) jobFinished(params, false)
            }
        }
        running.put(params.jobId, work)?.cancel()
        work.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        // Clear active map before cancelling scope so cancelled jobs don't invoke jobFinished() on a destroyed service.
        running.clear()
        scope.cancel()
        super.onDestroy()
    }
}
