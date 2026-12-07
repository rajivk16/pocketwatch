package io.github.rajivk16.pocketwatch.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import io.github.rajivk16.pocketwatch.AppGraph
import io.github.rajivk16.pocketwatch.MainActivity
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.core.Pace
import io.github.rajivk16.pocketwatch.core.WakeableSleeper
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.ui.state.AlertTracker
import io.github.rajivk16.pocketwatch.widget.WidgetCatalog

/**
 * Foreground service (specialUse) that keeps the laptop's readings live. All decisions are in [Poller]; this
 * class only wires Android to it: screen and network callbacks feed [Poller.Conditions] and wake the loop,
 * repository changes ask the widget updater for a print (paced, gated, off the main thread), the screen state
 * pauses printing, and the service stops itself when no widget is placed and no screen of the app is visible.
 * Each poll also feeds the [AlertTracker] (alerts fire only while the service runs) and, while a Claude session
 * works, turns the ongoing notification into "Claude · working 6 min" (a promoted Live Update on Android 16+).
 */
class LiveService : Service() {

    private lateinit var graph: AppGraph
    private lateinit var cm: ConnectivityManager
    private val sleeper = WakeableSleeper()
    private val conditions = LiveConditions { graph.repository.hasInterest }
    private lateinit var poller: Poller
    @Volatile private var running = false
    private val tracker get() = graph.alertTracker  // the process's, so a service restart is not a new episode
    private var paused = false  // poll thread only
    private lateinit var alerts: Alerts
    private val pace = Pace(CHECK_EVERY_MS)
    private var shownMinutes: Int? = null  // what the ongoing notification says now; poll thread only
    private var shownAllowed = false  // whether notifications were allowed when it was last posted

    private class LiveConditions(private val interest: () -> Boolean) : Poller.Conditions {
        @Volatile override var screenOn = true
        @Volatile override var onWifi = false
        override val interested: Boolean get() = interest()
    }

    private val netCb = object : ConnectivityManager.NetworkCallback() {
        /** A new default network (also Wi-Fi to another Wi-Fi): poll at once instead of finishing a backoff. */
        override fun onAvailable(network: Network) = networkChanged(conditions.onWifi)

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (wifi != conditions.onWifi) networkChanged(wifi)
        }

