package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_network.config.MkcTlsConfig
import java.net.Proxy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class MkcConfig(
    val framerConfig: MkcFramerConfig,
    val requestTimeout: Duration = 10.seconds,
    val channelConnectTimeout: Duration = 5.seconds,
    val socketConnectTimeout: Duration = 5.seconds,
    val socketIdleTimeout: Duration = 5.minutes,
    val channelIdleTimeout: Duration = 10.minutes,
    val defaultProxy: Proxy? = null,
    val maxPendingRequestsPerConnection: UInt = 1024u,
    val maxChannelHandlersInFlight: UInt = 1024u,
    val maxConnections: UInt = 512u,
    val channelQueueCapacity: UInt = 65535u,
    val TlsConfig: MkcTlsConfig = MkcTlsConfig(),
    val TlsByDefault: Boolean = false,
) {
    fun validate(): Result<Unit> {
        framerConfig.validate().onFailure { return Result.failure(it) }
        TlsConfig.validate().getOrElse { return Result.failure(it) }

        try {
            require(requestTimeout.isFinite()) { "Timeout must be finite" }
            require(requestTimeout.isPositive()) { "Timeout must be positive" }

            require(channelConnectTimeout.isFinite()) { "Timeout must be finite" }
            require(channelConnectTimeout.isPositive()) { "Timeout must be positive" }

            require(socketConnectTimeout.isFinite()) { "Timeout must be finite" }
            require(socketConnectTimeout.isPositive()) { "Timeout must be positive" }

            require(socketIdleTimeout.isFinite()) { "Timeout must be finite" }
            require(socketIdleTimeout.isPositive()) { "Timeout must be positive" }

            require(channelIdleTimeout.isFinite()) { "Timeout must be finite" }
            require(channelIdleTimeout.isPositive()) { "Timeout must be positive" }

            require(maxPendingRequestsPerConnection > 0u && maxPendingRequestsPerConnection <= 65535u) { "Requests limit must be in range from 1 to 65535" }
            require(maxChannelHandlersInFlight > 0u && maxChannelHandlersInFlight <= 65535u) { "Channel handlers limit must be in range from 1 to 65535" }
            require(maxConnections > 0u && maxConnections <= 65535u) { "Connections limit must be in range from 1 to 65535" }
            require(channelQueueCapacity > 0u && channelQueueCapacity <= 1048576u) { "Channel queue capacity must be in range from 1 to 1048576" }
        } catch (e: Exception) {
            return Result.failure(e)
        }
        return Result.success(Unit)
    }
}
