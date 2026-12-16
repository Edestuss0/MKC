package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import java.net.Proxy

data class MkcConfig(
    val framerConfig: MkcFramerConfig,
    val requestTimeout: UInt,
    val channelConnectTimeout: UInt,
    val socketConnectTimeout: UInt,
    val socketAwaitTimeout: UInt = 300_000u,
    val channelSocketAwaitTimeout: UInt = 600_000u,
    val defaultProxy: Proxy? = null,
    val maxPendingRequestsPerConnection: UInt = 1024u,
    val maxChannelHandlersInflight: UInt = 1024u,
)
