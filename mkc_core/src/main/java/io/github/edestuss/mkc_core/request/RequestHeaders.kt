package io.github.edestuss.mkc_core.commands.request

data class RequestHeaders(
    val opcode: RequestOpcode,
    val version: UByte,
    val reqId: UInt,
)
