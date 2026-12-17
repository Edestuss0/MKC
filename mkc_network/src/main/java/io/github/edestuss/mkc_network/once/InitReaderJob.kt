package io.github.edestuss.mkc_network.once

import io.github.edestuss.mkc_codec.MkcResponseStreamDecoder
import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.response.Response
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.InputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class)
internal fun initReaderJob(
    scope: CoroutineScope,
    socket: Socket,
    responseDecoder: MkcResponseStreamDecoder,
    input: InputStream,
    initCancelJob: () -> Unit,
    closed: AtomicBoolean,
    responses: ConcurrentHashMap<UInt, CompletableDeferred<Response>>,
    close: () -> Unit
): Job {
    return scope.launch(Dispatchers.IO) {
        val buffer = ByteArray(1024 * 16)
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
                        throw IllegalArgumentException("Unsupported MMA version: ${response.headers.version}, expected: $MMA_VERSION")
                    }
                    val deferred = responses[response.headers.reqId]
                    deferred?.complete(response)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!socket.isClosed && !closed.load()) {
                close()
                e.printStackTrace()
            }
        } finally {
            close()
        }
    }
}