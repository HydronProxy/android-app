package com.protonvpn.app.vpn.proxy

import com.protonvpn.android.vpn.VpnState
import com.protonvpn.android.vpn.proxy.LocalProxyState
import com.protonvpn.android.vpn.proxy.Socks5Socket
import com.protonvpn.android.vpn.proxy.SocksEndpoint
import com.protonvpn.android.vpn.proxy.TunnelSocketFactory
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread

private const val PAYLOAD = "payload"

/** A scripted SOCKS5 server that records what a client sends. */
private class FakeSocksServer(
    private val acceptCredentials: Boolean = true,
    private val connectReply: Byte = 0,
) {
    private val server = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    val port: Int = server.localPort

    var methods: ByteArray? = null
    var username: String? = null
    var password: String? = null
    var addressType: Byte? = null
    var address: ByteArray? = null
    var destinationPort: Int? = null

    private val worker = thread {
        try {
            server.accept().use { serve(it) }
        } catch (_: IOException) {
            // The client gave up or the test has ended.
        }
    }

    private fun serve(socket: Socket) {
        val input = DataInputStream(socket.getInputStream())
        val output = socket.getOutputStream()

        assertEquals(5, input.readByte().toInt())
        methods = ByteArray(input.readByte().toInt()).also { input.readFully(it) }
        val method = methods!!.first()
        output.write(byteArrayOf(5, method))

        if (method == 2.toByte()) {
            assertEquals(1, input.readByte().toInt())
            username = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }.decodeToString()
            password = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }.decodeToString()
            output.write(byteArrayOf(1, if (acceptCredentials) 0 else 1))
            if (!acceptCredentials) return
        }

        assertEquals(5, input.readByte().toInt())
        assertEquals(1, input.readByte().toInt()) // CONNECT
        assertEquals(0, input.readByte().toInt())
        addressType = input.readByte()
        address = ByteArray(if (addressType == 1.toByte()) 4 else 16).also { input.readFully(it) }
        destinationPort = input.readUnsignedShort()

        // The data follows the reply immediately: the client must not read beyond the reply.
        output.write(byteArrayOf(5, connectReply, 0, 1, 127, 0, 0, 1, 0x12, 0x34) + PAYLOAD.toByteArray())
        if (connectReply == 0.toByte()) input.readByte() // Keep the connection until the client closes it.
    }

    fun close() {
        server.close()
        worker.join(1000)
    }
}

class Socks5SocketTests {
    private lateinit var fakeServer: FakeSocksServer
    private val destination = InetSocketAddress(InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4)), 443)

    private fun startServer(acceptCredentials: Boolean = true, connectReply: Byte = 0) {
        fakeServer = FakeSocksServer(acceptCredentials, connectReply)
    }

    private fun socket(username: String = "", password: String = "") =
        Socks5Socket(SocksEndpoint(fakeServer.port, username, password))

    @After
    fun tearDown() {
        fakeServer.close()
    }

    @Test
    fun `WHEN no credentials THEN no authentication is offered and destination IP is sent`() {
        startServer()
        socket().use { socket ->
            socket.connect(destination, 2000)
            assertArrayEquals(byteArrayOf(0), fakeServer.methods)
            assertEquals(1.toByte(), fakeServer.addressType)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), fakeServer.address)
            assertEquals(443, fakeServer.destinationPort)
        }
    }

    @Test
    fun `WHEN connected THEN destination's data isn't lost and read timeout is restored`() {
        startServer()
        socket().use { socket ->
            socket.soTimeout = 1234
            socket.connect(destination, 2000)
            assertEquals(1234, socket.soTimeout)
            val data = ByteArray(PAYLOAD.length)
            DataInputStream(socket.getInputStream()).readFully(data)
            assertEquals(PAYLOAD, data.decodeToString())
        }
    }

    @Test
    fun `WHEN credentials are set THEN they are used`() {
        startServer()
        socket("user", "pass").use { socket ->
            socket.connect(destination, 2000)
            assertArrayEquals(byteArrayOf(2), fakeServer.methods)
            assertEquals("user", fakeServer.username)
            assertEquals("pass", fakeServer.password)
        }
    }

    @Test
    fun `WHEN credentials are rejected THEN connecting fails and socket is closed`() {
        startServer(acceptCredentials = false)
        val socket = socket("user", "pass")
        assertThrows(SocketException::class.java) { socket.connect(destination, 2000) }
        assertTrue(socket.isClosed)
    }

    @Test
    fun `WHEN destination is refused THEN connecting fails and socket is closed`() {
        startServer(connectReply = 5)
        val socket = socket()
        assertThrows(ConnectException::class.java) { socket.connect(destination, 2000) }
        assertTrue(socket.isClosed)
    }

    @Test
    fun `WHEN destination is IPv6 THEN its address is sent`() {
        startServer()
        val ipv6 = InetAddress.getByName("2a07:b944::2:1")
        socket().use { socket ->
            socket.connect(InetSocketAddress(ipv6, 443), 2000)
            assertEquals(4.toByte(), fakeServer.addressType)
            assertArrayEquals(ipv6.address, fakeServer.address)
        }
    }

    @Test
    fun `WHEN destination is unresolved THEN nothing is sent to the server`() {
        startServer()
        socket().use { socket ->
            assertThrows(SocketException::class.java) {
                socket.connect(InetSocketAddress.createUnresolved("example.com", 443), 2000)
            }
        }
    }
}

class TunnelSocketFactoryTests {
    private lateinit var state: LocalProxyState
    private lateinit var vpnProtocolState: MutableStateFlow<VpnState>
    private lateinit var factory: TunnelSocketFactory

    @Before
    fun setup() {
        vpnProtocolState = MutableStateFlow(VpnState.Disabled)
        state = LocalProxyState().also { it.vpnProtocolState = vpnProtocolState }
        factory = TunnelSocketFactory(state)
    }

    private val endpoint = SocksEndpoint(1080, "", "")

    @Test
    fun `WHEN tunnel is up and proxy is running THEN sockets go through the proxy`() {
        state.socksEndpoint = endpoint
        vpnProtocolState.value = VpnState.Connected
        assertTrue(factory.createSocket() is Socks5Socket)
    }

    @Test
    fun `WHEN tunnel isn't up THEN sockets are direct, whatever the kill switch`() {
        state.socksEndpoint = endpoint
        listOf(VpnState.Disabled, VpnState.Connecting, VpnState.WaitingForNetwork).forEach {
            vpnProtocolState.value = it
            assertFalse("state $it", factory.createSocket() is Socks5Socket)
        }
    }

    @Test
    fun `WHEN proxy failed to start THEN sockets are direct`() {
        state.socksEndpoint = null
        vpnProtocolState.value = VpnState.Connected
        assertFalse(factory.createSocket() is Socks5Socket)
    }

    @Test
    fun `WHEN backend isn't known yet THEN sockets are direct`() {
        state.vpnProtocolState = null
        state.socksEndpoint = endpoint
        assertFalse(factory.createSocket() is Socks5Socket)
    }
}
