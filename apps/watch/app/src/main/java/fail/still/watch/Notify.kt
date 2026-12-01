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
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class WatchApp : Application() {
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(Notify.CHANNEL, "对话", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 180, 120, 180)
            },
        )
    }
}

/**
 * Notices without push (no Google services on the watch, so no FCM): every 15 minutes, as WorkManager allows, the
 * stations' chats are read and a notice shown for what is new since the last look: a chat waiting on the person (a card
 * or an agent's need), or an agent's new message in a chat of theirs. The first look only notes where things stand.
 */
object Notify {
    const val CHANNEL = "chats"
    private const val WORK = "notify"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<Check>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** What the app showed is not noticed again. */
    fun seen(still: Still, chats: List<Chat>) {
        val noticed = JSONObject(still.store.noticed ?: "{}")
        for (c in chats) noticed.put(c.key, mark(c))
        still.store.noticed = noticed.toString()
    }

    private fun mark(c: Chat): Long = maxOf(c.lastSeq, c.cardSeq) * 2 + if (c.waiting) 1 else 0

    fun check(context: Context, still: Still) {
        if (!still.store.signedIn) return
        val (chats, _) = still.chats()
        val first = still.store.noticed == null
        val noticed = JSONObject(still.store.noticed ?: "{}")
        val manager = NotificationManagerCompat.from(context)
        for (c in chats) {
            val now = mark(c)
            val before = noticed.optLong(c.key, -1)
            noticed.put(c.key, now)
            if (first || now <= before) continue
            val wanted = c.waiting || (c.unread && c.mine && !c.working)
            if (!wanted) continue
            val open = PendingIntent.getActivity(
                context, c.key.hashCode(),
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val body = if (c.waiting) "待你处理 · ${c.ask.ifEmpty { c.last }}" else "${c.lastAuthor}: ${c.last}"
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFFE5704A.toInt())
                .setContentTitle(c.title)
                .setContentText(body.take(140))
                .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(400)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .build()
            runCatching { manager.notify(c.key, 1, n) }
        }
        still.store.noticed = noticed.toString()
    }

    class Check(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result = try {
            check(applicationContext, Still.of(applicationContext))
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
