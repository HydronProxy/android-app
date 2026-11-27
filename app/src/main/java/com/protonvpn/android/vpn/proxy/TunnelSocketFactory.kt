package com.protonvpn.android.vpn.proxy

import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.SocketFactory

/**
 * Sends the app's own API traffic through the tunnel while it's up. Without a VpnService nothing routes the app's
 * sockets into the tunnel, so they connect through the local SOCKS5 server like client apps do.
 *
 * It's a socket factory rather than an OkHttp proxy because OkHttp passes hostnames to SOCKS proxies and our server
 * only accepts IPs. With a socket factory OkHttp resolves the name first, using VpnDns.
 */
@Singleton
class TunnelSocketFactory @Inject constructor(
    private val state: LocalProxyState,
) : SocketFactory() {

    override fun createSocket(): Socket {
        val endpoint = state.socksEndpoint
        return if (endpoint != null && state.isTunnelUp) Socks5Socket(endpoint) else Socket()
    }

    // OkHttp only uses createSocket() above.
    override fun createSocket(host: String, port: Int): Socket =
        connectedSocket(InetSocketAddress(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        connectedSocket(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))

    override fun createSocket(host: InetAddress, port: Int): Socket =
        connectedSocket(InetSocketAddress(host, port))

    override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int): Socket =
        connectedSocket(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))

    private fun connectedSocket(remote: InetSocketAddress, local: InetSocketAddress? = null): Socket =
        createSocket().apply {
            if (local != null) bind(local)
            connect(remote)
        }
}

// A socket connected through a SOCKS5 server on localhost, using only IP destinations (RFC 1928 and RFC 1929).
class Socks5Socket(private val server: SocksEndpoint) : Socket() {

    override fun connect(endpoint: SocketAddress, timeout: Int) {
        val destination = endpoint as? InetSocketAddress
        val destinationIp = destination?.address ?: throw SocketException("Expected a resolved address: $endpoint")

        // Not InetAddress.getLoopbackAddress(), which can be ::1. The server only listens on IPv4.
        super.connect(InetSocketAddress(InetAddress.getByAddress(LOCALHOST), server.port), timeout)
        val originalReadTimeout = soTimeout
        try {
            soTimeout = timeout
            authenticate()
            sendConnect(destinationIp, destination.port)
            soTimeout = originalReadTimeout
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    private fun authenticate() {
        val output = getOutputStream()
        val input = getInputStream()
        val useCredentials = server.username.isNotEmpty() || server.password.isNotEmpty()
        val method = if (useCredentials) METHOD_USER_PASS else METHOD_NONE
        output.write(byteArrayOf(VERSION, 1, method))

        val reply = input.readExactly(2)
        if (reply[0] != VERSION || reply[1] != method) throw SocketException("SOCKS5 server refused authentication")

        if (useCredentials) {
            val username = server.username.toByteArray()
            val password = server.password.toByteArray()
            output.write(
                byteArrayOf(AUTH_VERSION, username.size.toByte()) + username + password.size.toByte() + password
            )
            if (input.readExactly(2)[1] != AUTH_SUCCESS) throw SocketException("SOCKS5 credentials rejected")
        }
    }

    private fun sendConnect(ip: InetAddress, port: Int) {
        val output = getOutputStream()
        val input = getInputStream()
        val addressType = if (ip is Inet4Address) ADDRESS_IPV4 else ADDRESS_IPV6
        output.write(
            byteArrayOf(VERSION, COMMAND_CONNECT, 0, addressType) + ip.address +
                byteArrayOf((port shr 8).toByte(), port.toByte())
        )

        val reply = input.readExactly(4)
        if (reply[1] != REPLY_SUCCESS) throw ConnectException("SOCKS5 connect failed, reply ${reply[1]}")
        // Skip the bound address and port. Reading any further would swallow the destination's data.
        val addressLength = when (reply[3]) {
            ADDRESS_IPV4 -> 4
            ADDRESS_IPV6 -> 16
            ADDRESS_DOMAIN -> input.readExactly(1)[0].toInt() and 0xff
            else -> throw SocketException("Unexpected SOCKS5 address type: ${reply[3]}")
        }
        input.readExactly(addressLength + 2)
    }

    private fun InputStream.readExactly(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = read(bytes, offset, count - offset)
            if (read < 0) throw SocketException("SOCKS5 server closed the connection")
            offset += read
        }
        return bytes
    }

    private companion object {
        val LOCALHOST = byteArrayOf(127, 0, 0, 1)

        const val VERSION: Byte = 5
        const val METHOD_NONE: Byte = 0
        const val METHOD_USER_PASS: Byte = 2
        const val AUTH_VERSION: Byte = 1
        const val AUTH_SUCCESS: Byte = 0
        const val COMMAND_CONNECT: Byte = 1
        const val REPLY_SUCCESS: Byte = 0
        const val ADDRESS_IPV4: Byte = 1
        const val ADDRESS_DOMAIN: Byte = 3
        const val ADDRESS_IPV6: Byte = 4
    }
}
