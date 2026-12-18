package io.github.edestuss.mkc_core.options

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.options.MkcOptionAccess
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class OptionsBuilder {
    private val mutableOptions = mutableListOf<MkcOption>()
    val options: List<MkcOption> get() = mutableOptions

    fun setOptionRaw(key: String, value: ByteArray) = putOption(key, value)
    fun setOptionString(key: String, value: String) =
        putOption(key, value.toByteArray(StandardCharsets.UTF_8))

    fun setOptionBoolean(key: String, value: Boolean) =
        putOption(key, byteArrayOf(if (value) 1 else 0))

    fun setOptionByte(key: String, value: Byte) = putOption(key, byteArrayOf(value))
    fun setOptionUByte(key: String, value: UByte) = putOption(key, byteArrayOf(value.toByte()))
    fun setOptionShort(key: String, value: Short) =
        putOption(key, ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(value).array())

    fun setOptionUShort(key: String, value: UShort) =
        putOption(
            key,
            ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(value.toShort()).array()
        )

    fun setOptionInt(key: String, value: Int) =
        putOption(key, ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array())

    fun setOptionUInt(key: String, value: UInt) =
        putOption(
            key,
            ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value.toInt()).array()
        )

    fun setOptionLong(key: String, value: Long) =
        putOption(key, ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(value).array())

    fun setOptionULong(key: String, value: ULong) =
        putOption(
            key,
            ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(value.toLong()).array()
        )

    fun setOptionInt128(key: String, value: BigInteger) =
        putOption(key, MkcOptionAccess.signed128(value))

    fun setOptionUInt128(key: String, value: BigInteger) =
        putOption(key, MkcOptionAccess.unsigned128(value))

    fun setOptionFloat(key: String, value: Float) =
        putOption(key, ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putFloat(value).array())

    fun setOptionDouble(key: String, value: Double) =
        putOption(key, ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(value).array())

    private fun putOption(key: String, value: ByteArray): OptionsBuilder {
        val keyBytes = key.toByteArray(StandardCharsets.UTF_8)
        val existingIndex = mutableOptions.indexOfFirst { it.key.contentEquals(keyBytes) }
        val option = MkcOption(keyBytes, value.copyOf())

        if (existingIndex >= 0) {
            mutableOptions[existingIndex] = option
        } else {
            mutableOptions.add(option)
        }
        return this
    }

    fun build(): List<MkcOption> = options.toList()

}