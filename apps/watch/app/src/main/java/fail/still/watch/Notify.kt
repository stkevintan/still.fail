package fail.still.watch

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class WatchApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(Notify.CHANNEL, "对话", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 180, 120, 180)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(LiveWatchService.CHANNEL, "盯紧模式", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
        Core.ensure(this)
        Notify.follow(this)
        Updates.init(this)
    }
}

/**
 * Notices (docs/notifications.md): the core's `notices` topic, which it keeps from the chats it syncs, shown while the
 * app's process lives; the first value is old news. No push (FCM needs Google services): WorkManager wakes the core every
 * 15 minutes, as it allows, for a minute, so the stations are looked at and what is new noticed.
 */
object Notify {
    const val CHANNEL = "chats"
    private const val WORK = "notify"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var following = false

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<Wake>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    @Synchronized
    fun follow(context: Context) {
        if (following) return
        following = true
        val c = context.applicationContext
        val topic = Core.subscribe(JSONObject().put("topic", "notices"))
        scope.launch {
            val seen = HashSet<String>()
            var first = true
            topic.value.collect { v ->
                val items = (v as? JSONObject)?.optJSONArray("items") ?: JSONArray()
                for (i in 0 until items.length()) {
                    val n = items.optJSONObject(i) ?: continue
                    val id = n.optString("id")
                    if (!seen.add(id) || first) continue
                    show(c, n)
                }
                if (v != null) first = false
            }
        }
    }

    private fun show(context: Context, n: JSONObject) {
        val open = PendingIntent.getActivity(
            context, n.optString("tag").hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = n.optString("body")
        val notice = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFE5704A.toInt())
            .setContentTitle(n.optString("title"))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(n.optString("tag"), 1, notice) }
    }

    fun showUpdateDone(context: Context, versionName: String) {
        val open = PendingIntent.getActivity(
            context, "update_done".hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = "still.fail 已更新到 v$versionName，点此打开"
        val notice = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFE5704A.toInt())
            .setContentTitle("更新完成")
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify("update_done", 2, notice) }
    }

    class Wake(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            Core.ensure(applicationContext)
            follow(applicationContext)
            Core.fire("client.wake", JSONObject().put("away", 15 * 60_000).put("network", true).put("retry", false))
            // a minute for the links to come back and what changed to be read (and noticed)
            delay(60_000)
            return Result.success()
        }
    }
}
