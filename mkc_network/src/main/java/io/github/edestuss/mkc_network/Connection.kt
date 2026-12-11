package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.connection.ConnectionMode
import io.github.edestuss.mkc_core.connection.canBeOnce
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

class Connection(
    val socket: Socket,
    var codec: MkcCodec,
    val awaitConfig: UInt,
    val scope: CoroutineScope,
    val proxy: Proxy?,
    val targetAddress: InetSocketAddress
) {
    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()
    var responses = ConcurrentHashMap<UInt, CompletableDeferred<Response>>()
    private val responseDecoder = codec.newResponseStreamDecoder()
    private val buffer = ByteArray(1024 * 16)
    private var readerJob: Job? = null
    private var cancelJob: Job? = null
    var connectionMode = ConnectionMode.Raw

    init {
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                while (socket.isConnected && !socket.isClosed) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count == 0) continue

                    val decodedResponses = responseDecoder.feed(
                        ByteBuffer.wrap(buffer, 0, count)
                    )

                    for (response in decodedResponses) {
                        val deferred = responses[response.headers.reqId]

                        deferred?.complete(response)
                        initCancelJob()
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
        initCancelJob()
    }

    @Synchronized
    private fun initCancelJob() {
        cancelJob?.cancel()
        cancelJob = scope.launch {
            delay(awaitConfig.toLong().milliseconds)
            close()
        }
    }

    fun changeConfig(config: MkcFramerConfig) {
        codec.changeConfig(config)
    }

    @Synchronized
    fun write(request: Request) {
        check(!socket.isClosed) {
            "Connection is closed"
        }

        val reqId = request.headers.reqId
        val frame = codec.encodeRequest(request)

        val deferred = CompletableDeferred<Response>()

        val previous = responses.putIfAbsent(reqId, deferred)

        check(previous == null) {
            "Request with reqId $reqId is already pending"
        }

        try {
            output.write(frame)
            initCancelJob()
        } catch (e: Exception) {
            responses.remove(reqId, deferred)
            deferred.completeExceptionally(e)
            close()
            throw e
        }
    }

    suspend fun getResponse(reqId: UInt): Response? {
        val deferred = responses[reqId] ?: return null

        return try {
            deferred.await()
        } finally {
            responses.remove(reqId, deferred)
        }
    }

    fun close() {
        cancelJob?.cancel()
        readerJob?.cancel()
        if (!socket.isClosed) {
            socket.close()
        }
        responses.values.forEach { it.cancel() }
        responses.clear()
    }

    fun changeMode(mode: ConnectionMode): Result<Unit> {
        when (mode) {
            ConnectionMode.Raw -> {
                return Result.failure(IllegalArgumentException("You cannot switch connection mode to Raw"))
            }

            ConnectionMode.Once -> {
                if (connectionMode.canBeOnce()) {
                    connectionMode = mode
                    return Result.success(Unit)
                } else {
                    return Result.failure(IllegalArgumentException("Channel mode cannot be switched to Once"))
                }
            }

            ConnectionMode.Channel -> {
                if (connectionMode == ConnectionMode.Raw ||  connectionMode == ConnectionMode.Channel) {
                    connectionMode = mode
                    return Result.success(Unit)
                } else {
                    return Result.failure(IllegalArgumentException("Once mode cannot be switched to Channel"))
                }
            }
        }
    }
}