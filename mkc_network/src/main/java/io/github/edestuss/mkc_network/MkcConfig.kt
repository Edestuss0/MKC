package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import java.net.Proxy

data class MkcConfig(
    val framerConfig: MkcFramerConfig,
    val requestTimeout: Int,
    val socketConnectTimeout: Int,
    val socketAwaitTimeout: UInt = 300_000u,
    val defaultProxy: Proxy? = null
)
