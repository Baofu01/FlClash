package com.follow.clash.wrt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlwClientTest {
    @Test
    fun fromJsonUsesLanAndRemote() {
        val saved = FlwConnection.fromJson(
            """{"host":"192.168.6.1","remoteHost":"router.example.com","username":"root","password":"pw","scheme":"http","remoteScheme":"https","port":80}""",
        )
        assertEquals("192.168.6.1", saved.host)
        assertEquals("router.example.com", saved.remoteHost)
        assertEquals(2, saved.endpoints.size)
        assertEquals("http://192.168.6.1:80/ubus", saved.endpoints[0].ubusUrl)
        assertEquals("https://router.example.com:443/ubus", saved.endpoints[1].ubusUrl)
        assertTrue(saved.isConfigured)
    }

    @Test
    fun parseRemoteUrl() {
        // android.net.Uri is not mocked on JVM unit tests; host:port form still works.
        val ep = FlwEndpoint.parse("abc.trycloudflare.com", FlwEndpointKind.REMOTE)!!
        assertEquals("abc.trycloudflare.com", ep.host)
        assertEquals("https", ep.scheme)
        assertEquals("https://abc.trycloudflare.com:443/ubus", ep.ubusUrl)
    }

    @Test
    fun connectFallsBackToRemoteWhenLanFails() {
        val settings = FlwConnection(
            host = "192.168.6.1",
            remoteHost = "router.example.com",
            password = "pw",
        )
        val transport = object : UbusTransport {
            var calls = 0
            override fun post(url: String, jsonBody: String): String {
                calls++
                if (url.contains("192.168.6.1")) {
                    throw FlwException("连接超时")
                }
                return if (jsonBody.contains("\"login\"")) {
                    """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sid","timeout":300}]}"""
                } else {
                    manageOk(online = true)
                }
            }
        }
        val client = FlwClient.connect(settings, transportFactory = { transport }) { 1_000L }
        assertEquals(FlwEndpointKind.REMOTE, client.via)
        assertTrue(client.status().online)
        assertTrue(transport.calls >= 2)
    }

    @Test
    fun statusReadsOnlineFromManagePayload() {
        val endpoint = FlwEndpoint(host = "192.168.6.1")
        val transport = ScriptedTransport(
            loginOk(),
            manageOk(online = true),
        )
        val client = FlwClient(
            FlwConnection(host = "192.168.6.1", password = "pw"),
            endpoint,
            transport,
        ) { 1_000L }
        assertTrue(client.status().online)
        assertEquals(2, transport.bodies.size)
    }

    @Test
    fun statusParsesModeBootAndTraffic() {
        val endpoint = FlwEndpoint(host = "192.168.6.1")
        val transport = ScriptedTransport(
            loginOk(),
            """{"jsonrpc":"2.0","id":1,"result":[0,{"result":{"online":true,"mode":"global","boot":true,"version":"1.2","up":2048,"down":4096,"count":3,"health":{"text":"正常"}},"error":null}]}""",
        )
        val status = FlwClient(
            FlwConnection(host = "192.168.6.1", password = "pw"),
            endpoint,
            transport,
        ) { 1_000L }.status()
        assertTrue(status.online)
        assertEquals("global", status.mode)
        assertEquals("全局代理", status.modeLabel)
        assertTrue(status.boot)
        assertEquals("1.2", status.version)
        assertEquals(2048L, status.up)
        assertEquals(4096L, status.down)
        assertEquals(3, status.count)
        assertEquals("正常", status.healthText)
    }

    @Test
    fun setBootAndSetModeSendManageOps() {
        val endpoint = FlwEndpoint(host = "192.168.6.1")
        val transport = ScriptedTransport(
            loginOk(),
            manageOk(online = true, mode = "smart", boot = false),
            manageOk(online = true, mode = "smart", boot = true),
            manageOk(online = true, mode = "smart", boot = true),
            manageOk(online = true, mode = "rule", boot = true),
            manageOk(online = true, mode = "rule", boot = true),
        )
        val client = FlwClient(
            FlwConnection(host = "192.168.6.1", password = "pw"),
            endpoint,
            transport,
        ) { 1_000L }
        assertTrue(client.setBoot(true).boot)
        assertTrue(transport.bodies[1].contains("\"boot\""))
        assertEquals("rule", client.setMode("rule").mode)
        assertTrue(transport.bodies[4].contains("\"save\""))
        assertTrue(transport.bodies[4].contains("rule"))
    }

    @Test
    fun humanizeTimeoutMessage() {
        assertEquals("连接超时", FlwClient.humanizeMessage("timeout"))
        assertEquals("连接超时", FlwClient.humanizeNetworkError(java.net.SocketTimeoutException("timeout")))
        assertEquals(
            "连接中断",
            FlwClient.humanizeMessage("Software caused connection abort"),
        )
        assertEquals(
            "连接中断",
            FlwClient.humanizeNetworkError(java.net.SocketException("Software caused connection abort")),
        )
    }

    @Test
    fun toggleTreatsConnectionAbortAsApplied() {
        val endpoint = FlwEndpoint(host = "192.168.6.1")
        val transport = object : UbusTransport {
            var n = 0
            override fun post(url: String, jsonBody: String): String {
                n++
                return when {
                    jsonBody.contains("\"login\"") ->
                        """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sid","timeout":300}]}"""
                    jsonBody.contains("\"status\"") && n <= 3 ->
                        manageOk(online = false)
                    jsonBody.contains("\"start\"") ->
                        throw FlwException("Software caused connection abort")
                    else -> manageOk(online = true)
                }
            }
        }
        val status = FlwClient(
            FlwConnection(host = "192.168.6.1", password = "pw"),
            endpoint,
            transport,
        ) { 1_000L }.toggle()
        assertTrue(status.online)
    }

    @Test
    fun connectSkipLanUsesRemoteOnly() {
        val settings = FlwConnection(
            host = "192.168.6.1",
            remoteHost = "router.example.com",
            password = "pw",
        )
        val transport = object : UbusTransport {
            override fun post(url: String, jsonBody: String): String {
                assertTrue(url.contains("router.example.com"))
                return if (jsonBody.contains("\"login\"")) {
                    """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sid","timeout":300}]}"""
                } else {
                    manageOk(online = true)
                }
            }
        }
        val client = FlwClient.connect(
            settings,
            skipLan = true,
            transportFactory = { transport },
        ) { 1_000L }
        assertEquals(FlwEndpointKind.REMOTE, client.via)
    }

    @Test
    fun toggleTreatsStartTimeoutAsApplied() {
        val endpoint = FlwEndpoint(host = "192.168.6.1")
        val transport = object : UbusTransport {
            var n = 0
            override fun post(url: String, jsonBody: String): String {
                n++
                return when {
                    jsonBody.contains("\"login\"") ->
                        """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sid","timeout":300}]}"""
                    jsonBody.contains("\"status\"") && n <= 3 ->
                        manageOk(online = false)
                    jsonBody.contains("\"start\"") ->
                        throw FlwException("连接超时")
                    else -> manageOk(online = true)
                }
            }
        }
        val status = FlwClient(
            FlwConnection(host = "192.168.6.1", password = "pw"),
            endpoint,
            transport,
        ) { 1_000L }.toggle()
        assertTrue(status.online)
    }

    @Test
    fun toggleStartsWhenOfflineAndStopsWhenOnline() {
        val endpoint = FlwEndpoint(host = "192.168.6.1")
        val start = ScriptedTransport(
            loginOk(),
            manageOk(online = false),
            manageOk(online = false),
            manageOk(online = true),
        )
        assertTrue(
            FlwClient(
                FlwConnection(host = "192.168.6.1", password = "pw"),
                endpoint,
                start,
            ) { 1_000L }.toggle().online,
        )
        assertTrue(start.bodies[2].contains("\"start\""))

        val stop = ScriptedTransport(
            loginOk(),
            manageOk(online = true),
            manageOk(online = true),
            manageOk(online = false),
        )
        assertFalse(
            FlwClient(
                FlwConnection(host = "192.168.6.1", password = "pw"),
                endpoint,
                stop,
            ) { 1_000L }.toggle().online,
        )
        assertTrue(stop.bodies[2].contains("\"stop\""))
    }

    private fun loginOk() =
        """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sid","timeout":300}]}"""

    private fun manageOk(
        online: Boolean,
        mode: String = "smart",
        boot: Boolean = false,
    ) =
        """{"jsonrpc":"2.0","id":1,"result":[0,{"result":{"online":$online,"mode":"$mode","boot":$boot},"error":null}]}"""

    private class ScriptedTransport(vararg responses: String) : UbusTransport {
        val bodies = mutableListOf<String>()
        private val queue = ArrayDeque(responses.toList())
        override fun post(url: String, jsonBody: String): String {
            bodies += jsonBody
            return queue.removeFirst()
        }
    }
}
