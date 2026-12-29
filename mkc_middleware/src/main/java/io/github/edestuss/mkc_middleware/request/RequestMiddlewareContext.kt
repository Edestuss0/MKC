package io.github.edestuss.mkc_middleware.request

import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import java.net.InetSocketAddress

data class RequestMiddlewareContext(
    val host: String,
    val port: Int,
    val tls: Boolean,
    val channelId: Int?,
    val request: Request,
) {
    val opcode: RequestOpcode
        get() = request.headers.opcode

    val requestId: UInt
        get() = request.headers.reqId

    companion object {
        fun build(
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
            )
        }
    }
}
