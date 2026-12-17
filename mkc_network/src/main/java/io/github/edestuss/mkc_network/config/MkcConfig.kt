package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import java.net.Proxy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class MkcConfig(
    val framerConfig: MkcFramerConfig,
    val requestTimeout: Duration = 10.seconds,
    val channelConnectTimeout: Duration = 5.seconds,
    val socketConnectTimeout: Duration = 5.seconds,
    val socketAwaitTimeout: Duration = 5.minutes,
    val channelSocketAwaitTimeout: Duration = 10.minutes,
    val defaultProxy: Proxy? = null,
    val maxPendingRequestsPerConnection: UInt = 1024u,
    val maxChannelHandlersInFlight: UInt = 1024u,
    val maxConnections: UInt = 512u,
)
