package com.follow.clash.wrt

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class FlwException(message: String, val code: Any? = null) : Exception(message)

fun interface UbusTransport {
    fun post(url: String, jsonBody: String): String
}

data class FlwStatus(
    val online: Boolean,
    val mode: String = "smart",
    val boot: Boolean = false,
    val version: String? = null,
    val up: Long = 0,
    val down: Long = 0,
    val count: Int = 0,
    val healthText: String? = null,
    val iface: String? = null,
    val devices: String? = null,
    val scope: String? = null,
    val autoheal: Boolean? = null,
    val interval: Int? = null,
    val daily: Boolean = true,
    val retryInterval: String = "recommend",
    val dailyHour: Int = 4,
    val dailyMinute: Int = 17,
    val gameWatch: Boolean = true,
    val gameHold: Int = 20,
    val quiet: Boolean = false,
    val quietStart: String = "19:00",
    val quietEnd: String = "23:00",
    val stallWatch: Boolean = true,
    val stallMinutes: Int = 30,
) {
    val modeLabel: String
        get() = when (mode) {
            "smart" -> "智能自适应"
            "rule" -> "订阅原规则"
            "global" -> "全局代理"
            "direct" -> "全部直连"
            else -> mode
        }

    companion object {
        fun fromJson(raw: JsonObject): FlwStatus {
            val health = raw.get("health")?.takeIf { it.isJsonObject }?.asJsonObject
            return FlwStatus(
                online = raw.bool("online"),
                mode = raw.str("mode") ?: "smart",
                boot = raw.bool("boot"),
                version = raw.str("version"),
                up = raw.long("up"),
                down = raw.long("down"),
                count = raw.int("count"),
                healthText = health?.str("text"),
                iface = raw.str("iface"),
                devices = raw.str("devices"),
                scope = raw.str("scope"),
                autoheal = raw.boolOrNull("autoheal"),
                interval = raw.intOrNull("interval"),
                daily = raw.bool("daily", default = true),
                retryInterval = raw.str("retry_interval") ?: "recommend",
                dailyHour = raw.intOrNull("daily_hour") ?: 4,
                dailyMinute = raw.intOrNull("daily_minute") ?: 17,
                gameWatch = raw.bool("game_watch", default = true),
                gameHold = raw.intOrNull("game_hold") ?: 20,
                quiet = raw.bool("quiet"),
                quietStart = raw.str("quiet_start") ?: "19:00",
                quietEnd = raw.str("quiet_end") ?: "23:00",
                stallWatch = raw.bool("stall_watch", default = true),
                stallMinutes = raw.intOrNull("stall_minutes") ?: 30,
            )
        }

        private fun JsonObject.bool(key: String, default: Boolean = false): Boolean {
            val v = get(key) ?: return default
            return if (v.isJsonPrimitive && v.asJsonPrimitive.isBoolean) v.asBoolean else default
        }

        private fun JsonObject.boolOrNull(key: String): Boolean? {
            val v = get(key) ?: return null
            return if (v.isJsonPrimitive && v.asJsonPrimitive.isBoolean) v.asBoolean else null
        }

        private fun JsonObject.str(key: String): String? {
            val v = get(key) ?: return null
            return if (v.isJsonPrimitive && !v.isJsonNull) v.asString else null
        }

        private fun JsonObject.long(key: String): Long {
            val v = get(key) ?: return 0L
            return if (v.isJsonPrimitive && v.asJsonPrimitive.isNumber) v.asLong else 0L
        }

        private fun JsonObject.int(key: String): Int = long(key).toInt()

        private fun JsonObject.intOrNull(key: String): Int? {
            val v = get(key) ?: return null
            return if (v.isJsonPrimitive && v.asJsonPrimitive.isNumber) v.asInt else null
        }
    }
}

