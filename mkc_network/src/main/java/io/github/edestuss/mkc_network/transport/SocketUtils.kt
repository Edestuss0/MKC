package io.github.edestuss.mkc_network.transport

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlin.time.Duration

internal fun openTcpSocket(
    proxy: Proxy?,
): Socket {

    val socket = if (proxy == null) {
        Socket()
    } else {
        Socket(proxy)
    }

    socket.tcpNoDelay = true
    socket.keepAlive = true

    socket.soTimeout = 0

    return socket
}

internal fun connectTcpSocket(
    socket: Socket,
    host: String,
    port: Int,
    connectTimeout: Duration,
): Result<InetSocketAddress> {
    if (port <= 0 || port > 65535) {
        return Result.failure(IllegalArgumentException("Port must be in range from 1 to 65535"))
    }

    try {
        val timeout = connectTimeout.toSocketTimeoutMillis()
        val address = InetSocketAddress(host, port)
        socket.connect(
            address,
            timeout
        )
        return Result.success(address)
    } catch (e: Exception) {
        runCatching {
            socket.close()
        }
        return Result.failure(e)
    }
}

internal fun Duration.toSocketTimeoutMillis(): Int {
    require(isFinite()) {
        "Socket timeout must be finite"
    }

    require(isPositive()) {
        "Socket timeout must be positive"
    }

    val millis = inWholeMilliseconds

    require(millis in 1..Int.MAX_VALUE.toLong()) {
        "Socket timeout must be between 1 ms and Int.MAX_VALUE ms"
    }

    return millis.toInt()
}