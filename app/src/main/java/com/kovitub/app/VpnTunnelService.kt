package com.kovitub.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import io.github.dovecoteescapee.byedpi.core.ByeDpiProxy
import io.github.dovecoteescapee.byedpi.core.TProxyService
import java.io.File

class VpnTunnelService : VpnService() {
    companion object {
        const val ACTION_START = "com.kovitub.app.START_VPN"
        const val ACTION_STOP = "com.kovitub.app.STOP_VPN"
        const val ACTION_STATUS = "com.kovitub.app.VPN_STATUS"
        private const val CHANNEL_ID = "kovitub_vpn"
        private const val NOTIFICATION_ID = 41
        private const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    }

    private var tunnel: ParcelFileDescriptor? = null
    private var proxy: ByeDpiProxy? = null
    private var proxyThread: Thread? = null
    private var configFile: File? = null
    private var tunnelStarted = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startTunnel()
            ACTION_STOP -> stopTunnel()
        }
        return START_NOT_STICKY
    }

    private fun startTunnel() {
        if (tunnelStarted) return
        try {
            createNotificationChannel()
            val notification = buildNotification("Подключаем YouTube…")
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }

            val engine = ByeDpiProxy()
            val nativeSocket = engine.createLocalSocket()
            if (nativeSocket < 0) throw IllegalStateException("Не удалось запустить ByeDPI")

            proxy = engine
            proxyThread = Thread({ engine.runProxy(nativeSocket) }, "kovitub-bye-dpi").apply {
                isDaemon = true
                start()
            }

            val builder = Builder()
                .setSession("kovitub — YouTube")
                .addAddress("10.10.10.10", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd00::1", 128)
                .addRoute("::", 0)
                .addDnsServer("1.1.1.1")

            builder.addAllowedApplication(YOUTUBE_PACKAGE)

            val established = builder.establish()
                ?: throw IllegalStateException("Android не разрешил создать VPN")
            tunnel = established

            val config = """
                misc:
                  task-stack-size: 81920
                socks5:
                  mtu: 8500
                  address: 127.0.0.1
                  port: 1080
                  udp: udp
            """.trimIndent()
            configFile = File.createTempFile("kovitub-tun-", ".yml", cacheDir).apply {
                writeText(config)
            }

            TProxyService.TProxyStartService(configFile!!.absolutePath, established.fd)
            tunnelStarted = true
            updateState(true)
            updateNotification("YouTube защищён VPN-маршрутом")
        } catch (error: Exception) {
            stopTunnel()
            updateState(false)
            updateNotification("Не удалось подключиться")
        }
    }

    private fun stopTunnel() {
        try {
            TProxyService.TProxyStopService()
        } catch (_: UnsatisfiedLinkError) {
        } catch (_: Exception) {
        }

        try { tunnel?.close() } catch (_: Exception) {}
        tunnel = null

        try { proxy?.stopProxy() } catch (_: Exception) {}
        proxy = null

        try { proxyThread?.join(1200) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        proxyThread = null

        try { configFile?.delete() } catch (_: Exception) {}
        configFile = null

        tunnelStarted = false
        updateState(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        if (tunnelStarted || tunnel != null) stopTunnel()
        super.onDestroy()
    }

    private fun updateState(connected: Boolean) {
        getSharedPreferences("kovitub", MODE_PRIVATE).edit()
            .putBoolean("vpn_connected", connected)
            .apply()
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "kovitub VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(message: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("kovitub")
                .setContentText(message)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("kovitub")
                .setContentText(message)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }
}
