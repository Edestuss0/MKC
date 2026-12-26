package io.github.edestuss.mkc_network.channel

import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

internal fun initDispatcherJob(
    scope: CoroutineScope,
    messages: Channel<Response>,
    onChannelCallback: suspend (Response) -> Result<Unit>,
    onCallbackFailure: (Response, Throwable) -> Unit,
    callbacks: MutableList<Job>,
    semaphore: Semaphore
): Job {
    return scope.launch {
        for (response in messages) {
            if (
                response.headers.opcode !=
                ResponseOpcode.ChannelMessage
            ) {
                continue
            }

            try {
                val job = scope.launch {
                    withContext(Dispatchers.IO) {
                        semaphore.acquire()
                        try {
                            onChannelCallback(response).onFailure {
                                onCallbackFailure(response, it)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } finally {
                            semaphore.release()
                        }
                    }
                }
                job.invokeOnCompletion {
                    callbacks.remove(job)
                }
                callbacks.add(job)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onCallbackFailure(response, e)
            }
        }
    }
}