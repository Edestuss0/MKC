package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.request.ReservedRoutes
import io.github.edestuss.mkc_core.request.displayName
import io.github.edestuss.mkc_middleware.MiddlewareRegistry
import io.github.edestuss.mkc_middleware.request.RequestMiddleware
import io.github.edestuss.mkc_middleware.request.RequestMiddlewareContext
import io.github.edestuss.mkc_middleware.request.executeRequestPipeline
import io.github.edestuss.mkc_middleware.response.ResponseMiddleware
import io.github.edestuss.mkc_middleware.response.ResponseMiddlewareContext
import io.github.edestuss.mkc_middleware.response.executeResponsePipeline
import io.github.edestuss.mkc_network.channel.MkcChannel
import io.github.edestuss.mkc_network.transport.connectTcpSocket
import io.github.edestuss.mkc_network.transport.connectTlsSocket
import io.github.edestuss.mkc_network.transport.openTcpSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

internal enum class EngineState {
    Running, Closing, Closed
}

internal data class OnceConnectionKey(
    val host: String,
    val port: Int,
    val proxy: Proxy?,
    val tls: Boolean,
)

class MkcEngine private constructor(
    val config: MkcConfig
) : AutoCloseable {
    private var onceConnections = ConcurrentHashMap<OnceConnectionKey, OnceConnection>()
    private var channelConnections = ConcurrentHashMap<Int, MkcChannel>()
    private var codec: MkcCodec = MkcCodec(config.framerConfig)
    private var channelCallbacks = ConcurrentHashMap<String, ChannelCallback>()

    private val job = SupervisorJob()
    private val scope = CoroutineScope(
        job + Dispatchers.IO + CoroutineName("MKCEngine")
    )
    private val channelCounter = AtomicInteger(1)
    private val engineState = AtomicReference(EngineState.Running)
    val isRunning: Boolean
        get() = engineState.get() == EngineState.Running

    val isClosed: Boolean
        get() = engineState.get() != EngineState.Running
    private val connectionSlots = Semaphore(config.maxConnections.toInt())
    private val sockets = mutableListOf<Socket>()
    private val onceConnectionCreationLocks =
        ConcurrentHashMap<OnceConnectionKey, Mutex>()
    private val onceRequestMiddlewares = MiddlewareRegistry<RequestMiddleware>()
    private val channelRequestMiddlewares = MiddlewareRegistry<RequestMiddleware>()
    private val onceResponseMiddlewares = MiddlewareRegistry<ResponseMiddleware>()

    private fun acquireConnectionSlot(): Boolean =
        connectionSlots.tryAcquire()

    private fun releaseConnectionSlot() {
        connectionSlots.release()
    }

    @Synchronized
    fun changeConfig(newConfig: MkcFramerConfig) {
        check(engineState.get() == EngineState.Running) {
            "Cannot change codec config: engine isn't running"
        }

        codec.changeConfig(newConfig)
    }

    fun registerOnceRequestMiddleware(middleware: RequestMiddleware): Result<AutoCloseable> {
        if (!isRunning) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }
        return Result.success(onceRequestMiddlewares.add(middleware))
    }

    fun registerChannelRequestMiddleware(middleware: RequestMiddleware): Result<AutoCloseable> {
        if (!isRunning) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }

        return Result.success(channelRequestMiddlewares.add(middleware))
    }

    fun registerOnceResponseMiddleware(middleware: ResponseMiddleware): Result<AutoCloseable> {
        if (!isRunning) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }

        return Result.success(onceResponseMiddlewares.add(middleware))
    }

    fun registerChannelCallback(route: String, callback: ChannelCallback): Result<Unit> {
        if (!isRunning) {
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
        if (!isRunning) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }
        val callback = channelCallbacks[response.route.decodeToString()] ?: return Result.failure(
            NoSuchMethodException("No such channel callback for this route"))
        try {
            callback.invoke(response)
            return Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private suspend fun openOnceSocket(
        host: String,
        port: Int,
        proxy: Proxy?,
        tls: Boolean
    ): Result<OnceConnection> {
        if (!isRunning) {
            return Result.failure(IllegalStateException("Engine isn't running"))
        }
        if (!acquireConnectionSlot()) {
            return Result.failure(IllegalStateException("Too many opened sockets"))
        }

        val rawSocket = openTcpSocket(proxy ?: config.defaultProxy)
        if (isRunning) {
            if (!tls) {
                sockets.add(rawSocket)
            }
        } else {
            withContext(Dispatchers.IO) {
                rawSocket.close()
            }
            releaseConnectionSlot()
            return Result.failure(IllegalStateException("Cannot create socket while client isn't running"))
        }
        val address = connectTcpSocket(
            rawSocket,
            host,
            port,
            config.socketConnectTimeout
        ).getOrElse {
            releaseConnectionSlot()
            return Result.failure(it)
        }
        val socket = if (!tls) {
            rawSocket
        } else {
            val tls = connectTlsSocket(
                rawSocket,
                host,
                port,
                config.tlsConfig
            ).getOrElse {
                releaseConnectionSlot()
                return Result.failure(it)
            }
            sockets.add(tls)
            tls
        }

        val connection = OnceConnection(
            socket,
            codec,
            config.socketIdleTimeout,
            scope,
            proxy ?: config.defaultProxy,
            address,
            {
                onceConnections.remove(
                    OnceConnectionKey(
                        host,
                        port,
                        it.proxy,
                        tls
                    ), it
                ); releaseConnectionSlot()
            },
            config.requestTimeout,
            config.maxPendingRequestsPerConnection
        )
        connection.start().getOrElse { connection.close(); return Result.failure(it); }
        onceConnections[OnceConnectionKey(host, port, connection.proxy, tls)] = connection
        return Result.success(connection)
    }

    suspend fun once(
        host: String,
        port: Int,
        req: Request,
        proxy: Proxy? = null,
        tls: Boolean = config.tlsByDefault
    ): Result<Response> {
        return withContext(Dispatchers.IO) {
            if (!isRunning) {
                return@withContext Result.failure(IllegalStateException("Engine isn't running"))
            }
            if (req.headers.opcode != RequestOpcode.Once) {
                return@withContext Result.failure(IllegalArgumentException("Request opcode must be Once"))
            }
            val request = executeRequestPipeline(
                RequestMiddlewareContext.build(
                    req,
                    InetSocketAddress(host, port),
                    tls,
                    null
                ), onceRequestMiddlewares.snapshot()
            ).getOrElse { return@withContext Result.failure(it) }
            val effectiveProxy = proxy ?: config.defaultProxy
            val key = OnceConnectionKey(host, port, effectiveProxy, tls)
            val connectionResult = onceConnectionCreationLocks
                .computeIfAbsent(key) { Mutex() }
                .withLock {
                    val existing = onceConnections[key]

                    if (existing != null && !existing.isConnectionClosed()) {
                        Result.success(existing)
                    } else {
                        if (existing != null) {
                            onceConnections.remove(key, existing)
                        }

                        openOnceSocket(
                            host = host,
                            port = port,
                            proxy = proxy,
                            tls = tls
                        )
                    }
                }

            val connection = connectionResult.getOrElse {
                return@withContext Result.failure(it)
            }

            connection.request(request).onSuccess {
                val response = executeResponsePipeline(
                    ResponseMiddlewareContext.build(
                        it,
                        InetSocketAddress(host, port), tls, null, execute = { reqs ->
                            once(host, port, reqs, proxy, tls)
                        }
                    ), onceResponseMiddlewares.snapshot()
                ).getOrElse { return@withContext Result.failure(it) }
                return@withContext Result.success(response)
            }.onFailure {
                return@withContext Result.failure(it)
            }
        }
    }

    suspend fun registerChannel(
        host: String,
        port: Int,
        req: Request,
        proxy: Proxy? = null,
        tls: Boolean = config.tlsByDefault
    ): Result<Pair<Response, MkcChannel>> {
        return withContext(Dispatchers.IO) {
            if (!isRunning) {
                return@withContext Result.failure(IllegalStateException("Engine isn't running"))
            }
            if (!req.route.contentEquals(
                    ReservedRoutes.ChannelConnect.displayName().toByteArray()
                ) || req.headers.opcode != RequestOpcode.ChannelConnect
            ) {
                return@withContext Result.failure(IllegalArgumentException("Request doesn't match channel connect requirements"))
            }
            if (!acquireConnectionSlot()) {
                return@withContext Result.failure(IllegalStateException("Too many opened sockets"))
            }

            val rawSocket = openTcpSocket(proxy ?: config.defaultProxy)
            if (isRunning) {
                if (!tls) {
                    sockets.add(rawSocket)
                }
            } else {
                withContext(Dispatchers.IO) {
                    rawSocket.close()
                }
                releaseConnectionSlot()
                return@withContext Result.failure(IllegalStateException("Cannot create socket while client isn't running"))
            }
            val address = connectTcpSocket(
                rawSocket,
                host,
                port,
                config.socketConnectTimeout
            ).getOrElse {
                releaseConnectionSlot()
                return@withContext Result.failure(it)
            }
            val socket = if (!tls) {
                rawSocket
            } else {
                val tls = connectTlsSocket(
                    rawSocket,
                    host,
                    port,
                    config.tlsConfig
                ).getOrElse {
                    releaseConnectionSlot()
                    return@withContext Result.failure(it)
                }
                sockets.add(tls)
                tls
            }

            val id = channelCounter.getAndIncrement()
            val connection = ChannelConnection(
                socket,
                codec,
                config.channelIdleTimeout,
                scope,
                proxy ?: config.defaultProxy,
                address,
                { channelConnections.remove(it.id); releaseConnectionSlot() },
                config.channelConnectTimeout,
                onChannelCallback = { response -> channelCallback(response) },
                id,
                maxHandlersInFlight = config.maxChannelHandlersInFlight,
                channelQueueCapacity = config.channelQueueCapacity,
                { _, e ->
                    e.printStackTrace()
                }
            )

            val request = executeRequestPipeline(
                RequestMiddlewareContext.build(req, address, tls, id),
                channelRequestMiddlewares.snapshot()
            ).getOrElse {
                connection.close()
                return@withContext Result.failure(it)
            }

            val response = connection.connect(request).getOrElse {
                connection.close()
                channelConnections.remove(connection.id)
                return@withContext Result.failure(it)
            }

            if (response.headers.opcode == ResponseOpcode.ChannelConnected) {
                val channel = MkcChannel(
                    id = id,
                    connection = connection,
                    engine = this@MkcEngine,
                    onRequestMiddleware = {
                        executeRequestPipeline(
                            context = RequestMiddlewareContext.build(
                                it,
                                address,
                                tls,
                                id
                            ), channelRequestMiddlewares.snapshot()
                        )
                    }
                )
                channelConnections.put(id, channel)
                return@withContext Result.success(response to channel)
            } else {
                connection.close()
                channelConnections.remove(connection.id)
                return@withContext Result.failure(IOException("Cannot connect to channel: ${response.payload.contentToString()}"))
            }
        }
    }

    override fun close() {
        if (!engineState.compareAndSet(EngineState.Running, EngineState.Closing)) {
            return
        }
        channelConnections.forEach { it.value.close() }
        onceConnections.forEach { it.value.close() }
        onceConnections.clear()
        channelConnections.clear()
        onceResponseMiddlewares.clear()
        onceRequestMiddlewares.clear()
        channelRequestMiddlewares.clear()
        sockets.forEach { it.close() }
        sockets.clear()
        job.cancel()
        scope.cancel()
        engineState.set(EngineState.Closed)
    }

    companion object {
        fun init(config: MkcConfig): Result<MkcEngine> {
            config.validate().onFailure { return Result.failure(it) }
            return Result.success(MkcEngine(config))
        }
    }
}