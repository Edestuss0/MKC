package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MkcFramerConfigTest {
    @Test
    fun `default config and nested configs are valid`() {
        assertTrue(MkcFramerConfig().validate().isSuccess)
        assertTrue(BigBytesConfig().validate().isSuccess)
        assertTrue(PORConfig().validate().isSuccess)
        MkcCodec()
    }

    @Test
    fun `every header length from minimum to UByte maximum is valid`() {
        for (length in MIN_HEADER_LEN..UByte.MAX_VALUE.toInt()) {
            val config = MkcFramerConfig(headerLength = length.toUByte())
            assertTrue(config.validate().isSuccess, "headerLength=$length")
            MkcCodec(config)
        }
    }

    @Test
    fun `header lengths below minimum are rejected`() {
        for (length in 0 until MIN_HEADER_LEN) {
            val config = MkcFramerConfig(headerLength = length.toUByte())
            assertFalse(config.validate().isSuccess, "headerLength=$length")
        }
    }

    @Test
    fun `max message length must be positive`() {
        listOf(Int.MIN_VALUE, -1, 0).forEach { length ->
            assertFalse(MkcFramerConfig(maxMessageLength = length).validate().isSuccess)
        }
    }

    @Test
    fun `header plus maximum message length must fit Int`() {
        assertFalse(MkcFramerConfig(maxMessageLength = Int.MAX_VALUE).validate().isSuccess)
        assertFalse(
            MkcFramerConfig(maxMessageLength = Int.MAX_VALUE - 16).validate().isSuccess
        )
        assertTrue(
            MkcFramerConfig(maxMessageLength = Int.MAX_VALUE - MIN_HEADER_LEN).validate().isSuccess
        )
    }

    @Test
    fun `all valid selections of four small header positions are accepted`() {
        val selections = CodecTestFixtures.orderedSelections((1..5).toList(), 4)
        assertEquals(120, selections.size)
        selections.forEach { positions ->
            val config = CodecTestFixtures.customConfig(smallPositions = positions)
            assertTrue(config.validate().isSuccess, "positions=$positions")
        }
    }

    @Test
    fun `small field positions reject zero and positions outside the non-reserved header`() {
        val invalid = listOf(
            listOf(0, 2, 3, 4),
            listOf(1, 0, 3, 4),
            listOf(1, 2, 0, 4),
            listOf(1, 2, 3, 0),
            listOf(6, 2, 3, 4), // 17-byte header has positions 1..5 available.
            listOf(1, 6, 3, 4),
            listOf(1, 2, 6, 4),
            listOf(1, 2, 3, 6),
        )
        invalid.forEach { positions ->
            assertFalse(
                CodecTestFixtures.customConfig(smallPositions = positions).validate().isSuccess,
                "positions=$positions",
            )
        }
    }

    @Test
    fun `small header positions must be unique`() {
        val invalid = listOf(
            listOf(1, 1, 3, 4),
            listOf(1, 2, 2, 4),
            listOf(1, 2, 3, 3),
            listOf(4, 2, 3, 4),
        )
        invalid.forEach { positions ->
            assertFalse(
                CodecTestFixtures.customConfig(smallPositions = positions).validate().isSuccess
            )
        }
    }

    @Test
    fun `header positions are validated against the actual header length`() {
        val valid = MkcFramerConfig(
            headerLength = 18u,
            opcodePos = 6u,
            versionPos = 2u,
            routeLengthPos = 3u,
            optionsCountPos = 4u,
        )
        val invalid = valid.copy(opcodePos = 7u)
        assertTrue(valid.validate().isSuccess)
        assertFalse(invalid.validate().isSuccess)
    }

    @Test
    fun `all six big bytes permutations are valid`() {
        val permutations = CodecTestFixtures.permutations(listOf(1, 2, 3))
        assertEquals(6, permutations.size)
        permutations.forEach { order ->
            val config = BigBytesConfig(
                reqIdOrder = order[0].toUByte(),
                optionsLengthOrder = order[1].toUByte(),
                payloadLengthOrder = order[2].toUByte(),
            )
            assertTrue(config.validate().isSuccess, "$config")
        }
    }

    @Test
    fun `big bytes orders reject out of range and duplicate positions`() {
        val invalid = listOf(
            BigBytesConfig(0u, 2u, 3u),
            BigBytesConfig(4u, 2u, 3u),
            BigBytesConfig(255u, 2u, 3u),
            BigBytesConfig(1u, 1u, 3u),
            BigBytesConfig(1u, 2u, 2u),
        )
        invalid.forEach { assertFalse(it.validate().isSuccess, "$it") }
    }

    @Test
    fun `all six body section permutations are valid`() {
        val permutations = CodecTestFixtures.permutations(listOf(1, 2, 3))
        assertEquals(6, permutations.size)
        permutations.forEach { order ->
            val config = PORConfig(
                routeOrder = order[0].toUByte(),
                optionsOrder = order[1].toUByte(),
                payloadOrder = order[2].toUByte(),
            )
            assertTrue(config.validate().isSuccess, "$config")
        }
    }

    @Test
    fun `body section orders reject out of range and duplicate positions`() {
        val invalid = listOf(
            PORConfig(0u, 2u, 3u),
            PORConfig(4u, 2u, 3u),
            PORConfig(1u, 1u, 3u),
            PORConfig(1u, 2u, 2u),
            PORConfig(255u, 2u, 3u),
        )
        invalid.forEach { assertFalse(it.validate().isSuccess, "$it") }
    }

    @Test
    fun `invalid nested config makes codec construction fail`() {
        val invalidBigBytes = MkcFramerConfig(
            bigBytesConfig = BigBytesConfig(
                reqIdOrder = 1u,
                optionsLengthOrder = 1u,
                payloadLengthOrder = 3u
            ),
        )
        val invalidPor = MkcFramerConfig(
            porConfig = PORConfig(routeOrder = 1u, optionsOrder = 1u, payloadOrder = 3u),
        )
        assertFalse(invalidBigBytes.validate().isSuccess)
        assertFalse(invalidPor.validate().isSuccess)
        kotlin.test.assertFailsWith<MkcCodecException.InvalidConfiguration> {
            MkcCodec(
                invalidBigBytes
            )
        }
        kotlin.test.assertFailsWith<MkcCodecException.InvalidConfiguration> { MkcCodec(invalidPor) }
    }
}
