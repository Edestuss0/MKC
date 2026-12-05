package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MkcFramerConfigTest {
    @Test
    fun `default configuration is valid`() {
        assertTrue(MkcFramerConfig().validate().isSuccess)
        assertTrue(BigBytesConfig().validate().isSuccess)
        assertTrue(PORConfig().validate().isSuccess)
    }

    @Test
    fun `header lengths from minimum through maximum are valid`() {
        for (length in listOf(17, 18, 32, 128, 255)) {
            val config = MkcFramerConfig(
                headerLength = length.toUByte(),
                opcodePos = 1u,
                versionPos = 2u,
                routeLengthPos = 3u,
                optionsCountPos = 4u,
            )
            assertTrue(config.validate().isSuccess, "headerLength=$length")
            MkcCodec(config)
        }
    }

    @Test
    fun `zero and negative max message lengths are rejected`() {
        assertFalse(MkcFramerConfig(maxMessageLength = 0).validate().isSuccess)
        assertFalse(MkcFramerConfig(maxMessageLength = -1).validate().isSuccess)
    }

    @Test
    fun `header shorter than minimum is rejected`() {
        for (length in 0..16) {
            assertFalse(
                MkcFramerConfig(headerLength = length.toUByte()).validate().isSuccess,
                "headerLength=$length",
            )
        }
    }

    @Test
    fun `small header positions must be nonzero and before reserved suffix`() {
        val invalidPositions = listOf(
            listOf(0, 2, 3, 4),
            listOf(1, 0, 3, 4),
            listOf(1, 2, 0, 4),
            listOf(1, 2, 3, 0),
            listOf(6, 2, 3, 4), // max valid position is 5 for a 17-byte header
            listOf(1, 7, 3, 4),
            listOf(1, 2, 8, 4),
            listOf(1, 2, 3, 9),
        )
        for (positions in invalidPositions) {
            val config = CodecTestFixtures.customConfig(smallPositions = positions)
            assertFalse(config.validate().isSuccess, "positions=$positions")
        }
    }

    @Test
    fun `small header positions must be unique`() {
        val invalidPositions = listOf(
            listOf(1, 1, 3, 4),
            listOf(1, 2, 2, 4),
            listOf(1, 2, 3, 3),
            listOf(4, 2, 3, 4),
        )
        invalidPositions.forEach { positions ->
            assertFalse(
                CodecTestFixtures.customConfig(smallPositions = positions).validate().isSuccess,
                "positions=$positions",
            )
        }
    }

    @Test
    fun `big bytes positions reject out of range and duplicates`() {
        val invalid = listOf(
            BigBytesConfig(0u, 2u, 3u),
            BigBytesConfig(4u, 2u, 3u),
            BigBytesConfig(1u, 1u, 3u),
            BigBytesConfig(1u, 2u, 2u),
            BigBytesConfig(3u, 2u, 3u),
        )
        invalid.forEach { assertFalse(it.validate().isSuccess, "$it") }
    }

    @Test
    fun `body section order rejects out of range and duplicates`() {
        val invalid = listOf(
            PORConfig(0u, 2u, 3u),
            PORConfig(4u, 2u, 3u),
            PORConfig(1u, 1u, 3u),
            PORConfig(1u, 2u, 2u),
            PORConfig(3u, 2u, 3u),
        )
        invalid.forEach { assertFalse(it.validate().isSuccess, "$it") }
    }

    @Test
    fun `all permutations of big bytes and body orders are valid`() {
        val permutations = CodecTestFixtures.permutations(listOf(1, 2, 3))
        assertEquals(6, permutations.size)

        permutations.forEach { order ->
            val big = BigBytesConfig(
                reqIdOrder = order[0].toUByte(),
                optionsLengthOrder = order[1].toUByte(),
                payloadLengthOrder = order[2].toUByte(),
            )
            val por = PORConfig(
                routeOrder = order[0].toUByte(),
                optionsOrder = order[1].toUByte(),
                payloadOrder = order[2].toUByte(),
            )
            assertTrue(big.validate().isSuccess)
            assertTrue(por.validate().isSuccess)
        }
    }

    @Test
    fun `header plus maximum body must fit an Int sized buffer`() {
        val invalid = MkcFramerConfig(maxMessageLength = Int.MAX_VALUE)
        assertFalse(invalid.validate().isSuccess)
    }
}
