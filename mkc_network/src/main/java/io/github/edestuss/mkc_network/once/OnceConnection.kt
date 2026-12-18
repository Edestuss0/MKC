package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_network.once.initReaderJob
import io.github.edestuss.mkc_network.transport.Connection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration

@OptIn(ExperimentalAtomicApi::class)
internal class OnceConnection(
    socket: Socket,
    codec: MkcCodec,
    awaitConfig: Duration,
    scope: CoroutineScope,
    proxy: Proxy?,
    targetAddress: InetSocketAddress,
    val onClose: (OnceConnection) -> Unit,
    val requestTimeout: Duration,
    val maxPending: UInt
) : Connection(socket, codec, awaitConfig, scope, proxy, targetAddress) {
    private val responses = ConcurrentHashMap<UInt, CompletableDeferred<Response>>()

    @OptIn(ExperimentalAtomicApi::class)
    private val closed = AtomicBoolean(false)
    private var readerJob: Job? = null
    private var globalReqId = AtomicInteger(1)
    private val requestsSemaphore = Semaphore(maxPending.toInt())

    fun start(): Result<Unit> {
        try {
            check(readerJob == null)
            readerJob = initReaderJob(
                scope = scope,
                socket = socket,
                responseDecoder = codec.newResponseStreamDecoder(),
                input = input,
                initCancelJob = { initCancelJob() },
                closed = closed,
                responses = responses,
                close = { close() }
            )
            initCancelJob()
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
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
            val res = withTimeout(requestTimeout) {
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

    private fun failPendingRequests(cause: Throwable) {
        responses.values.forEach { deferred ->
            deferred.completeExceptionally(cause)
        }

        responses.clear()
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) {
            return
        }
        cancelJob?.cancel()
        readerJob?.cancel()
        if (!socket.isClosed) {
            socket.close()
        }

        failPendingRequests(IOException("Connection closed"))

        closed.store(true)
        onClose(this)
    }
}