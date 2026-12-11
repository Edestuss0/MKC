package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig

const val MIN_HEADER_LEN: Int = 17
const val RESERVED_SUFFIX: Int = 12

data class MkcFramerConfig(
    val maxMessageLength: Int = 10_000_000,
    val headerLength: UByte = MIN_HEADER_LEN.toUByte(),

    val opcodePos: UByte = 1u,
    val versionPos: UByte = 2u,
    val routeLengthPos: UByte = 3u,
    val optionsCountPos: UByte = 4u,

    val optionsKeyFirst: Boolean = true,

    val bigBytesConfig: BigBytesConfig = BigBytesConfig(),
    val porConfig: PORConfig = PORConfig(),
) {
    fun validate(): Result<Unit> {
        if (maxMessageLength < 1) {
            return Result.failure(
                IllegalArgumentException("maxMessageLength must be greater than zero")
            )
        }

        val headerSize = headerLength.toInt()
        if (headerSize < MIN_HEADER_LEN) {
            return Result.failure(
                IllegalArgumentException("headerLength must be at least $MIN_HEADER_LEN")
            )
        }
        if (maxMessageLength.toLong() + headerSize.toLong() > Int.MAX_VALUE.toLong()) {
            return Result.failure(
                IllegalArgumentException("headerLength + maxMessageLength exceeds Int.MAX_VALUE")
            )
        }

        val positions = listOf(opcodePos, versionPos, routeLengthPos, optionsCountPos)
        val maxSmallPosition = headerSize - RESERVED_SUFFIX
        if (positions.any { it.toInt() !in 1..maxSmallPosition }) {
            return Result.failure(
                IllegalArgumentException(
                    "Small header positions must be in range 1..$maxSmallPosition"
                )
            )
        }
        if (positions.toSet().size != positions.size) {
            return Result.failure(
                IllegalArgumentException("Small header positions must be unique")
            )
        }

        bigBytesConfig.validate().onFailure { return Result.failure(it) }
        porConfig.validate().onFailure { return Result.failure(it) }

        return Result.success(Unit)
    }
}
