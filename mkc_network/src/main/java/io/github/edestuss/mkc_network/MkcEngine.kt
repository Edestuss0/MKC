package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.request.ReservedRoutes
import io.github.edestuss.mkc_core.request.displayName
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private enum class EngineState {
    Running, Closing, Closed
}

class MkcEngine(
    val config: MkcConfig
) : AutoCloseable {
    private var onceConnections: MutableList<OnceConnection> = mutableListOf()
    private var channelConnections = ConcurrentHashMap<Int, ChannelConnection>()
    private var codec: MkcCodec = MkcCodec(config.framerConfig)
    private var channelCallbacks = ConcurrentHashMap<String, ChannelCallback>()

    private val job = SupervisorJob()
    private val scope = CoroutineScope(
        job + Dispatchers.IO + CoroutineName("MKCEngine")
    )
    private val channelCounter = AtomicInteger(1)
    private val engineState = AtomicReference(EngineState.Running)
    private val codecChannel = Channel<MkcFramerConfig>(Channel.UNLIMITED)

    fun changeConfig(config: MkcFramerConfig) {
        scope.launch {
            codecChannel.send(config)
        }
    }

    fun registerChannelCallback(route: String, callback: ChannelCallback): Result<Unit> {
        if (engineState.get() != EngineState.Running) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }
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
        if (engineState.get() != EngineState.Running) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }
        val callback = channelCallbacks[response.route.decodeToString()] ?: return Result.failure(
            NoSuchMethodException("No such channel callback for this route"))
        try {
            callback.invoke(response)
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private fun openOnceSocket(host: String, port: Int, proxy: Proxy?): Result<OnceConnection> {
        if (engineState.get() != EngineState.Running) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }
        val effectiveProxy = proxy ?: config.defaultProxy

        val socket = if (effectiveProxy != null) {
            Socket(effectiveProxy)
        } else {
            Socket()
        }
        val addr = InetSocketAddress(host, port)

        socket.tcpNoDelay = true
        socket.keepAlive = true

        socket.soTimeout = 0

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

        val connection = OnceConnection(
            socket,
            codec,
            config.socketAwaitTimeout,
            scope,
            proxy ?: config.defaultProxy,
            addr,
            codecChannel,
            { onceConnections.remove(it) },
            config.requestTimeout,
            config.maxPendingRequestsPerConnection
        )
        onceConnections.add(connection)
        return Result.success(connection)
    }

    suspend fun once(host: String, port: Int, request: Request, proxy: Proxy? = null): Result<Response> {
        return withContext(Dispatchers.IO) {
            if (engineState.get() != EngineState.Running) {
                return@withContext Result.failure(IllegalStateException("Engine isn't running"))
            }
            if (request.headers.opcode != RequestOpcode.Once) {
                return@withContext Result.failure(IllegalArgumentException("Request opcode must be Once"))
            }
            val foundConn: OnceConnection? = onceConnections.firstOrNull {
                        it.targetAddress == InetSocketAddress(host, port) &&
                        (proxy == null || it.proxy == proxy) && it.socket.isConnected && !it.socket.isClosed
            }

            val connection: OnceConnection =
                (foundConn ?: openOnceSocket(
                    host,
                    port,
                    proxy
                ).getOrElse { return@withContext Result.failure(it) })

            val response = connection.request(request).onFailure {
                connection.close()
                onceConnections.remove(connection)
            }
            return@withContext response
        }
    }

    suspend fun registerChannel(
        host: String,
        port: Int,
        request: Request,
        proxy: Proxy? = null
    ): Result<Pair<Response, Int>> {
        return withContext(Dispatchers.IO) {
            if (engineState.get() != EngineState.Running) {
                return@withContext Result.failure(IllegalStateException("Engine isn't running"))
            }
            if (!request.route.contentEquals(ReservedRoutes.ChannelConnect.displayName().toByteArray()) || request.headers.opcode != RequestOpcode.ChannelConnect) {
                return@withContext Result.failure(IllegalArgumentException("Request doesn't match channel connect requirements"))
            }
            val effectiveProxy = proxy ?: config.defaultProxy

            val socket = if (effectiveProxy != null) {
                Socket(effectiveProxy)
            } else {
                Socket()
            }
            val addr = InetSocketAddress(host, port)

            socket.tcpNoDelay = true
            socket.keepAlive = true

            socket.soTimeout = 0

            try {
                socket.connect(
                    addr,
                    config.socketConnectTimeout.toInt()
                )
            } catch (e: Exception) {
                runCatching {
                    socket.close()
                }
                return@withContext Result.failure(e)
            }

            val id = channelCounter.incrementAndGet()
            val connection = ChannelConnection(
                socket,
                codec,
                config.channelSocketAwaitTimeout,
                scope,
                proxy ?: config.defaultProxy,
                addr,
                codecChannel,
                { channelConnections.remove(it.id, it) },
                config.channelConnectTimeout,
                onChannelCallback = { response -> channelCallback(response) },
                id,
                config.maxChannelHandlersInflight,
                { res, e ->
                    e.printStackTrace()
                }
            )

            val response = connection.connect(request).getOrElse {
                connection.close()
                channelConnections.remove(connection.id)
                return@withContext Result.failure(it)
            }

            if (response.headers.opcode == ResponseOpcode.ChannelConnected) {
                channelConnections.put(id, connection)
                return@withContext Result.success(response to connection.id)
            } else {
                connection.close()
                channelConnections.remove(connection.id)
                return@withContext Result.failure(IOException("Cannot connect to channel: ${response.payload.contentToString()}"))
            }
        }
    }

    suspend fun sendToChannel(request: Request, id: Int): Result<Unit> {
        return withContext(Dispatchers.IO) {
            if (engineState.get() != EngineState.Running) {
                return@withContext Result.failure(IllegalStateException("Engine isn't running"))
            }
            if (request.headers.opcode != RequestOpcode.ChannelMessage) {
                return@withContext Result.failure(IllegalArgumentException("Request opcode must be ChannelMessage"))
            }
            val connection = channelConnections[id]

            if (connection == null) {
                return@withContext Result.failure(NoSuchElementException("Cannot find channel socket"))
            } else {
                connection.send(request).onFailure {
                    return@withContext Result.failure(it)
                }
                return@withContext Result.success(Unit)
            }
        }
    }

    override fun close() {
        if (!engineState.compareAndSet(EngineState.Running, EngineState.Closing)) {
            return
        }
        channelConnections.forEach { it.value.close() }
        onceConnections.forEach { it.close() }
        onceConnections.clear()
        channelConnections.clear()
        job.cancel()
        scope.cancel()
        engineState.set(EngineState.Closed)
    }
}