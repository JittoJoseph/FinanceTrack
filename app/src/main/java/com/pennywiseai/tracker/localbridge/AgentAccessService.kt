package com.pennywiseai.tracker.localbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.pennywiseai.tracker.MainActivity
import com.pennywiseai.tracker.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps an [AgentAccess] session going while the app is in the background. Its notification says
 * what the agent is doing and has the Stop button; a request to connect gets a louder one of its own.
 */
@AndroidEntryPoint
class AgentAccessService : Service() {
    @Inject lateinit var access: AgentAccess

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var following: Job? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val awake by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FinanceTrack:agent").apply { setReferenceCounted(false) }
    }
    private val wifi by lazy {
        @Suppress("DEPRECATION") // what replaced it only works with the screen on
        applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "FinanceTrack:agent").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            access.close()
            stopSelf()
            return START_NOT_STICKY
        }
        createChannels()
        try {
            ServiceCompat.startForeground(
                this, SESSION_ID, sessionNotification(access.state.value),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            )
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't keep the agent session running", e)
            access.close()
            stopSelf()
            return START_NOT_STICKY
        }
        if (following == null) follow()
        return START_NOT_STICKY
    }

    private fun follow() {
        wifi.acquire()
        following = scope.launch {
            launch {
                access.state.collect { state ->
                    // Renewed by whatever happens, so a session left alone lets the phone sleep.
                    if (state.listening) awake.acquire(AWAKE_MS) else stopSelf()
                }
            }
            launch {
                access.state.map { it.copy(events = listOfNotNull(it.working), canEdit = false, canReadMessages = false) }
                    .distinctUntilChanged()
                    .conflate()
                    .collect {
                        if (it.listening) manager.notify(SESSION_ID, sessionNotification(it))
                        delay(NOTIFY_MS) // Android drops updates that come faster
                    }
            }
            launch {
                access.state.map { s -> s.asking.takeIf { !s.pageShown } }.distinctUntilChanged().collect { asking ->
                    if (asking == null) manager.cancel(REQUEST_ID)
                    else manager.notify(REQUEST_ID, requestNotification(asking))
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        manager.cancel(REQUEST_ID)
        if (awake.isHeld) awake.release()
        if (wifi.isHeld) wifi.release()
        super.onDestroy()
    }

    private fun sessionNotification(state: AgentAccess.State): Notification {
        val client = state.client
        val title = if (client != null) getString(R.string.agent_notification_connected, client.name)
        else getString(R.string.agent_waiting_title)
        val text = when {
            client != null -> state.working?.title ?: getString(R.string.agent_notification_ready)
            state.address != null -> getString(R.string.agent_waiting_say, state.address)
            else -> getString(R.string.agent_no_network)
        }
        val stop = PendingIntent.getService(
            this, 0, Intent(this, AgentAccessService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SESSION_CHANNEL)
            .setSmallIcon(R.drawable.ic_ft_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPage())
            .addAction(0, getString(R.string.agent_stop), stop)
            .build()
    }

    private fun requestNotification(request: AgentPairing.Request): Notification =
        NotificationCompat.Builder(this, REQUEST_CHANNEL)
            .setSmallIcon(R.drawable.ic_ft_foreground)
            .setContentTitle(getString(R.string.agent_ask_title, request.name))
            .setContentText(getString(R.string.agent_notification_ask))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPage())
            .build()

    private fun openPage(): PendingIntent = PendingIntent.getActivity(
        this, SESSION_ID,
        Intent(this, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_AGENT, true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(SESSION_CHANNEL, getString(R.string.agent_channel_session), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        manager.createNotificationChannel(
            NotificationChannel(REQUEST_CHANNEL, getString(R.string.agent_channel_request), NotificationManager.IMPORTANCE_HIGH)
        )
    }

    companion object {
        private const val TAG = "AgentAccessService"
        private const val SESSION_CHANNEL = "agent_session"
        private const val REQUEST_CHANNEL = "agent_request"
        // Transaction alerts use the transaction id; ids are never negative.
        private const val SESSION_ID = -40
        private const val REQUEST_ID = -41
        private const val ACTION_STOP = "com.pennywiseai.tracker.AGENT_STOP"
        private const val NOTIFY_MS = 500L
        private const val AWAKE_MS = 10 * 60_000L

        /** From the open app only, so it needn't be started as a foreground service. */
        fun start(context: Context) = context.startService(Intent(context, AgentAccessService::class.java))
    }
}
