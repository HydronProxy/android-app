package com.protonvpn.android.vpn.wireguard
/*
 * Copyright (c) 2021 Proton AG
 *
 * This file is part of ProtonVPN.
 *
 * ProtonVPN is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * ProtonVPN is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with ProtonVPN.  If not, see <https://www.gnu.org/licenses/>.
 */

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.protonvpn.android.auth.usecase.CurrentUser
import com.protonvpn.android.logging.LogCategory
import com.protonvpn.android.logging.LogLevel
import com.protonvpn.android.logging.ProtonLogger
import com.protonvpn.android.models.vpn.ConnectionParams
import com.protonvpn.android.notifications.NotificationHelper
import com.protonvpn.android.utils.Constants
import com.protonvpn.android.vpn.VpnConnectionManager
import com.protonvpn.android.vpn.proxy.ProxyManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

// Keeps the process alive for the local proxy, which ProxyManager runs. There is no VpnService anymore.
@AndroidEntryPoint
class WireguardWrapperService : Service() {

    @Inject lateinit var notificationHelper: NotificationHelper
    @Inject lateinit var connectionManager: VpnConnectionManager
    @Inject lateinit var currentUser: CurrentUser
    @Inject lateinit var proxyManager: ProxyManager

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ProtonLogger.logCustom(LogCategory.CONN_CONNECT, "Wireguard service started with intent: $intent")

        try {
            startForeground(Constants.NOTIFICATION_ID, notificationHelper.buildNotification())
        } catch (e: IllegalStateException) {
            // A sticky restart from the background may not be allowed to enter foreground. The proxy works until the
            // system stops the service, after which its ports are closed and clients are blocked.
            ProtonLogger.logCustom(LogLevel.WARN, LogCategory.CONN, "Unable to enter foreground: $e")
        }

        // Regardless of the intent: ProxyManager can also start the service while the process is coming back.
        // It's a no-op unless the process has just started and a connection was active before.
        if (currentUser.vpnUserBlocking() != null) {
            handleProcessRestore()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleProcessRestore(): Boolean {
        ConnectionParams.readIntentFromStore()?.let { connectIntent ->
            return connectionManager.onRestoreProcess(connectIntent, "service restart")
        }
        return false
    }

    override fun onDestroy() {
        // The tunnel outlives the service, so the connection params stay for process restore.
        proxyManager.onServiceDestroyed()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ProtonLogger.logCustom(LogCategory.APP, "WirguardWrapperService: onTrimMemory level $level")
    }
}
