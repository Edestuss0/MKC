package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_network.connection.Connection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalAtomicApi::class)
class OnceConnection(
    socket: Socket,
    codec: MkcCodec,
    awaitConfig: UInt,
    scope: CoroutineScope,
    proxy: Proxy?,
    targetAddress: InetSocketAddress,
    val onClose: (OnceConnection) -> Unit,
    val requestTimeout: UInt,
) : Connection(socket, codec, awaitConfig, scope, proxy, targetAddress) {
    var responses = ConcurrentHashMap<UInt, CompletableDeferred<Response>>()
    private val responseDecoder = codec.newResponseStreamDecoder()
    private val buffer = ByteArray(1024 * 16)
    private var readerJob: Job? = null
    private var globalReqId = AtomicInteger(1)

    @OptIn(ExperimentalAtomicApi::class)
    private val closed = AtomicBoolean(false)

    init {
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                val readBuffer = ByteBuffer.wrap(buffer)
                while (socket.isConnected && !socket.isClosed && !closed.load()) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count == 0) continue
                    initCancelJob()

                    readBuffer.position(0)
                    readBuffer.limit(count)

                    val decodedResponses = responseDecoder.feed(readBuffer)

                    for (response in decodedResponses) {
                        val deferred = responses[response.headers.reqId]
                        deferred?.complete(response)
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

    suspend fun request(req: Request): Result<Response> {
        if (closed.load()) {
            return Result.failure(IllegalStateException("Connection is closed"))
        }
        val request =
            req.copy(headers = req.headers.copy(reqId = globalReqId.getAndIncrement().toUInt()))
        val reqId = request.headers.reqId
        val deferred = CompletableDeferred<Response>()

        if (responses.putIfAbsent(reqId, deferred) != null) {
            return Result.failure<Response>(IllegalStateException("Request with reqId $reqId is already pending"))
        }

        write(request).onFailure {
            responses.remove(reqId, deferred)
            return Result.failure(it)
        }
        val res = withTimeoutOrNull(requestTimeout.toLong().milliseconds) {
            deferred.await()
        }
        return if (res == null) {
            responses.remove(reqId, deferred)
            Result.failure(TimeoutException("Response waiting timeout"))
        } else {
            responses.remove(reqId, deferred)
            Result.success(res)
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
        closed.store(true)
        onClose(this)
    }
}