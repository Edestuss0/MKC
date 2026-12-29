package io.github.edestuss.mkc_network.middleware

import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import java.net.InetSocketAddress

data class ResponseMiddlewareContext(
    val host: String,
    val port: Int,
    val tls: Boolean,
    val channelId: Int?,
    val response: Response,
    val opcode: ResponseOpcode,
    val requestId: UInt
) {
    companion object {
        internal fun build(
            response: Response,
            address: InetSocketAddress,
            tls: Boolean,
            channelId: Int?
        ): ResponseMiddlewareContext {
            return ResponseMiddlewareContext(
                host = address.hostString,
                port = address.port,
                tls = tls,
                channelId = channelId,
                response = response,
                opcode = response.headers.opcode,
                requestId = response.headers.reqId
            )
        }
    }

}
