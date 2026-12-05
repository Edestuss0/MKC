package io.github.edestuss.mkc_core.commands.response

data class ResponseHeaders(
    val opcode: ResponseOpcode,
    val version: UByte,
    val reqId: UInt,
)
