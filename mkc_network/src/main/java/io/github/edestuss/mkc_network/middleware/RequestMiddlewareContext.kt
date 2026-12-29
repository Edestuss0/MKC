package io.github.edestuss.mkc_network.middleware

import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import java.net.InetSocketAddress

data class RequestMiddlewareContext(
    val host: String,
    val port: Int,
    val tls: Boolean,
    val channelId: Int?,
    val request: Request,
    val opcode: RequestOpcode,
    val requestId: UInt
) {
    companion object {
        internal fun build(
            request: Request,
            address: InetSocketAddress,
            tls: Boolean,
            channelId: Int?
        ): RequestMiddlewareContext {
            return RequestMiddlewareContext(
                host = address.hostString,
                port = address.port,
                tls = tls,
                channelId = channelId,
                request = request,
                opcode = request.headers.opcode,
                requestId = request.headers.reqId
            )
        }
    }
}
