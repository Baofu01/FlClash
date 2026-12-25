package com.follow.clash.wrt

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** When not on Wi‑Fi, Control Center should skip LAN and go straight to 外网. */
fun Context.shouldSkipLanForWrt(settings: FlwConnection): Boolean {
    if (settings.remoteHost.trim().isEmpty()) return false
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
    val network = cm.activeNetwork ?: return true
    val caps = cm.getNetworkCapabilities(network) ?: return true
    return !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
}
