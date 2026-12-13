package dev.torbridge.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import hev.htproxy.TProxyService
import java.io.File
import kotlin.concurrent.thread

class TunnelVpnService : VpnService() {

    private var tunFd: ParcelFileDescriptor? = null
    private var statsThread: Thread? = null
    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel()
                return START_NOT_STICKY
            }
            else -> {
                startForegroundServiceWithNotification()
                if (!TProxyService.TProxyIsRunning()) startTunnel()
            }
        }
        return START_STICKY
    }

    private fun startTunnel() {
        val fd = establishTun() ?: throw IllegalStateException("VpnService.establish() failed")
        tunFd = fd
        val config = writeHevConfig()
        TProxyService.TProxyStartService(config.absolutePath, fd.fd)
        startStatsPolling()
        startTorWatcher()
    }

    private fun stopTunnel() {
        statsThread?.interrupt()
        statsThread = null
        runCatching { TProxyService.TProxyStopService() }
        runCatching { tunFd?.close() }
        tunFd = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startTorWatcher() {
        Thread {
            try {
                val tor = (application as TorBridgeApp).tor
                while (!Thread.currentThread().isInterrupted && tunFd != null) {
                    when (tor.state.value) {
                        is TorState.Error, TorState.Off -> {
                            runCatching { stopTunnelViaService() }
                            return@Thread
                        }
                        else -> {}
                    }
                    Thread.sleep(2000)
                }
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true; start() }
    }

    private fun stopTunnelViaService() {
        val intent = Intent(this, TunnelVpnService::class.java).setAction(ACTION_STOP)
        startService(intent)
    }

    private fun startStatsPolling() {
        statsThread?.interrupt()
        statsThread = thread(start = true, isDaemon = true) {
            try {
                while (!Thread.currentThread().isInterrupted && tunFd != null) {
                    val s = runCatching { TProxyService.TProxyGetStats() }.getOrNull()
                    if (s != null && s.size >= 4) TrafficMonitor.update(s[1], s[3])
                    Thread.sleep(1000)
                }
            } catch (_: InterruptedException) {
            }
        }
    }

    private fun establishTun(): ParcelFileDescriptor? {
        val mtu = currentMtu()
        val builder = Builder()
            .setSession(SESSION_NAME)
            .setMtu(mtu)
            .addAddress(TUN_IPV4, 32)
            .addAddress(TUN_IPV6, 128)
            .addDnsServer(MAPDNS_IPV4)
            .addRoute("0.0.0.0", 1)
            .addRoute("128.0.0.0", 1)
            .addRoute("::", 1)
            .addRoute("8000::", 1)

        val mode = prefs.getString(KEY_FILTER_MODE, FILTER_OFF) ?: FILTER_OFF
        val selected = prefs.getStringSet(KEY_APP_SET, emptySet()) ?: emptySet()
        when (mode) {
            FILTER_WHITELIST -> {
                runCatching { builder.addDisallowedApplication(packageName) }
                selected.forEach { pkg ->
                    runCatching { builder.addAllowedApplication(pkg) }
                }
            }
            FILTER_BLACKLIST -> {
                runCatching { builder.addDisallowedApplication(packageName) }
                selected.forEach { pkg ->
                    if (pkg != packageName) runCatching { builder.addDisallowedApplication(pkg) }
                }
            }
            else -> runCatching { builder.addDisallowedApplication(packageName) }
        }

        return builder.establish()
    }

    private fun writeHevConfig(): File {
        val dir = File(filesDir, "tun").apply { mkdirs() }
        val logFile = File(dir, "tun.log")
        val config = File(dir, "config.yml")
        config.writeText(
            """
            tunnel:
              mtu: ${currentMtu()}
              ipv4: $TUN_IPV4
              ipv6: '$TUN_IPV6'
            socks5:
              address: 127.0.0.1
              port: $TOR_SOCKS_PORT
              udp: 'tcp'
            mapdns:
              address: $MAPDNS_IPV4
              port: 53
            misc:
              log-level: 'warn'
              log-file: '${logFile.absolutePath}'
            """.trimIndent()
        )
        return config
    }

    private fun currentMtu(): Int =
        if (prefs.getBoolean(KEY_TRAFFIC_SPLIT, true)) MTU_SPLIT else MTU_NORMAL

    private fun startForegroundServiceWithNotification() {
        val channelId = "tunnel"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (prefs.getBoolean(KEY_STOP_ON_EXIT, true)) {
            stopTunnel()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        statsThread?.interrupt()
        statsThread = null
        runCatching { TProxyService.TProxyStopService() }
        runCatching { tunFd?.close() }
        tunFd = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "dev.torbridge.vpn.STOP"
        const val PREFS_NAME = "tor_bridge_prefs"
        const val KEY_FILTER_MODE = "filter_mode"
        const val KEY_APP_SET = "app_set"
        const val KEY_STOP_ON_EXIT = "stop_on_exit"
        const val KEY_TRANSPORT = "transport"
        const val FILTER_OFF = "off"
        const val FILTER_WHITELIST = "whitelist"
        const val FILTER_BLACKLIST = "blacklist"
        const val TRANSPORT_DIRECT = "direct"
        const val TRANSPORT_OBFS4 = "obfs4"
        const val TRANSPORT_WEBTUNNEL = "webtunnel"
        const val TRANSPORT_SNOWFLAKE = "snowflake"
        const val TRANSPORT_MEEK_LITE = "meek_lite"
        const val KEY_TRAFFIC_SPLIT = "traffic_split"

        private const val SESSION_NAME = "Tor VPN Bridge"
        private const val MTU_NORMAL = 1500
        private const val MTU_SPLIT = 1300
        private const val TUN_IPV4 = "198.18.0.1"
        private const val TUN_IPV6 = "fc00::1"
        private const val MAPDNS_IPV4 = "198.18.0.2"
        private const val TOR_SOCKS_PORT = 9050
        private const val NOTIFICATION_ID = 1
    }
}
