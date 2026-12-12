package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.connection.ConnectionMode
import io.github.edestuss.mkc_core.request.ReservedRoutes
import io.github.edestuss.mkc_core.request.displayName
import io.github.edestuss.mkc_network.OnceConnection
import io.github.edestuss.mkc_network.connection.Connection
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import kotlin.collections.MutableList
import kotlin.time.Duration.Companion.milliseconds

class MkcEngine(
    val config: MkcConfig
) {
    private var onceConnections: MutableList<OnceConnection> = mutableListOf()
    private var channelConnections: MutableList<ChannelConnection> = mutableListOf()
    private var codec: MkcCodec = MkcCodec(config.framerConfig)
    private var channelCallbacks = ConcurrentHashMap<String, ChannelCallback>()

    private val job = SupervisorJob()
    private val scope = CoroutineScope(
        job + Dispatchers.IO + CoroutineName("MKCEngine")
    )

    fun registerChannelCallback(route: String, callback: ChannelCallback): Result<Unit> {
        val previous = channelCallbacks.putIfAbsent(route, callback)

        return if (previous == null) {
            Result.success(Unit)
        } else {
            Result.failure(
                IllegalArgumentException(
                    "Callback for route '$route' already exists"
                )
            )
        }
    }

    private suspend fun channelCallback(response: Response): Result<Unit> {
        val callback = channelCallbacks[response.route.decodeToString()] ?: return Result.failure(
            NoSuchMethodException("No such channel callback for this route"))
        try {
            callback.invoke(response)
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private fun openSocket(host: String, port: Int, mode: ConnectionMode, proxy: Proxy?): Result<Connection> {
        val socket = Socket()
        val addr = InetSocketAddress(host, port)

        socket.tcpNoDelay = true
        socket.keepAlive = true

        socket.soTimeout = config.socketConnectTimeout.toInt()

        try {
            socket.connect(
                addr,
                config.socketConnectTimeout.toInt()
            )
        } catch (e: Exception) {
            runCatching {
                socket.close()
            }
            return Result.failure(e)
        }
        if (mode == ConnectionMode.Once) {
            val connection = OnceConnection(
                socket,
                codec,
                config.socketAwaitTimeout,
                scope,
                if (proxy != null) proxy else config.defaultProxy,
                addr,
                config.requestTimeout,
            )
            onceConnections.add(connection)
            return Result.success(connection)
        } else {
            val connection = ChannelConnection(
                socket,
                codec,
                config.socketAwaitTimeout,
                scope,
                if (proxy != null) proxy else config.defaultProxy,
                addr,
                config.channelConnectTimeout,
                onChannelCallback = { response -> channelCallback(response) },
            )
            channelConnections.add(connection)
            return Result.success(connection)
        }
    }

    suspend fun once(host: String, port: Int, request: Request, proxy: Proxy? = null): Result<Response> {
        return withContext(Dispatchers.IO) {
            val foundConn: OnceConnection? = onceConnections.firstOrNull {
                        it.targetAddress == InetSocketAddress(host, port) &&
                        (proxy == null || it.proxy == proxy) && it.socket.isConnected && !it.socket.isClosed
            }

            val connection: OnceConnection =
                (foundConn ?: openSocket(host, port, ConnectionMode.Once, proxy).getOrThrow()) as OnceConnection

            connection.write(request)

            val response = connection.getResponse(request.headers.reqId)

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
            val connection: ChannelConnection = openSocket(host, port, ConnectionMode.Channel, proxy).getOrThrow() as ChannelConnection

            val response = connection.connect(request).getOrElse {
                return@withContext Result.failure(TimeoutException("Response waiting timeout"))
            }

            if (response.headers.opcode == ResponseOpcode.ChannelConnected) {
                Result.success(response)
            } else {
                Result.failure(IOException("Cannot connect to channel: ${response.payload.contentToString()}"))
            }
        }
    }

    suspend fun sendToChannel(host: String, port: Int, request: Request, proxy: Proxy? = null): Result<Unit> {
        return withContext(Dispatchers.IO) {
            if (request.headers.opcode != RequestOpcode.ChannelMessage) {
                Result.failure<Response>(IllegalArgumentException("Request opcode must be ChannelMessage"))
            }
            val connection: ChannelConnection? = channelConnections.firstOrNull {
                it.targetAddress == InetSocketAddress(host, port) &&
                        (proxy == null || it.proxy == proxy) && it.socket.isConnected && !it.socket.isClosed
            }

            if (connection == null) {
                Result.failure<Unit>(NoSuchElementException("Cannot find channel socket"))
            } else {
                connection.write(request)
                Result.success(Unit)
            }
        }
    }
}