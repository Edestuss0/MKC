package io.github.edestuss.mkc_network.channel

import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

internal fun initDispatcherJob(
    scope: CoroutineScope,
    messages: Channel<Response>,
    onChannelCallback: suspend (Response) -> Result<Unit>,
    onCallbackFailure: (Response, Throwable) -> Unit,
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
                onChannelCallback(response).onFailure {
                    onCallbackFailure(response, it)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onCallbackFailure(response, e)
            }
        }
    }
}