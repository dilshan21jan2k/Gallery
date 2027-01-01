package com.surge.gallery.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.surge.gallery.App
import com.surge.gallery.BuildConfig
import com.surge.gallery.R
import java.io.File

/** Gives a new version of Gallery to Android's installer. That needs no further question, as Gallery only updates itself; whenever Android thinks better of it, it asks the user in a window of its own. */
internal object Installer {
    fun allowed(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    /** Android's page with the switch for it. */
    fun permission(ctx: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", ctx.packageName, null))

    fun start(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        // left over from a try that came to nothing
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName) // anything else is refused
        params.setSize(apk.length())
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("Gallery.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out, 256 * 1024) }; s.fsync(out) }
                // Android fills in how it went, so it must be able to change this one
                val answer = Intent(ctx, Installed::class.java).setPackage(ctx.packageName)
                s.commit(PendingIntent.getBroadcast(ctx, id, answer, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

/** What Android says about the update. Only the installer's answer reaches it. After a success Gallery is a new one already. */
class Installed : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val updates = (ctx.applicationContext as App).model.updates
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)?.let(updates::ask) ?: updates.failed(false)
            return
        }
        Log.w("Updates", "not installed ($status): ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        updates.failed(status == PackageInstaller.STATUS_FAILURE_INVALID)
        val why = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> return // the user said no
            PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn’t enough space for the update"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android didn’t allow the update"
            else -> "The update couldn’t be installed"
        }
        Toast.makeText(ctx, why, Toast.LENGTH_LONG).show()
    }
}

/** Android has put the new version in place and closed Gallery for it: a quiet word that it can be opened again, if Gallery may show any. */
class Renewed : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED || !(ctx.applicationContext as App).model.updates.arrived) return
        val m = ctx.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("updates", "Updates", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(ctx, 0, ctx.packageManager.getLaunchIntentForPackage(ctx.packageName), PendingIntent.FLAG_IMMUTABLE)
        m.notify(NOTE, Notification.Builder(ctx, "updates").setSmallIcon(R.drawable.glyph).setContentTitle("Gallery is up to date").setContentText("Version ${BuildConfig.VERSION_NAME} is installed. Touch to open it.").setContentIntent(open).setAutoCancel(true).build())
    }

    companion object { const val NOTE = 31 }
}
