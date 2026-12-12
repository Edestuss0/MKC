package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcCodec
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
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
import kotlin.time.Duration.Companion.milliseconds

class OnceConnection(
    socket: Socket,
    codec: MkcCodec,
    awaitConfig: UInt,
    scope: CoroutineScope,
    proxy: Proxy?,
    targetAddress: InetSocketAddress,
    val requestTimeout: UInt,
) : Connection(socket, codec, awaitConfig, scope, proxy, targetAddress) {
    var responses = ConcurrentHashMap<UInt, CompletableDeferred<Response>>()
    private val responseDecoder = codec.newResponseStreamDecoder()
    private val buffer = ByteArray(1024 * 16)
    private var readerJob: Job? = null

    init {
        readerJob = scope.launch(Dispatchers.IO) {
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

    suspend fun getResponse(reqId: UInt): Response? {
        val deferred = CompletableDeferred<Response>()
        responses[reqId] = deferred

        return try {
            withTimeoutOrNull(requestTimeout.toLong().milliseconds) {
                deferred.await()
            }
        } finally {
            responses.remove(reqId)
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