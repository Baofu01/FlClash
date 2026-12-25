package com.follow.clash.wrt

import android.content.SharedPreferences
import android.net.Uri
import com.google.gson.JsonParser

enum class FlwEndpointKind { LAN, REMOTE }

data class FlwEndpoint(
    val host: String,
    val scheme: String = "http",
    val port: Int? = null,
    val kind: FlwEndpointKind = FlwEndpointKind.LAN,
) {
    val label: String
        get() = if (kind == FlwEndpointKind.LAN) "内网" else "外网"

    val ubusUrl: String
        get() {
            val http = if (scheme == "https") "https" else "http"
            val defaultPort = if (http == "https") 443 else 80
            val resolved = port ?: defaultPort
            return "$http://$host:$resolved/ubus"
        }

    companion object {
        fun parse(raw: String?, kind: FlwEndpointKind): FlwEndpoint? {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return null
            if (text.contains("://")) {
                val uri = Uri.parse(text)
                val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
                val scheme = when {
                    uri.scheme.equals("https", true) -> "https"
                    uri.scheme.equals("http", true) -> "http"
                    kind == FlwEndpointKind.REMOTE -> "https"
                    else -> "http"
                }
                val port = if (uri.port != -1) uri.port else null
                return FlwEndpoint(host = host, scheme = scheme, port = port, kind = kind)
            }
            var host = text
            var port: Int? = null
            val colon = text.lastIndexOf(':')
            if (colon > 0 && !text.contains(']')) {
                text.substring(colon + 1).toIntOrNull()?.let {
                    host = text.substring(0, colon)
                    port = it
                }
            }
            if (host.isEmpty()) return null
            val scheme = if (kind == FlwEndpointKind.REMOTE) "https" else "http"
            return FlwEndpoint(host = host, scheme = scheme, port = port, kind = kind)
        }
    }
}

data class FlwConnection(
    val host: String,
    val remoteHost: String = "",
    val username: String = "root",
    val password: String = "",
    val scheme: String = "http",
    val port: Int? = null,
    val remoteScheme: String = "https",
    val remotePort: Int? = null,
) {
    val isConfigured: Boolean
        get() = password.isNotEmpty() &&
            (host.trim().isNotEmpty() || remoteHost.trim().isNotEmpty())

    val endpoints: List<FlwEndpoint>
        get() {
            val list = mutableListOf<FlwEndpoint>()
            val lanRaw = host.trim()
            if (lanRaw.isNotEmpty()) {
                val parsed = FlwEndpoint.parse(lanRaw, FlwEndpointKind.LAN)
                if (parsed != null) {
                    list += if (!lanRaw.contains("://")) {
                        parsed.copy(
                            scheme = if (scheme == "https") "https" else "http",
                            port = port ?: parsed.port,
                        )
                    } else {
                        parsed
                    }
                }
            }
            val remoteRaw = remoteHost.trim()
            if (remoteRaw.isNotEmpty()) {
                val parsed = FlwEndpoint.parse(remoteRaw, FlwEndpointKind.REMOTE)
                if (parsed != null) {
                    list += if (!remoteRaw.contains("://")) {
                        parsed.copy(
                            scheme = if (remoteScheme == "http") "http" else "https",
                            port = remotePort ?: parsed.port,
                        )
                    } else {
                        parsed
                    }
                }
            }
            return list
        }

    companion object {
        const val PREFS_FILE = "FlutterSharedPreferences"
        const val PREFS_KEY = "flutter.flclash_wrt_connection"
        const val DEFAULT_HOST = "192.168.6.1"

        fun fromPrefs(prefs: SharedPreferences): FlwConnection =
            fromJson(prefs.getString(PREFS_KEY, null))

        fun fromJson(raw: String?): FlwConnection {
            if (raw.isNullOrEmpty()) {
                return FlwConnection(host = DEFAULT_HOST)
            }
            return try {
                val json = JsonParser.parseString(raw)
                if (!json.isJsonObject) return FlwConnection(host = DEFAULT_HOST)
                val obj = json.asJsonObject
                val host = obj.get("host")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    .ifEmpty { DEFAULT_HOST }
                val remoteHost = obj.get("remoteHost")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: obj.get("wanHost")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: ""
                val username = obj.get("username")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: "root"
                val password = obj.get("password")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: ""
                val scheme = obj.get("scheme")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: "http"
                val remoteScheme = obj.get("remoteScheme")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: "https"
                val port = obj.get("port")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asInt
                val remotePort = obj.get("remotePort")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asInt
                FlwConnection(
                    host = host,
                    remoteHost = remoteHost,
                    username = username,
                    password = password,
                    scheme = scheme,
                    port = port,
                    remoteScheme = remoteScheme,
                    remotePort = remotePort,
                )
            } catch (_: Exception) {
                FlwConnection(host = DEFAULT_HOST)
            }
        }
    }
}
