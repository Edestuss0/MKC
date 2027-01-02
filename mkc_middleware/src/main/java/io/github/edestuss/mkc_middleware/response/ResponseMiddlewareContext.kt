package io.github.edestuss.mkc_middleware.response

import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import java.net.InetSocketAddress

data class ResponseMiddlewareContext(
    val host: String,
    val port: Int,
    val tls: Boolean,
    val channelId: Int?,
    val response: Response,
    val execute: suspend (Request) -> Result<Response>
) {
    val opcode: ResponseOpcode
        get() = response.headers.opcode

    val requestId: UInt
        get() = response.headers.reqId

    companion object {
        fun build(
            response: Response,
            address: InetSocketAddress,
            tls: Boolean,
            channelId: Int?,
            execute: suspend (Request) -> Result<Response>
        ): ResponseMiddlewareContext {
            return ResponseMiddlewareContext(
                host = address.hostString,
                port = address.port,
                tls = tls,
                channelId = channelId,
                response = response,
                execute = execute
            )
        }
    }

}
