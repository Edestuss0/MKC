package io.github.edestuss.mkc_network.config

import javax.net.ssl.SSLContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class MkcTlsConfig(
    val sslContext: SSLContext? = null,
    val enabledProtocols: List<String> = listOf("TLSv1.3", "TLSv1.2"),
    val handshakeTimeout: Duration = 10.seconds
) {
    fun validate(): Result<Unit> {
        try {
            require(enabledProtocols.isNotEmpty()) {
                "At least one TLS protocol must be enabled"
            }

            require(enabledProtocols.distinct().size == enabledProtocols.size) {
                "TLS protocols must not contain duplicates"
            }

            require(
                enabledProtocols.all {
                    it == "TLSv1.2" || it == "TLSv1.3"
                }
            ) {
                "Only TLS 1.2 and TLS 1.3 are supported"
            }

            require(handshakeTimeout.isFinite() && handshakeTimeout.isPositive()) {
                "TLS handshake timeout must be finite and positive"
            }

            require(
                handshakeTimeout.inWholeMilliseconds in
                        1..Int.MAX_VALUE.toLong()
            ) {
                "TLS handshake timeout must fit into socket timeout range"
            }
            return Result.success(Unit)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }
}
