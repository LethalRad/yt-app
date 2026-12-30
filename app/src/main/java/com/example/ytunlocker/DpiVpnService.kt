package com.example.ytunlocker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import hev.htproxy.TProxyService
import java.io.File

class DpiVpnService : VpnService() {

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        @Volatile
        var isRunning = false
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private val proxy = SimpleDpiProxy(1080)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            return START_NOT_STICKY
        }
        startVpn()
        return START_STICKY
    }

    private fun startVpn() {
        if (isRunning) return

        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }

        // 1. Start local SOCKS5 DPI-bypass proxy
        proxy.start()

        // 2. Establish local TUN interface only for YouTube
        val builder = Builder()
            .setSession("YT Local DPI")
            .addAddress("10.1.10.1", 24)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("198.18.0.2")
            .setMtu(1500)

        try {
            builder.addAllowedApplication("com.google.android.youtube")
        } catch (_: Exception) {
            builder.addDisallowedApplication(packageName)
        }

        val tun = builder.establish() ?: run {
            stopVpn()
            return
        }
        vpnInterface = tun
        isRunning = true

        // 3. Write config for hev-socks5-tunnel with built-in mapdns
        val configFile = File(cacheDir, "tproxy.conf")
        configFile.writeText(
            """
            tunnel:
              mtu: 1500
            socks5:
              port: 1080
              address: 127.0.0.1
              udp: 'udp'
            mapdns:
              address: 198.18.0.2
              port: 53
              network: 198.18.0.0
              netmask: 255.254.0.0
              cache-size: 10000
            """.trimIndent()
        )

        TProxyService.TProxyStartService(configFile.absolutePath, tun.fd)
    }

    private fun stopVpn() {
        if (isRunning) {
            isRunning = false
            try {
                TProxyService.TProxyStopService()
            } catch (_: Exception) {
            }
        }
        proxy.stop()
        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        vpnInterface = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }

    private fun createNotification(): Notification {
        val channelId = "dpi_vpn_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Локальный обход DPI",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Обход DPI активен")
            .setContentText("Трафик YouTube идёт через локальный фильтр")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()
    }
}
