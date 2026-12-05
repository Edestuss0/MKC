package io.github.edestuss.mkc_core.commands.response

enum class ResponseOpcode(val wireValue: UByte) {
    Ok(1u),
    BadRequest(2u),
    Unauthorized(3u),
    Forbidden(4u),
    NotFound(5u),
    Conflict(6u),
    InternalError(7u),
    ChannelMessage(8u),
    Shutdown(9u),
    ChannelConnected(10u),
    Timeout(11u);

    companion object {
        fun fromWire(value: UByte): ResponseOpcode? =
            values().firstOrNull { it.wireValue == value }
    }
}
