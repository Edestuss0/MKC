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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeoutException
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration


internal class ChannelConnection(
    socket: Socket,
    codec: MkcCodec,
    awaitConfig: Duration,
    scope: CoroutineScope,
    proxy: Proxy?,
    targetAddress: InetSocketAddress,
    val onClose: (ChannelConnection) -> Unit,
    val connectTimeout: Duration,
    val onChannelCallback: suspend (response: Response) -> Result<Unit>,
    val id: Int,
    maxHandlersInFlight: UInt,
    val onCallbackFailure: (Response, Throwable) -> Unit,
) : Connection(socket, codec, awaitConfig, scope, proxy, targetAddress) {
    private var readerJob: Job? = null
    private val messages = Channel<Response>(maxHandlersInFlight.toInt())
    private var dispatcherJob: Job = initDispatcherJob(
        scope = scope,
        messages = messages,
        onChannelCallback = onChannelCallback,
        onCallbackFailure = onCallbackFailure
    )

    @OptIn(ExperimentalAtomicApi::class)
    private val connectionState = AtomicReference(ConnectionState.Created)
    private val handshakeDeferred: CompletableDeferred<Response> = CompletableDeferred()

    @OptIn(ExperimentalAtomicApi::class)
    suspend fun connect(request: Request): Result<Response> {
        if (connectionState.load() != ConnectionState.Created) {
            return Result.failure(IllegalStateException("You cannot connect more than 1 time"))
        }
        if (request.headers.opcode != RequestOpcode.ChannelConnect) {
            return Result.failure(IllegalArgumentException("Invalid opcode"))
        }
        if (!connectionState.compareAndSet(ConnectionState.Created, ConnectionState.Connecting)) {
            close()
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
            close = { close() }
        )
        write(request).onFailure {
            close()
            return Result.failure(it)
        }
        val result: Response? = withTimeoutOrNull(connectTimeout) {
            return@withTimeoutOrNull handshakeDeferred.await()
        }
        if (result == null) {
            close()
            return Result.failure(TimeoutException("Channel connect timeout"))
        } else if (result.headers.opcode != ResponseOpcode.ChannelConnected) {
            close()
            return Result.failure(IOException("Cannot connect to channel"))
        } else {
            if (!connectionState.compareAndSet(
                    ConnectionState.Connecting,
                    ConnectionState.Connected,
                )
            ) {
                return Result.failure(
                    IllegalStateException("Connection is already connected or closed")
                )
            }
            return Result.success(result)
        }
    }

    @OptIn(ExperimentalAtomicApi::class)
    fun send(request: Request): Result<Unit> {
        if (connectionState.load() != ConnectionState.Connected) {
            return Result.failure(IllegalStateException("Channel must be connected"))
        }
        return write(request)
    }

    @Synchronized
    @OptIn(ExperimentalAtomicApi::class)
    override fun close() {
        connectionState.store(ConnectionState.Closing)
        cancelJob?.cancel()
        readerJob?.cancel()
        dispatcherJob.cancel()
        messages.close()
        if (!socket.isClosed) {
            socket.close()
        }
        connectionState.store(ConnectionState.Closed)
        onClose(this)
    }
}