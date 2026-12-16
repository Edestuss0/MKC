package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_network.connection.Connection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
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
    codecChannel: ReceiveChannel<MkcFramerConfig>,
    val onClose: (OnceConnection) -> Unit,
    val requestTimeout: UInt,
    val maxPending: UInt
) : Connection(socket, codec, awaitConfig, scope, proxy, targetAddress, codecChannel) {
    private val responses = ConcurrentHashMap<UInt, CompletableDeferred<Response>>()
    private val responseDecoder = codec.newResponseStreamDecoder()
    private val buffer = ByteArray(1024 * 16)
    private var readerJob: Job? = null
    private var globalReqId = AtomicInteger(1)
    private val requestsSemaphore = Semaphore(maxPending.toInt())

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
                        if (response.headers.version != MMA_VERSION.toUByte()) {
                            (IllegalArgumentException("Invalid MMA version")).printStackTrace()
                        }
                        val deferred = responses[response.headers.reqId]
                        deferred?.complete(response)
                    }
                }
            } catch (e: CancellationException) {
                throw e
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
        requestsSemaphore.acquire()
        if (closed.load()) {
            requestsSemaphore.release()
            return Result.failure(IllegalStateException("Connection is closed"))
        }
        val request =
            req.copy(headers = req.headers.copy(reqId = globalReqId.getAndIncrement().toUInt()))
        val reqId = request.headers.reqId
        val deferred = CompletableDeferred<Response>()

        if (responses.putIfAbsent(reqId, deferred) != null) {
            requestsSemaphore.release()
            return Result.failure(IllegalStateException("Request with reqId $reqId is already pending"))
        }

        return try {
            write(request).onFailure {
                responses.remove(reqId, deferred)
                return Result.failure(it)
            }
            val res = withTimeout(requestTimeout.toLong().milliseconds) {
                deferred.await()
            }
            return Result.success(res)
        } catch (_: TimeoutCancellationException) {
            Result.failure(TimeoutException("Response waiting timeout"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            responses.remove(reqId, deferred)
            requestsSemaphore.release()
        }

    }

    @Synchronized
    override fun close() {
        cancelJob?.cancel()
        readerJob?.cancel()
        codecChannelJob.cancel()
        if (!socket.isClosed) {
            socket.close()
        }
        responses.values.forEach { it.cancel() }
        responses.clear()
        closed.store(true)
        onClose(this)
    }
}