package fail.still.watch

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

data class LiveWatchState(
    val active: Boolean = false,
    val remainingSec: Long = 0L,
)

/**
 * Temporary foreground service ("盯紧 30 分钟"): keeps the app process and core station links warm
 * without GMS/FCM so urgent cards and replies vibrate immediately, then stops automatically on timeout.
 */
class LiveWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ticker: Job? = null
    @Volatile private var deadlineElapsedMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopWatching()
            return START_NOT_STICKY
        }
        val minutes = intent?.getIntExtra(EXTRA_MINUTES, DEFAULT_MINUTES) ?: DEFAULT_MINUTES
        val durationMs = minutes.coerceIn(1, 120) * 60_000L
        deadlineElapsedMs = SystemClock.elapsedRealtime() + durationMs

        Core.ensure(applicationContext)
        Notify.follow(applicationContext)

        val initialSec = (durationMs + 999L) / 1000L
        _state.value = LiveWatchState(active = true, remainingSec = initialSec)

        val notification = buildNotification(initialSec)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            Log.w("sfwatch", "LiveWatchService startForeground failed: $e")
            stopWatching()
            return START_NOT_STICKY
        }

        // Immediate wake so links reconnect right away.
        Core.fire("client.wake", JSONObject().put("away", 30_000).put("network", true).put("retry", false))

        if (ticker?.isActive != true) {
            ticker = scope.launch {
                var lastWakeMs = SystemClock.elapsedRealtime()
                var lastNotifMin = -1L
                while (true) {
                    val now = SystemClock.elapsedRealtime()
                    val leftMs = deadlineElapsedMs - now
                    if (leftMs <= 0L) {
                        stopWatching()
                        break
                    }
                    val leftSec = (leftMs + 999L) / 1000L
                    _state.value = LiveWatchState(active = true, remainingSec = leftSec)

                    val leftMin = (leftSec + 59L) / 60L
                    if (leftMin != lastNotifMin) {
                        lastNotifMin = leftMin
                        runCatching {
                            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(leftSec))
                        }
                    }

                    if (now - lastWakeMs >= WAKE_INTERVAL_MS) {
                        lastWakeMs = now
                        Core.fire("client.wake", JSONObject().put("away", WAKE_INTERVAL_MS).put("network", true).put("retry", false))
                    }
                    delay(1_000L)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stopWatching() {
        ticker?.cancel()
        ticker = null
        _state.value = LiveWatchState(active = false, remainingSec = 0L)
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        ticker?.cancel()
        _state.value = LiveWatchState(active = false, remainingSec = 0L)
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(remainingSec: Long): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            101,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, LiveWatchService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val mins = ((remainingSec + 59L) / 60L).coerceAtLeast(1L)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFE5704A.toInt())
            .setContentTitle("still.fail 盯紧中")
            .setContentText("实时保持连接 · 剩余约 $mins 分钟")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, "停止", stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL = "live_watch"
        private const val NOTIF_ID = 301
        private const val ACTION_START = "fail.still.watch.LIVE_START"
        private const val ACTION_STOP = "fail.still.watch.LIVE_STOP"
        private const val EXTRA_MINUTES = "minutes"
        private const val DEFAULT_MINUTES = 30
        private const val WAKE_INTERVAL_MS = 25_000L

        private val _state = MutableStateFlow(LiveWatchState())
        val state: StateFlow<LiveWatchState> = _state.asStateFlow()

        fun start(context: Context, minutes: Int = DEFAULT_MINUTES) {
            val intent = Intent(context.applicationContext, LiveWatchService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MINUTES, minutes)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.applicationContext.startForegroundService(intent)
                } else {
                    context.applicationContext.startService(intent)
                }
            }.onFailure { Log.w("sfwatch", "LiveWatchService start failed: $it") }
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, LiveWatchService::class.java).setAction(ACTION_STOP)
            runCatching { context.applicationContext.startService(intent) }
                .onFailure { _state.value = LiveWatchState(active = false, remainingSec = 0L) }
        }

        fun formatRemaining(sec: Long): String {
            val s = sec.coerceAtLeast(0L)
            val m = s / 60L
            val r = s % 60L
            return "%02d:%02d".format(m, r)
        }
    }
}
