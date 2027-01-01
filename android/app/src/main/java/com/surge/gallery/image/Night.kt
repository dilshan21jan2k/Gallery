package com.surge.gallery.image

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.surge.gallery.App

/** Looks at the rest of the photos while the phone is charging and nobody needs it. */
class Night : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        val m = (application as App).model
        // nothing to look at without the permission, or with only some photos chosen
        if (checkSelfPermission(if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        now = this; job = p
        m.people.night = true
        // the photos are read first when Gallery wasn't open
        m.start()
        if (m.lib != null) m.learn()
        return true
    }

    /** The phone wants its time back; it asks again later. */
    override fun onStopJob(p: JobParameters): Boolean { (application as App).model.people.night = false; now = null; return true }

    companion object {
        private const val ID = 7
        @Volatile private var now: Night? = null
        private var job: JobParameters? = null
        private fun jobs(ctx: Context) = ctx.getSystemService(JobScheduler::class.java)

        /** There is something to do. */
        fun plan(ctx: Context) { runCatching { jobs(ctx).run { if (getPendingJob(ID) == null) schedule(JobInfo.Builder(ID, ComponentName(ctx, Night::class.java)).setRequiresCharging(true).setRequiresDeviceIdle(true).build()) } } }
        /** Everything is looked at. */
        fun done(ctx: Context) { runCatching { val n = now; now = null; if (n != null) { (n.application as App).model.people.night = false; n.jobFinished(job, false) } else jobs(ctx).cancel(ID) } }
    }
}
