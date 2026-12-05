package io.github.edestuss.mkc_core.commands.request

enum class RequestOpcode(val wireValue: UByte) {
    ChannelConnect(1u),
    Once(2u),
    ChannelMessage(3u);

    companion object {
        fun fromWire(value: UByte): RequestOpcode? =
            values().firstOrNull { it.wireValue == value }
    }
}
