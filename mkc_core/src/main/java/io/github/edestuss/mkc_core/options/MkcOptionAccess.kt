package io.github.edestuss.mkc_core.commands.options

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

internal object MkcOptionAccess {
    fun raw(options: List<MkcOption>, key: String): ByteArray? {
        val keyBytes = key.toByteArray(StandardCharsets.UTF_8)
        return options.firstOrNull { it.key.contentEquals(keyBytes) }
            ?.value
            ?.copyOf()
    }

    fun string(options: List<MkcOption>, key: String): String? =
        raw(options, key)?.let(::utf8)

    fun utf8(bytes: ByteArray): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    fun boolean(options: List<MkcOption>, key: String): Boolean? {
        val bytes = raw(options, key) ?: return null
        if (bytes.size != 1) return null

        return when (bytes[0]) {
            0.toByte() -> false
            1.toByte() -> true
            else -> null
        }
    }

    fun <T> number(
        options: List<MkcOption>,
        key: String,
        expectedSize: Int,
        read: (ByteBuffer) -> T,
    ): T? {
        val bytes = raw(options, key) ?: return null
        if (bytes.size != expectedSize) return null
        return read(ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN))
    }

    fun signed128(value: BigInteger): ByteArray {
        val min = BigInteger.ONE.shiftLeft(127).negate()
        val max = BigInteger.ONE.shiftLeft(127).subtract(BigInteger.ONE)
        require(value in min..max) { "Signed 128-bit value is out of range" }
        return toFixedWidth(
            source = value.toByteArray(),
            size = 16,
            fill = if (value.signum() < 0) 0xFF.toByte() else 0,
        )
    }

    fun unsigned128(value: BigInteger): ByteArray {
        val max = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE)
        require(value.signum() >= 0 && value <= max) {
            "Unsigned 128-bit value is out of range"
        }

        val raw = value.toByteArray().let { bytes ->
            if (bytes.size == 17 && bytes[0] == 0.toByte()) {
                bytes.copyOfRange(1, bytes.size)
            } else {
                bytes
            }
        }
        return toFixedWidth(source = raw, size = 16, fill = 0)
    }

    private fun toFixedWidth(source: ByteArray, size: Int, fill: Byte): ByteArray {
        require(source.size <= size) { "Integer does not fit in $size bytes" }
        val prefixLength = size - source.size
        return ByteArray(size) { index ->
            if (index < prefixLength) fill else source[index - prefixLength]
        }
    }
}
