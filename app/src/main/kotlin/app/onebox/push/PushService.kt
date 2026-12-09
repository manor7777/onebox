package app.onebox.push

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.onebox.MainActivity
import app.onebox.R
import app.onebox.data.PushStatus
import app.onebox.mail.Mail
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/**
 * Foreground service that holds one [IdleConnection] per account. Android only lets an app keep sockets open in
 * the background from a foreground service, which must show an ongoing notification (on a silent channel).
 */
class PushService : Service() {
    private val connections = HashMap<String, IdleConnection>()
    private var watch: Job? = null
    private var lastNetwork: Network? = null
    private lateinit var cm: ConnectivityManager

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val changed = lastNetwork != null && lastNetwork != network
            val wasOffline = lastNetwork == null
            lastNetwork = network
            // A new network means the old sockets are dead (or soon will be): reconnect now instead of waiting for a timeout.
            if (changed || wasOffline) synchronized(connections) { connections.values.forEach { it.kick() } }
        }

        override fun onLost(network: Network) {
            if (network == lastNetwork) lastNetwork = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Mail.init(this)
        Notifier.channels(this)
        ServiceCompat.startForeground(
            this, Notifier.PUSH_ID, ongoing(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        running = true
        cm = getSystemService(ConnectivityManager::class.java)
        lastNetwork = cm.activeNetwork
        runCatching { cm.registerDefaultNetworkCallback(netCallback) }
        watch = Mail.scope.launch {
            combine(Mail.accounts, Mail.prefs.push) { a, on -> a to on }.collect { (accounts, on) ->
                if (!on || accounts.isEmpty()) { stopSelf(); return@collect }
                synchronized(connections) {
                    val ids = accounts.map { it.id }.toSet()
                    connections.keys.filter { it !in ids }.forEach { connections.remove(it)?.stop() }
                    for (a in accounts) {
                        val cur = connections[a.id]
                        if (cur != null && cur.account == a) continue
                        cur?.stop()
                        connections[a.id] = IdleConnection(a, ::online).also { it.start() }
                    }
                }
            }
        }
        Mail.scope.launch {
            Mail.status.collect { refreshOngoing() }
        }
    }

    private fun online(): Boolean {
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        watch?.cancel()
        runCatching { cm.unregisterNetworkCallback(netCallback) }
        synchronized(connections) { connections.values.forEach { it.stop() }; connections.clear() }
        super.onDestroy()
    }

    private fun ongoing(): Notification {
        val st = Mail.status.value.values
        val text = when {
            st.isEmpty() -> "Connecting…"
            st.any { it is PushStatus.Error } -> "Reconnecting to ${st.count { it is PushStatus.Error }} account(s)…"
            st.all { it is PushStatus.Offline } -> "Waiting for a connection"
            st.all { it is PushStatus.Live || it is PushStatus.Polling } -> "Listening for new mail"
            else -> "Connecting…"
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, Notifier.CH_PUSH)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Instant mail")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .build()
    }

    private fun refreshOngoing() {
        if (running) runCatching { Notifier.manager(this).notify(Notifier.PUSH_ID, ongoing()) }
    }

    companion object {
        @Volatile var running = false; private set
    }
}

/** Starts the push service when it should run, and the watchdog that restarts it. */
object Push {
    fun ensure(ctx: Context) {
        Mail.init(ctx)
        scheduleWatchdog(ctx)
        if (!Mail.prefs.push.value || Mail.accounts.value.isEmpty()) {
            if (PushService.running) ctx.stopService(Intent(ctx, PushService::class.java))
            return
        }
        if (PushService.running) return
        // From the background Android may refuse (unless battery use is "Unrestricted"); the watchdog then polls instead.
        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, PushService::class.java)) }
    }

    private fun scheduleWatchdog(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<Watchdog>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("watchdog", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

/** Every 15 minutes: restart the push service if Android stopped it; if it can't run, check for mail once instead. */
class Watchdog(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Push.ensure(applicationContext)
        if (!PushService.running && Mail.accounts.value.isNotEmpty()) runBlocking { Mail.refreshAll(notify = true) }
        return Result.success()
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Push.ensure(context)
    }
}
