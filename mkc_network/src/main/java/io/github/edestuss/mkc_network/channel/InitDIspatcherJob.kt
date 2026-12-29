package io.github.edestuss.mkc_network.channel

import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlin.coroutines.cancellation.CancellationException

internal fun initDispatcherJob(
    scope: CoroutineScope,
    messages: Channel<Response>,
    onChannelCallback: suspend (Response) -> Result<Unit>,
    onCallbackFailure: (Response, Throwable) -> Unit,
    callbacks: MutableSet<Job>,
    semaphore: Semaphore,
): Job = scope.launch {
    for (response in messages) {
        if (response.headers.opcode != ResponseOpcode.ChannelMessage) continue

        semaphore.acquire()
        var permitTransferred = false
        try {
            val callbackJob = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try {
                    onChannelCallback(response).exceptionOrNull()?.let { error ->
                        runCatching { onCallbackFailure(response, error) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    runCatching { onCallbackFailure(response, e) }
                }
            }

            callbacks.add(callbackJob)
            callbackJob.invokeOnCompletion {
                callbacks.remove(callbackJob)
                semaphore.release()
            }
            permitTransferred = true
            callbackJob.start()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { onCallbackFailure(response, e) }
        } finally {
            if (!permitTransferred) {
                semaphore.release()
            }
        }
    }
}
