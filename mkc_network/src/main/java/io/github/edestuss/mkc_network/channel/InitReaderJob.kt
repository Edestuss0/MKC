package io.github.edestuss.mkc_network.channel

import io.github.edestuss.mkc_codec.MkcResponseStreamDecoder
import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.response.Response
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.cancellation.CancellationException

@OptIn(ExperimentalAtomicApi::class)
internal fun initReaderJob(
    socket: Socket,
    scope: CoroutineScope,
    handshakeDeferred: CompletableDeferred<Response>,
    handshakeReqId: UInt,
    input: InputStream,
    responseDecoder: MkcResponseStreamDecoder,
    messages: Channel<Response>,
    initCancelJob: () -> Unit,
    close: () -> Unit
): Job {
    return scope.launch(Dispatchers.IO) {
        socket.soTimeout = 0
        val buffer = ByteArray(1024 * 16)
        try {
            val readBuffer = ByteBuffer.wrap(buffer)
            while (socket.isConnected && !socket.isClosed) {
                val count = input.read(buffer)
                if (count == -1) {
                    throw IOException("Server closed connection")
                }
                if (count == 0) continue
                initCancelJob()

                readBuffer.position(0)
                readBuffer.limit(count)

                val decodedResponses = responseDecoder.feed(readBuffer)

                for (response in decodedResponses) {
                    if (response.headers.version != MMA_VERSION.toUByte()) {
                        throw IllegalArgumentException("Invalid MMA version")
                    } else if (response.headers.reqId == handshakeReqId) {
                        handshakeDeferred.complete(response)
                    } else {
                        messages.send(response)
                    }
                }

            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handshakeDeferred.completeExceptionally(e)
            if (!socket.isClosed) {
                e.printStackTrace()
            }
        } finally {
            close()
        }
    }
}
