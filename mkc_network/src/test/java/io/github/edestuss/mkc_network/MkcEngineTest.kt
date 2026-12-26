package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_network.config.MkcTlsConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** Pure runtime/configuration tests. Network behavior lives in MkcEngineNetworkTest. */
class MkcEngineTest {

    @Test
    fun invalidFramerConfigurationPreventsEngineCreation() {
        val result = MkcEngine.init(
            MkcConfig(
                framerConfig = MkcFramerConfig(headerLength = 1u),
            ),
        )

        assertTrue(result.isFailure)
    }

    @Test
    fun invalidTlsConfigurationPreventsEngineCreation() {
        val result = MkcEngine.init(
            MkcConfig(
                framerConfig = MkcFramerConfig(),
                tlsConfig = MkcTlsConfig(
                    enabledProtocols = listOf("TLSv1.1"),
                    handshakeTimeout = 2.seconds,
                ),
            ),
        )

        assertTrue(result.isFailure)
    }

    @Test
    fun closeIsIdempotentAndRejectsFutureOperations() {
        val engine = MkcEngine.init(
            MkcConfig(framerConfig = MkcFramerConfig()),
        ).getOrThrow()

        engine.close()
        engine.close()

        assertTrue(engine.isClosed)
        assertFalse(engine.isRunning)
        assertTrue(
            engine.registerChannelCallback("AFTER_CLOSE") { }.isFailure,
        )
    }

    @Test
    fun changeConfigAfterCloseIsRejected() {
        val engine = MkcEngine.init(
            MkcConfig(framerConfig = MkcFramerConfig()),
        ).getOrThrow()
        engine.close()

        val error = runCatching {
            engine.changeConfig(MkcFramerConfig(headerLength = 35u))
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
    }
}
