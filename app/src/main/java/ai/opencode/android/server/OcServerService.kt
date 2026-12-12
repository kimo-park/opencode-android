package ai.opencode.android.server

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import ai.opencode.android.MainActivity
import ai.opencode.android.OcApp
import ai.opencode.android.R
import ai.opencode.android.tools.AndroidTools
import ai.opencode.android.tools.AndroidToolsEndpoint
import ai.opencode.android.tools.AndroidToolsServer
import ai.opencode.android.util.Logs
import java.security.SecureRandom
import java.util.Base64

/**
 * Foreground service that owns the local OpenCode server for the lifetime of the app.
 *
 * Android 14+ requires a foreground-service type; `specialUse` with a subtype property is
 * the correct classification for "runs a local agent server on the device". A partial wake
 * lock is held while the server runs so agentic work survives screen-off; this is a
 * battery trade-off the user controls by stopping the server.
 */
class OcServerService : Service() {

    private lateinit var controller: ServerController
    private lateinit var config: ServerConfig
    private var wakeLock: PowerManager.WakeLock? = null
    private var toolsServer: AndroidToolsServer? = null
    private var toolsOperations: AndroidTools? = null
    private lateinit var linuxInstaller: LinuxRuntimeInstaller
    private val linuxDnsLock = Any()
    private var linuxDnsMonitor: LinuxDnsMonitor? = null
    private var linuxDnsClosed = false
    @Volatile private var toolsEndpoint: AndroidToolsEndpoint? = null

    override fun onCreate() {
        super.onCreate()
        config = ServerConfig.get(this)
        linuxInstaller = LinuxRuntimeInstaller(this)
        controller = ServerController(this, config, androidToolsEndpoint = { toolsEndpoint }, linuxDnsFile = { prepareLinuxDns() }) { onStatus(it) }
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 8+ requires startForeground() within seconds of startForegroundService();
        // Android 14+ requires the declared foregroundServiceType (specialUse).
        val fgsType = if (android.os.Build.VERSION.SDK_INT >= 34) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        startForeground(NOTIFICATION_ID, buildNotification(getString(R.string.notif_starting), ServerState.STARTING), fgsType)

        when (intent?.action) {
            ACTION_STOP -> {
                closeLinuxDns(permanent = true)
                controller.stop()
                stopAndroidTools()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                closeLinuxDns(permanent = false)
                ensureAndroidTools()
                showNotification(buildNotification(getString(R.string.notif_restarting), ServerState.RESTARTING))
                controller.restart()
            }
            else -> {
                ensureAndroidTools()
                controller.start()
            }
        }
        return START_STICKY
    }

    /** Only invoked after the separate direct-DNS opt-in is enabled. */
    private fun prepareLinuxDns(): java.io.File = synchronized(linuxDnsLock) {
        check(!linuxDnsClosed && config.linuxEnabled && config.linuxDirectDns) { "Linux DNS not enabled" }
        linuxDnsMonitor?.let { return@synchronized it.resolver }
        val monitor = LinuxDnsMonitor(this)
        try {
            monitor.start().also { linuxDnsMonitor = monitor }
        } catch (error: Exception) {
            monitor.close()
            throw error
        }
    }

    private fun closeLinuxDns(permanent: Boolean) = synchronized(linuxDnsLock) {
        if (permanent) linuxDnsClosed = true
        linuxDnsMonitor?.close()
        linuxDnsMonitor = null
    }

    private fun linuxDnsWarning(): String? = synchronized(linuxDnsLock) { linuxDnsMonitor?.lastWarning }

    private fun ensureAndroidTools() {
        if (toolsServer != null) return
        runCatching {
            val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
            val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            val tools = AndroidTools(this)
            val server = AndroidToolsServer(token, tools::call)
            try {
                server.start()
                toolsEndpoint = AndroidToolsEndpoint(server.port, token)
                toolsServer = server
                toolsOperations = tools
            } catch (t: Throwable) {
                tools.close()
                server.close()
                throw t
            }
        }.onFailure {
            // Never include token, request or clipboard details in a log.
            Logs.e("Android tools could not start; OpenCode will continue without them")
        }
    }

    private fun stopAndroidTools() {
        toolsEndpoint = null
        toolsOperations?.close()
        toolsOperations = null
        toolsServer?.close()
        toolsServer = null
    }

    private fun onStatus(status: ServerStatus) {
        val text = when (status.state) {
            ServerState.RUNNING -> getString(R.string.notif_running, status.port)
            ServerState.STARTING -> getString(R.string.notif_starting)
            ServerState.RESTARTING -> getString(R.string.notif_restarting)
            ServerState.FAILED -> getString(R.string.notif_failed, status.lastError ?: "?")
            ServerState.STOPPED -> return
        }
        showNotification(buildNotification(text, status.state))
        if (status.state == ServerState.RUNNING || status.state == ServerState.FAILED) {
            if (status.state == ServerState.RUNNING) acquireWakeLock() else releaseWakeLock()
        }
    }

    private fun showNotification(notification: Notification) {
        getSystemService(android.app.NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(text: String, state: ServerState): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = servicePendingIntent(ACTION_STOP)
        val restartIntent = servicePendingIntent(ACTION_RESTART)
        return NotificationCompat.Builder(this, OcApp.CHANNEL_SERVER)
            .setSmallIcon(R.drawable.ic_stat_opencode)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_open), openIntent)
            .apply {
                if (state != ServerState.STOPPED) addAction(0, getString(R.string.action_restart), restartIntent)
                addAction(0, getString(R.string.action_stop), stopIntent)
            }
            .build()
    }

    private fun servicePendingIntent(action: String): PendingIntent {
        val intent = Intent(this, OcServerService::class.java).setAction(action)
        return PendingIntent.getService(
            this, action.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opencode:server").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        closeLinuxDns(permanent = true)
        linuxInstaller.close()
        controller.stop()
        stopAndroidTools()
        releaseWakeLock()
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "ai.opencode.android.action.START"
        const val ACTION_STOP = "ai.opencode.android.action.STOP"
        const val ACTION_RESTART = "ai.opencode.android.action.RESTART"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var instance: OcServerService? = null
            private set

        fun controller(context: Context): ServerController? = instance?.controller
        internal fun linuxInstaller(): LinuxRuntimeInstaller? = instance?.linuxInstaller
        internal fun currentLinuxDnsWarning(): String? = instance?.linuxDnsWarning()

        fun start(context: Context, action: String = ACTION_START) {
            val intent = Intent(context, OcServerService::class.java).setAction(action)
            context.startForegroundService(intent)
        }
    }
}