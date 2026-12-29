package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_network.channel.ConnectionState
import io.github.edestuss.mkc_network.channel.initDispatcherJob
import io.github.edestuss.mkc_network.channel.initReaderJob
import io.github.edestuss.mkc_network.transport.Connection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration

internal class ChannelConnection(
    socket: Socket,
    codec: MkcCodec,
    idleTimeout: Duration,
    scope: CoroutineScope,
    proxy: Proxy?,
    targetAddress: InetSocketAddress,
    val onClose: (ChannelConnection) -> Unit,
    val connectTimeout: Duration,
    val onChannelCallback: suspend (response: Response) -> Result<Unit>,
    val id: Int,
    maxHandlersInFlight: UInt,
    channelQueueCapacity: UInt,
    val onCallbackFailure: (Response, Throwable) -> Unit,
) : Connection(socket, codec, idleTimeout, scope, proxy, targetAddress) {
    private var readerJob: Job? = null
    private val messages = Channel<Response>(channelQueueCapacity.toInt())
    private var dispatcherJob: Job? = null

    @OptIn(ExperimentalAtomicApi::class)
    private val connectionState = AtomicReference(ConnectionState.Created)
    private val handshakeDeferred = CompletableDeferred<Response>()
    private val callbacksSemaphore = Semaphore(maxHandlersInFlight.toInt())
    private val callbacks = ConcurrentHashMap.newKeySet<Job>()

    @OptIn(ExperimentalAtomicApi::class)
    suspend fun connect(request: Request): Result<Response> {
        if (connectionState.load() != ConnectionState.Created) {
            return Result.failure(IllegalStateException("You cannot connect more than 1 time"))
        }
        if (request.headers.opcode != RequestOpcode.ChannelConnect) {
            return Result.failure(IllegalArgumentException("Invalid opcode"))
        }
        if (!connectionState.compareAndSet(ConnectionState.Created, ConnectionState.Connecting)) {
            return Result.failure(IllegalStateException("Connection state isn't Created"))
        }

        readerJob = initReaderJob(
            socket = socket,
            scope = scope,
            handshakeDeferred = handshakeDeferred,
            handshakeReqId = request.headers.reqId,
            input = input,
            responseDecoder = codec.newResponseStreamDecoder(),
            messages = messages,
            initCancelJob = { initCancelJob() },
            close = { close() },
        )

        try {
            write(request).getOrElse { throw it }
            val response = withTimeoutOrNull(connectTimeout) {
                handshakeDeferred.await()
            } ?: throw TimeoutException("Channel connect timeout")

            if (response.headers.opcode != ResponseOpcode.ChannelConnected) {
                throw IOException("Server rejected channel connection")
            }
            check(
                connectionState.compareAndSet(
                    ConnectionState.Connecting,
                    ConnectionState.Connected
                )
            ) {
                "Connection was closed during handshake"
            }

            dispatcherJob = initDispatcherJob(
                scope = scope,
                messages = messages,
                onChannelCallback = onChannelCallback,
                onCallbackFailure = onCallbackFailure,
                callbacks = callbacks,
                semaphore = callbacksSemaphore,
            )
            return Result.success(response)
        } catch (e: CancellationException) {
            close()
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    @OptIn(ExperimentalAtomicApi::class)
    fun send(request: Request): Result<Unit> {
        if (connectionState.load() != ConnectionState.Connected) {
            return Result.failure(IllegalStateException("Channel must be connected"))
        }
        return write(request)
    }

    @OptIn(ExperimentalAtomicApi::class)
    override fun onCloseAction() {
        connectionState.store(ConnectionState.Closing)
        readerJob?.cancel()
        dispatcherJob?.cancel()
        messages.close()
        callbacks.forEach { callback ->
            callback.cancel("Job has been canceled by connection", IOException("Connection closed"))
        }
        callbacks.clear()
        connectionState.store(ConnectionState.Closed)
        onClose(this)
    }
}
