package com.protonvpn.android.vpn.proxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// Only needs to start the main process, where ProxyManager starts the servers if the user is logged in.
// Android allows starting foreground services for a while after receiving this broadcast.
class ProxyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
