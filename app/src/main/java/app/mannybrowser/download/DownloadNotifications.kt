package app.mannybrowser.download

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.mannybrowser.MainActivity
import app.mannybrowser.R
import java.util.UUID
import java.util.concurrent.Executors

/** Keep normal Android download handling; add one Manny notification per job for both download paths. */
internal object DownloadNotifications {
    const val CHANNEL = "manny_downloads"
    const val OPEN_DOWNLOADS = "app.mannybrowser.OPEN_DOWNLOADS"
    private const val ID = 1 // Each download has a unique notification tag.
    private val lock = Any()
    private val worker = Executors.newSingleThreadExecutor()

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private fun downloads(context: Context) = context.getSystemService(DownloadManager::class.java)
    private fun pending(context: Context) = context.getSharedPreferences("manny_download_notifications", Context.MODE_PRIVATE)

    private fun canPost(context: Context): Boolean {
        val manager = manager(context)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL,
                context.getString(R.string.downloads), NotificationManager.IMPORTANCE_DEFAULT))
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun startDirect(context: Context, request: DownloadManager.Request, name: String) = synchronized(lock) {
        val notify = canPost(context)
        request.setNotificationVisibility(if (notify) DownloadManager.Request.VISIBILITY_HIDDEN
            else DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val id = downloads(context).enqueue(request)
        if (notify) {
            // Save before releasing the lock: an instant download's completion can arrive immediately.
            pending(context).edit().putString(id.toString(), name).commit()
            post(context, "file:$id", name, R.string.download_notification_started, true)
        } else toast(context, R.string.download_notification_started, name)
    }

    fun startStream(context: Context, name: String): String {
        val tag = "stream:${UUID.randomUUID()}"
        if (!post(context, tag, name, R.string.download_notification_started, true)) {
            toast(context, R.string.download_notification_started, name)
        }
        return tag
    }

    fun finishStream(context: Context, tag: String, name: String, result: Int) {
        if (result == 0) manager(context).cancel(tag, ID)
        else if (!post(context, tag, name, result, false)) toast(context, result, name)
    }

    private fun post(context: Context, tag: String, name: String, title: Int, running: Boolean): Boolean {
        if (!canPost(context)) return false
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).setAction(OPEN_DOWNLOADS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(if (running) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(title))
            .setContentText(name)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(!running)
        if (running) builder.setProgress(0, 0, true).setTimeoutAfter(30 * 60_000L)
        return try {
            manager(context).notify(tag, ID, builder.build())
            true
        } catch (_: SecurityException) { false }
    }

    private fun toast(context: Context, title: Int, name: String) {
        Toast.makeText(context, "${context.getString(title)}: $name", Toast.LENGTH_SHORT).show()
    }

    fun receive(context: Context, id: Long, result: BroadcastReceiver.PendingResult) {
        worker.execute {
            try {
                synchronized(lock) {
                    val prefs = pending(context)
                    val key = id.toString()
                    val name = prefs.getString(key, null) ?: return@synchronized
                    val status = downloads(context).query(DownloadManager.Query().setFilterById(id))?.use {
                        if (it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else null
                    }
                    val title = when (status) {
                        DownloadManager.STATUS_SUCCESSFUL -> R.string.download_notification_finished
                        DownloadManager.STATUS_FAILED -> R.string.download_notification_failed
                        else -> return@synchronized
                    }
                    prefs.edit().remove(key).apply()
                    post(context, "file:$id", name, title, false)
                }
            } catch (_: RuntimeException) {
                // An OS download query can fail if the entry was removed while completing.
            } finally { result.finish() }
        }
    }
}

/** DownloadManager sends a package-targeted broadcast even when Manny is not in front. */
class DownloadFinishedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (id >= 0) DownloadNotifications.receive(context.applicationContext, id, goAsync())
    }
}
