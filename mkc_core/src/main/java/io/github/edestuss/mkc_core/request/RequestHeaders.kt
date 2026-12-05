package io.github.edestuss.mkc_core.commands.request

data class RequestHeaders(
    val opcode: RequestOpcode,
    val version: UByte,
    val reqId: UInt,
    val payloadLength: UInt = 0u,
    val routeLength: UByte = 0u,
    val optionsLength: UInt = 0u,
    val optionsCount: UByte = 0u,
)
