package io.github.edestuss.mkc_network.transport

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlin.time.Duration
import kotlin.time.DurationUnit

internal fun openTcpSocket(
    host: String,
    port: Int,
    proxy: Proxy?,
    connectTimeout: Duration
): Result<Pair<Socket, InetSocketAddress>> {
    if (port <= 0 || port > 65535) {
        return Result.failure(IllegalArgumentException("Port must be in range from 1 to 65535"))
    }
    val socket = if (proxy == null) {
        Socket()
    } else {
        Socket(proxy)
    }
    val address = InetSocketAddress(host, port)

    socket.tcpNoDelay = true
    socket.keepAlive = true

    socket.soTimeout = 0

    try {
        socket.connect(
            address,
            connectTimeout.toInt(DurationUnit.MILLISECONDS)
        )
    } catch (e: Exception) {
        runCatching {
            socket.close()
        }
        return Result.failure(e)
    }
    return Result.success(socket to address)
}