        override fun onLost(network: Network) = networkChanged(false)
    }

    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            conditions.screenOn = i.action != Intent.ACTION_SCREEN_OFF
            graph.widgets.screen(conditions.screenOn)
            sleeper.wake()
        }
    }

    private val onChange = LaptopRepository.Listener { graph.widgets.request() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph.from(this)
        cm = getSystemService(ConnectivityManager::class.java)
        conditions.screenOn = getSystemService(PowerManager::class.java).isInteractive
        graph.widgets.screen(conditions.screenOn)
        alerts = Alerts(this, graph.settings)
        poller = Poller(
            agent = graph.agent,
            repository = graph.repository,
            conditions = conditions,
            clock = graph.clock,
            rediscover = ::rediscover,
            onActions = graph::onActions,
            log = graph.connectionLog,
            onHello = { graph.pairingStore.learn(it) },
        )
        graph.repository.addListener(onChange)
        cm.registerDefaultNetworkCallback(netCb)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenRx, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            // Below 33 the flag does not exist; screen broadcasts are system-only and cannot be spoofed.
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenRx, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification(shownMinutes), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification(shownMinutes))
        }
        if (!running) {
            running = true
            Thread(::loop, "laptop-poller").start()
        }
        intent?.getStringExtra(EXTRA_RUN)?.let(::runAction)
        sleeper.wake()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        sleeper.wake()
        graph.repository.removeListener(onChange)
        try {
            cm.unregisterNetworkCallback(netCb)
        } catch (_: IllegalArgumentException) {
            // was never registered
        }
        try {
            unregisterReceiver(screenRx)
        } catch (_: IllegalArgumentException) {
            // was never registered
        }
        super.onDestroy()
    }

    private fun loop() {
        poller.run(sleeper) {
            checkAlerts()
            val wanted = graph.repository.hasInterest || WidgetCatalog.hasWidgets(this)
            if (!wanted && running) {
                running = false
                stopSelf()
            }
            running
        }
    }

    private fun networkChanged(wifi: Boolean) {
        conditions.onWifi = wifi
        poller.onNetworkChanged()
        sleeper.wake()
    }

    /** Called on the poll thread; discovery runs on the main thread and wakes the loop when it finds the laptop. */
    private fun rediscover() {
        Handler(Looper.getMainLooper()).post {
            graph.refind { found ->
                if (found) {
                    poller.onNetworkChanged()
                    sleeper.wake()
                }
            }
        }
    }

    private fun runAction(id: String) {
        Thread({
            graph.actionRunner.run(id)
            sleeper.wake()
        }, "laptop-action").start()
    }

    /** Once per poll (the loop asks twice): alerts for what changed, and the working line. Poll thread. */
    private fun checkAlerts() {
        val now = graph.clock.nowMs()
        if (!pace.due(now)) return
        val view = graph.repository.view()
        // Screen off: the poller stops asking, so the last reading would be fed as live for as long as the phone
        // sleeps. Off Wi-Fi without a remote address: the laptop is out of reach, not offline. Neither teaches the
        // tracker anything; it picks up again (offline clock restarted) when polling does.
        if (!conditions.screenOn || view.state == LaptopState.NO_WIFI) {
            paused = true
            return
        }
        val events = synchronized(tracker) {
            if (paused) tracker.resumed(now)
            paused = false
            tracker.update(view.stats, view.state == LaptopState.LIVE, now)
        }
        for (e in events) {
            alerts.post(e)
            if (e is AlertTracker.Event.ClaudeFinished) graph.claudeFinished()
        }
        val minutes = synchronized(tracker) { tracker.workingMs() }?.let { (it / MINUTE_MS).toInt() }
        val allowed = alerts.allowed()  // an update posted while blocked is dropped: post again once allowed
        if (minutes != shownMinutes || allowed != shownAllowed) {
            shownMinutes = minutes
            shownAllowed = allowed
            if (running) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(minutes))
        }
    }

    /**
     * The ongoing notification: quiet ("Pocketwatch is live", minimum importance) or, while Claude works, a
     * visible line with the minutes so far, on its own low-importance channel (a minimum-importance channel
     * cannot be promoted, and it would hide the status-bar icon that makes the chip worth having).
     */
    private fun notification(workingMin: Int?): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_WORKING, getString(R.string.ch_working), NotificationManager.IMPORTANCE_LOW))
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (workingMin == null) {
            return Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(tap)
                .setOngoing(true)
                .build()
        }
        val b = Notification.Builder(this, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (workingMin == 0) getString(R.string.notif_working_start) else resources.getQuantityString(R.plurals.notif_working, workingMin, workingMin))
            .setContentText(getString(R.string.notif_working_text))
            .setContentIntent(tap)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            b.setShortCriticalText(if (workingMin == 0) getString(R.string.notif_working_chip_start) else getString(R.string.notif_working_chip, workingMin))
            // Live Updates (the status-bar chip) arrived in 36.1; below it the line is an ordinary ongoing one.
            if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) b.setRequestPromotedOngoing(true)
        }
        return b.build()
    }

    companion object {
        private const val CHANNEL = "pocketwatch"
        private const val CHANNEL_WORKING = "working"
        private const val CHECK_EVERY_MS = 900L
        private const val MINUTE_MS = 60_000L
        private const val NOTIFICATION_ID = 42
        private const val EXTRA_RUN = "run_action"

        /** Starts (or nudges) the service. Safe to call often. */
        fun start(ctx: Context) = send(ctx, Intent(ctx, LiveService::class.java))

        /** Asks the service to run action [id] on the laptop and follow it. */
        fun runAction(ctx: Context, id: String) = send(ctx, Intent(ctx, LiveService::class.java).putExtra(EXTRA_RUN, id))

        private fun send(ctx: Context, intent: Intent) {
            try {
                ctx.startForegroundService(intent)
            } catch (_: IllegalStateException) {
                // The OS refuses background starts (ForegroundServiceStartNotAllowedException on 31+ is a
                // subclass); opening the app, the next widget tap or the next boot starts it.
            } catch (_: SecurityException) {
                // same: a restricted state; nothing to do now
            }
        }
    }
}
