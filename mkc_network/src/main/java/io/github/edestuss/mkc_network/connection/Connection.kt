package io.github.edestuss.mkc_network.connection

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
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
import kotlin.collections.set
import kotlin.time.Duration.Companion.milliseconds

open class Connection(
    val socket: Socket,
    var codec: MkcCodec,
    val awaitConfig: UInt,
    val scope: CoroutineScope,
    val proxy: Proxy?,
    val targetAddress: InetSocketAddress,
) {
    protected val input = socket.getInputStream()
    protected val output = socket.getOutputStream()
    protected var cancelJob: Job? = null

    @Synchronized
    open fun initCancelJob() {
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
    fun write(request: Request): Result<Unit> {
        check(!socket.isClosed) {
            "Connection is closed"
        }

        val frame = codec.encodeRequest(request)

        try {
            output.write(frame)
            initCancelJob()
        } catch (e: Exception) {

            return Result.failure(e)
        }
        return Result.success(Unit)
    }

    open fun close() {
        cancelJob?.cancel()
        if (!socket.isClosed) {
            socket.close()
        }
    }
}