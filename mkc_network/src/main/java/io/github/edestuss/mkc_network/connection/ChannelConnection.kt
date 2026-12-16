package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_network.connection.Connection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

private enum class ConnectionState {
    Created, Connecting, Connected, Closing, Closed
}

class ChannelConnection(
    socket: Socket,
    codec: MkcCodec,
    awaitConfig: UInt,
    scope: CoroutineScope,
    proxy: Proxy?,
    targetAddress: InetSocketAddress,
    codecChannel: ReceiveChannel<MkcFramerConfig>,
    val onClose: (ChannelConnection) -> Unit,
    val connectTimeout: UInt,
    val onChannelCallback: suspend (response: Response) -> Result<Unit>,
    val id: Int,
    maxInflightHandlers: UInt,
    val onCallbackFailure: (Response, Throwable) -> Unit,
) : Connection(socket, codec, awaitConfig, scope, proxy, targetAddress, codecChannel) {
    private val responseDecoder = codec.newResponseStreamDecoder()
    private val buffer = ByteArray(1024 * 16)
    private var readerJob: Job? = null
    private var dispatcherJob: Job? = null
    private val reservedResponses = mutableListOf<Response>()
    private val messages = Channel<Response>(maxInflightHandlers.toInt())

    @OptIn(ExperimentalAtomicApi::class)
    private val connectionState = AtomicReference(ConnectionState.Created)

    @OptIn(ExperimentalAtomicApi::class)
    private fun initReader() {
        if (connectionState.load() != ConnectionState.Connected) {
            return
        }
        socket.soTimeout = 0
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                val readBuffer = ByteBuffer.wrap(buffer)
                while (socket.isConnected && !socket.isClosed && connectionState.load() == ConnectionState.Connected) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count == 0) continue
                    initCancelJob()

                    readBuffer.position(0)
                    readBuffer.limit(count)

                    val decodedResponses = responseDecoder.feed(readBuffer)

                    for (response in decodedResponses) {
                        if (response.headers.version != MMA_VERSION.toUByte()) {
                            (IllegalArgumentException("Invalid MMA version")).printStackTrace()
                        }
                        messages.send(response)
                    }

                }
            } catch (e: Exception) {
                if (!socket.isClosed) {
                    e.printStackTrace()
                }
            } finally {
                close()
            }
        }
    }

    private fun initDispatcher() {
        dispatcherJob = scope.launch {
            for (response in reservedResponses) {
                if (
                    response.headers.opcode !=
                    ResponseOpcode.ChannelMessage
                ) {
                    continue
                }

                try {
                    onChannelCallback(response)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onCallbackFailure(response, e)
                }
            }
            reservedResponses.clear()
            for (response in messages) {
                if (
                    response.headers.opcode !=
                    ResponseOpcode.ChannelMessage
                ) {
                    continue
                }

                try {
                    onChannelCallback(response)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onCallbackFailure(response, e)
                }
            }
        }
    }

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
        write(request).onFailure {
            close()
            return Result.failure(it)
        }
        socket.soTimeout = connectTimeout.toInt()
        val result: Response? = withTimeoutOrNull(connectTimeout.toLong().milliseconds) {
            try {
                val readBuffer = ByteBuffer.wrap(buffer)
                while (socket.isConnected && !socket.isClosed) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count == 0) continue

                    readBuffer.position(0)
                    readBuffer.limit(count)

                    val responses = responseDecoder.feed(readBuffer)
                    var needed: Response? = null
                    for (response in responses) {
                        if (response.headers.version != MMA_VERSION.toUByte()) {
                            (IllegalArgumentException("Invalid MMA version")).printStackTrace()
                        }
                        if (response.headers.reqId == request.headers.reqId && response.headers.opcode == ResponseOpcode.ChannelConnected) {
                            needed = response
                        } else {
                            reservedResponses.add(response)
                        }
                    }
                    if (needed != null) {
                        return@withTimeoutOrNull needed
                    }
                }
            } catch (e: Exception) {
                if (!socket.isClosed) {
                    e.printStackTrace()
                }
                return@withTimeoutOrNull null
            }
            return@withTimeoutOrNull null
        }
        if (result == null) {
            close()
            return Result.failure(TimeoutException("Channel connect timeout"))
        } else {
            if (!connectionState.compareAndSet(
                    ConnectionState.Connecting,
                    ConnectionState.Connected
                )
            ) {
                close()
                return Result.failure(IllegalStateException("Connection state isn't Connecting"))
            }
            initReader()
            initDispatcher()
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
        codecChannelJob.cancel()
        if (!socket.isClosed) {
            socket.close()
        }
        connectionState.store(ConnectionState.Closed)
        onClose(this)
    }
}