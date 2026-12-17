package io.github.edestuss.mkc_network.channel

import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_network.ChannelConnection
import io.github.edestuss.mkc_network.EngineState
import io.github.edestuss.mkc_network.MkcEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MkcChannel(
    val id: Int,
    val engine: MkcEngine,
    val connection: ChannelConnection,
) : AutoCloseable {

    override fun close() {
        connection.close()
    }

    suspend fun send(request: Request): Result<Unit> {
        return withContext(Dispatchers.IO) {
            if (engine.engineState.get() != EngineState.Running) {
                return@withContext Result.failure(IllegalStateException("Engine isn't running"))
            }
            if (request.headers.opcode != RequestOpcode.ChannelMessage) {
                return@withContext Result.failure(IllegalArgumentException("Request opcode must be ChannelMessage"))
            }

            connection.send(request).onFailure {
                return@withContext Result.failure(it)
            }
            return@withContext Result.success(Unit)
        }
    }

}