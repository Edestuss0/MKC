package io.github.edestuss.mkc_core.request

enum class ReservedRoutes {
    ChannelConnect, ChannelDisconnect
}

fun ReservedRoutes.displayName(): String {
    when (this) {
        ReservedRoutes.ChannelDisconnect -> {
            return "CHANNEL_DISCONNECT"
        }
        ReservedRoutes.ChannelConnect -> {
            return "CHANNEL_CONNECT"
        }
    }
}