class FlwClient(
    private val connection: FlwConnection,
    private val endpoint: FlwEndpoint,
    private val transport: UbusTransport = HttpUbusTransport(
        connectTimeoutMs = if (
            endpoint.kind == FlwEndpointKind.LAN &&
            connection.remoteHost.trim().isNotEmpty()
        ) {
            4_000
        } else {
            12_000
        },
    ),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    val via: FlwEndpointKind get() = endpoint.kind

    private var sessionId: String? = null
    private var expiresAtMs: Long = 0

    fun status(): FlwStatus {
        return FlwStatus.fromJson(manage("status"))
    }

    fun toggle(): FlwStatus {
        val before = status()
        return setOnline(!before.online, known = before)
    }

    fun setOnline(wantOnline: Boolean, known: FlwStatus? = null): FlwStatus {
        val before = known ?: status()
        if (before.online == wantOnline) return before
        val op = if (wantOnline) "start" else "stop"
        // start/stop often rewrites routing and drops this HTTP socket.
        // The in-app Dart client usually finishes on LAN before that happens;
        // the QS tile (often 外网) sees a read timeout even though the op applied.
        val applyDropped = try {
            manage(op)
            false
        } catch (e: FlwException) {
            if (!isTransientLinkError(e)) throw e
            true
        }
        if (!applyDropped) {
            try {
                return status()
            } catch (e: FlwException) {
                if (!isTransientLinkError(e)) throw e
            }
        }
        return confirmAfterApply(wantOnline)
    }

    fun setBoot(on: Boolean): FlwStatus {
        manage(
            "boot",
            JsonObject().apply { addProperty("on", on) },
        )
        return status()
    }

    fun setMode(mode: String): FlwStatus {
        val cur = status()
        manage(
            "save",
            JsonObject().apply {
                addProperty("mode", mode)
                addProperty("iface", cur.iface ?: "br-lan")
                addProperty("devices", cur.devices.orEmpty())
                addProperty("scope", cur.scope ?: "all")
                addProperty("daily", cur.daily)
                addProperty("autoheal", cur.autoheal ?: true)
                addProperty("interval", cur.interval ?: 600)
                addProperty("retry_interval", cur.retryInterval)
                addProperty("daily_hour", cur.dailyHour)
                addProperty("daily_minute", cur.dailyMinute)
                addProperty("game_watch", cur.gameWatch)
                addProperty("game_hold", cur.gameHold)
                addProperty("quiet", cur.quiet)
                addProperty("quiet_start", cur.quietStart)
                addProperty("quiet_end", cur.quietEnd)
                addProperty("stall_watch", cur.stallWatch)
                addProperty("stall_minutes", cur.stallMinutes)
                addProperty("boot", cur.boot)
            },
        )
        return status()
    }

    private fun confirmAfterApply(wantOnline: Boolean): FlwStatus {
        repeat(3) { attempt ->
            if (attempt > 0) {
                try {
                    Thread.sleep(600L * attempt)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            try {
                // Session/TCP is frequently dead after start/stop — log in again.
                sessionId = null
                expiresAtMs = 0
                return status()
            } catch (e: FlwException) {
                if (!isTransientLinkError(e)) throw e
            }
        }
        return FlwStatus(online = wantOnline)
    }

    private fun isTransientLinkError(error: FlwException): Boolean {
        val msg = humanizeMessage(error.message.orEmpty())
        return msg == "连接超时" ||
            msg == "连接中断" ||
            msg == "无法连接" ||
            msg.startsWith("HTTP ")
    }

    private fun manage(op: String, data: JsonObject = JsonObject()): JsonObject {
        return withSession {
            val payload = call(
                "flw",
                "manage",
                JsonObject().apply {
                    addProperty("op", op)
                    addProperty("data", data.toString())
                },
            )
            if (payload.has("error") && !payload.get("error").isJsonNull) {
                throw FlwException(payload.get("error").toString())
            }
            val result = payload.get("result")
            when {
                result == null || result.isJsonNull -> JsonObject()
                result.isJsonObject -> result.asJsonObject
                else -> JsonObject()
            }
        }
    }

    private fun <T> withSession(fn: () -> T): T {
        login()
        return try {
            fn()
        } catch (e: FlwException) {
            if (e.code == 6) {
                login(force = true)
                fn()
            } else {
                throw e
            }
        }
    }

    fun login(force: Boolean = false) {
        val now = nowMs()
        if (!force && sessionId != null && now < expiresAtMs - 15_000) {
            return
        }
        val info = call(
            "session",
            "login",
            JsonObject().apply {
                addProperty("username", connection.username)
                addProperty("password", connection.password)
            },
            sessionId = ANON_SESSION,
        )
        val sid = info.get("ubus_rpc_session")?.takeIf { it.isJsonPrimitive }?.asString
        if (sid.isNullOrEmpty()) {
            throw FlwException("登录失败：用户名或密码错误")
        }
        sessionId = sid
        val ttl = info.get("timeout")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asInt ?: 300
        expiresAtMs = now + ttl * 1000L
    }

    private fun call(
        obj: String,
        method: String,
        params: JsonObject,
        sessionId: String? = null,
    ): JsonObject {
        val body = JsonObject().apply {
            addProperty("jsonrpc", "2.0")
            addProperty("id", nowMs())
            addProperty("method", "call")
            add(
                "params",
                JsonArray().apply {
                    add(sessionId ?: this@FlwClient.sessionId ?: ANON_SESSION)
                    add(obj)
                    add(method)
                    add(params)
                },
            )
        }
        val text = synchronized(httpLock) {
            transport.post(endpoint.ubusUrl, body.toString())
        }
        val data = try {
            JsonParser.parseString(text)
        } catch (_: Exception) {
            throw FlwException("无效的 ubus 响应")
        }
        if (!data.isJsonObject) {
            throw FlwException("无效的 ubus 响应")
        }
        val root = data.asJsonObject
        if (root.has("error") && !root.get("error").isJsonNull) {
            val err = root.get("error")
            val message = if (err.isJsonObject) {
                err.asJsonObject.get("message")?.asString ?: err.toString()
            } else {
                err.toString()
            }
            val code = if (err.isJsonObject) err.asJsonObject.get("code") else null
            throw FlwException(message, code = code)
        }
        val result = root.get("result")
        if (result == null || !result.isJsonArray || result.asJsonArray.size() == 0) {
            throw FlwException("无效的 ubus 结果")
        }
        val status = result.asJsonArray[0]
        val statusCode = if (status.isJsonPrimitive && status.asJsonPrimitive.isNumber) {
            status.asInt
        } else {
            -1
        }
        if (statusCode != 0) {
            throw FlwException("ubus 状态码 $statusCode", code = statusCode)
        }
        if (result.asJsonArray.size() < 2) {
            return JsonObject()
        }
        val payload = result.asJsonArray[1]
        return if (payload.isJsonObject) payload.asJsonObject else JsonObject()
    }

    companion object {
        private const val ANON_SESSION = "00000000000000000000000000000000"
        private val httpLock = Any()

        fun connect(
            settings: FlwConnection,
            skipLan: Boolean = false,
            transportFactory: (FlwEndpoint) -> UbusTransport = { endpoint ->
                defaultTransport(settings, endpoint)
            },
            nowMs: () -> Long = { System.currentTimeMillis() },
        ): FlwClient {
            var endpoints = settings.endpoints
            if (skipLan && endpoints.any { it.kind == FlwEndpointKind.REMOTE }) {
                endpoints = endpoints.filter { it.kind != FlwEndpointKind.LAN }
            }
            if (endpoints.isEmpty()) {
                throw FlwException("请填写内网或外网路由器地址")
            }
            val errors = mutableListOf<String>()
            for (endpoint in endpoints) {
                val client = FlwClient(
                    connection = settings,
                    endpoint = endpoint,
                    transport = transportFactory(endpoint),
                    nowMs = nowMs,
                )
                try {
                    client.login()
                    return client
                } catch (e: FlwException) {
                    errors += "${endpoint.label}：${e.message}"
                } catch (e: Exception) {
                    errors += "${endpoint.label}：${humanizeNetworkError(e)}"
                }
            }
            throw FlwException(errors.joinToString("；"))
        }

        fun defaultTransport(settings: FlwConnection, endpoint: FlwEndpoint): UbusTransport {
            val lanFastFail =
                endpoint.kind == FlwEndpointKind.LAN &&
                    settings.remoteHost.trim().isNotEmpty()
            // Short connect timeout only for LAN probe; keep a long read timeout —
            // flw.manage start/stop can outlive a quick login.
            return HttpUbusTransport(
                connectTimeoutMs = if (lanFastFail) 3_000 else 12_000,
                // start/stop may never return a body once the router cuts the link;
                // fail fast and let toggle() treat that as applied.
                readTimeoutMs = if (lanFastFail) 8_000 else 12_000,
            )
        }

        fun humanizeNetworkError(error: Throwable): String {
            when (error) {
                is FlwException -> {
                    val msg = error.message?.trim().orEmpty()
                    return if (msg.isEmpty()) "操作失败" else humanizeMessage(msg)
                }
                is SocketTimeoutException, is InterruptedIOException -> return "连接超时"
                is ConnectException -> return "无法连接"
                is SocketException -> return humanizeMessage(error.message.orEmpty().ifEmpty { "连接中断" })
            }
            return humanizeMessage(error.message?.trim().orEmpty().ifEmpty { "网络错误" })
        }

        fun humanizeMessage(message: String): String {
            val msg = message.trim()
            val lower = msg.lowercase()
            return when {
                msg.isEmpty() -> "网络错误"
                lower == "timeout" || lower.contains("timed out") || lower.contains("timeout") ->
                    "连接超时"
                lower.contains("connection abort") ||
                    lower.contains("connection reset") ||
                    lower.contains("broken pipe") ||
                    lower.contains("econnreset") ||
                    lower.contains("econnaborted") ||
                    lower.contains("software caused") ->
                    "连接中断"
                else -> msg
            }
        }
    }
}

class HttpUbusTransport(
    private val connectTimeoutMs: Int = 12_000,
    private val readTimeoutMs: Int = 20_000,
) : UbusTransport {
    override fun post(url: String, jsonBody: String): String {
        val conn = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            if (conn is HttpsURLConnection) {
                conn.sslSocketFactory = trustAllContext.socketFactory
                conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
            }
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            try {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream =
                    if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val text = stream?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
                if (code !in 200..299) {
                    throw FlwException("HTTP $code")
                }
                return text
            } catch (e: FlwException) {
                throw e
            } catch (e: IOException) {
                throw FlwException(FlwClient.humanizeNetworkError(e))
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private val trustAllContext: SSLContext by lazy {
            val trustAll = arrayOf<TrustManager>(
                object : X509TrustManager {
                    @Suppress("TrustAllX509TrustManager")
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                    @Suppress("TrustAllX509TrustManager")
                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                },
            )
            SSLContext.getInstance("TLS").apply {
                init(null, trustAll, SecureRandom())
            }
        }
    }
}
