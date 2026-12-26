package io.github.edestuss.mkc_network.transport

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.request.Request
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration

@OptIn(ExperimentalAtomicApi::class)
internal open class Connection(
    val socket: Socket,
    val codec: MkcCodec,
    val idleTimeout: Duration,
    val scope: CoroutineScope,
    val proxy: Proxy?,
    val targetAddress: InetSocketAddress,
) {
    protected val input = socket.getInputStream()
    protected val output = socket.getOutputStream()
    protected var cancelJob: Job? = null
    protected val isClosed = AtomicBoolean(false)
    private val writeLock = Any()

    @Synchronized
    open fun initCancelJob() {
        cancelJob?.cancel()
        cancelJob = scope.launch {
            delay(idleTimeout)
            close()
        }
    }

    fun isConnectionClosed(): Boolean =
        isClosed.load()

    @Synchronized
    protected fun write(request: Request): Result<Unit> {
        synchronized(writeLock) {
            if (socket.isClosed || isClosed.load()) {
                return Result.failure(IllegalStateException("Socket is closed"))
            }

            if (request.headers.version != MMA_VERSION.toUByte()) {
                return Result.failure(IllegalArgumentException("Invalid MMA version"))
            }

            val frame = runCatching { codec.encodeRequest(request) }.getOrElse {
                return Result.failure(it)
            }

            try {
                output.write(frame)
                initCancelJob()
            } catch (e: Exception) {
                close()
                return Result.failure(e)
            }
            return Result.success(Unit)
        }
    }

    open fun close() {
        if (!isClosed.compareAndSet(false, true)) return
        onCloseAction()
        cancelJob?.cancel()
        runCatching {
            socket.close()
        }
    }

    open fun onCloseAction() {
        TODO("MUST OVERRIDE")
    }


}