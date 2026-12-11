package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.connection.ConnectionMode
import io.github.edestuss.mkc_core.connection.canBeOnce
import io.github.edestuss.mkc_core.request.ReservedRoutes
import io.github.edestuss.mkc_core.request.displayName
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.milliseconds

class MkcEngine(
    val config: MkcConfig
) {
    private var connections: MutableList<Connection> = mutableListOf()
    private var codec: MkcCodec = MkcCodec(config.framerConfig)

    private val job = SupervisorJob()
    private val scope = CoroutineScope(
        job + Dispatchers.IO + CoroutineName("MKCEngine")
    )

    private fun openSocket(host: String, port: Int, proxy: Proxy?): Result<Connection> {
        val socket = Socket()
        val addr = InetSocketAddress(host, port)

        socket.tcpNoDelay = true
        socket.keepAlive = true

        socket.soTimeout = config.socketConnectTimeout

        try {
            socket.connect(
                addr,
                config.socketConnectTimeout
            )
        } catch (e: Exception) {
            runCatching {
                socket.close()
            }
            return Result.failure(e)
        }

        val connection = Connection(socket, codec, config.socketAwaitTimeout, scope, if (proxy != null) proxy else config.defaultProxy, addr)
        connections.add(connection)

        return Result.success(connection)
    }

    suspend fun once(host: String, port: Int, request: Request, proxy: Proxy? = null): Result<Response> {
        return withContext(Dispatchers.IO) {
            val foundConn: Connection? = connections.firstOrNull {
                (it.connectionMode.canBeOnce()) &&
                        it.targetAddress == InetSocketAddress(host, port) &&
                        (proxy == null || it.proxy == proxy) && it.socket.isConnected && !it.socket.isClosed
            }

            val connection: Connection = foundConn ?: openSocket(host, port, proxy).getOrThrow()

            connection.write(request)

            val response: Response? = withTimeoutOrNull(config.requestTimeout.milliseconds) { connection.getResponse(request.headers.reqId) }
            connection.changeMode(ConnectionMode.Once)

            if (response == null) {
                Result.failure(TimeoutException("Response waiting timeout"))
            } else {
                Result.success(response)
            }
        }
    }

    suspend fun registerChannel(host: String, port: Int, request: Request, proxy: Proxy? = null): Result<Response> {
        return withContext(Dispatchers.IO) {
            if (!request.route.contentEquals(ReservedRoutes.ChannelConnect.displayName().toByteArray()) || request.headers.opcode != RequestOpcode.ChannelConnect) {
                Result.failure<Response>(IllegalArgumentException("Request doesn't match channel connect requirements"))
            }
            val foundConn: Connection? = connections.firstOrNull {
                (it.connectionMode == ConnectionMode.Raw) &&
                        it.targetAddress == InetSocketAddress(host, port) &&
                        (proxy == null || it.proxy == proxy) && it.socket.isConnected && !it.socket.isClosed
            }
            val connection: Connection = foundConn ?: openSocket(host, port, proxy).getOrThrow()
            connection.write(request)

            val response: Response? = withTimeoutOrNull(config.requestTimeout.milliseconds) {connection.getResponse(request.headers.reqId)}
            if (response == null) {
                Result.failure(TimeoutException("Response waiting timeout"))
            } else if (response.headers.opcode == ResponseOpcode.ChannelConnected) {
                Result.success(response)
            } else {
                Result.failure(IOException("Cannot connect to channel: ${response.payload}"))
            }
        }
    }
}