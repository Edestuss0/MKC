package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.connection.ConnectionMode
import io.github.edestuss.mkc_network.connection.Connection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.milliseconds

class ChannelConnection(
    socket: Socket,
    codec: MkcCodec,
    awaitConfig: UInt,
    scope: CoroutineScope,
    proxy: Proxy?,
    targetAddress: InetSocketAddress,
    val connectTimeout: UInt,
    val onChannelCallback: suspend (response: Response) -> Result<Unit>
) : Connection(socket, codec, awaitConfig, scope, proxy, targetAddress) {
    var responses = ConcurrentHashMap<UInt, CompletableDeferred<Response>>()
    private val responseDecoder = codec.newResponseStreamDecoder()
    private val buffer = ByteArray(1024 * 16)
    private var readerJob: Job? = null
    private var reservedResponses = mutableListOf<Response>()

    init {
        initCancelJob()
    }

    private fun initReader() {
        readerJob = scope.launch(Dispatchers.IO) {
            for (response in reservedResponses) {
                if (response.headers.opcode == ResponseOpcode.ChannelMessage) {
                    println("res2: ${response.route.decodeToString()}")
                    println("res2: ${response.payload.decodeToString()}")
                    onChannelCallback.invoke(response)
                }
            }
            try {
                val readBuffer = ByteBuffer.wrap(buffer)
                while (socket.isConnected && !socket.isClosed) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count == 0) continue
                    initCancelJob()

                    readBuffer.position(0)
                    readBuffer.limit(count)

                    val decodedResponses = responseDecoder.feed(readBuffer)

                    for (response in decodedResponses) {
                        println("res2: ${response.route.decodeToString()}")
                        println("res2: ${response.payload.decodeToString()}")
                        onChannelCallback.invoke(response)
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

    suspend fun connect(request: Request): Result<Response> {
        if (request.headers.opcode != RequestOpcode.ChannelConnect) {
            return Result.failure(IllegalArgumentException("Invalid opcode"))
        }
        write(request)
        val result: Response? = withTimeoutOrNull(connectTimeout.toLong().milliseconds) {
            try {
                val readBuffer = ByteBuffer.wrap(buffer)
                while (socket.isConnected && !socket.isClosed) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count == 0) continue
                    initCancelJob()

                    readBuffer.position(0)
                    readBuffer.limit(count)

                    val responses = responseDecoder.feed(readBuffer)
                    var needed: Response? = null
                    for (response in responses) {
                        if (response.headers.opcode == ResponseOpcode.ChannelConnected) {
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
            return Result.failure(TimeoutException("Channel connect timeout"))
        } else {
            initReader()
            return Result.success(result)
        }
    }

    override fun close() {
        cancelJob?.cancel()
        readerJob?.cancel()
        if (!socket.isClosed) {
            socket.close()
        }
        responses.values.forEach { it.cancel() }
        responses.clear()
    }
}