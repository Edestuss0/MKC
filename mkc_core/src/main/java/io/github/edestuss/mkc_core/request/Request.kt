package io.github.edestuss.mkc_core.commands.request

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.options.MkcOptionAccess
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

const val MMA_VERSION = 2

class Request(
    val headers: RequestHeaders,
    val payload: ByteArray,
    val route: ByteArray,
    options: List<MkcOption> = emptyList(),
) {
    private val mutableOptions = options.toMutableList()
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

    fun payloadString(): String? = MkcOptionAccess.utf8(payload)
    fun routeString(): String? = MkcOptionAccess.utf8(route)

    fun getOptionRaw(key: String): ByteArray? = MkcOptionAccess.raw(options, key)
    fun getOptionString(key: String): String? = MkcOptionAccess.string(options, key)
    fun getOptionBoolean(key: String): Boolean? = MkcOptionAccess.boolean(options, key)

    fun getOptionByte(key: String): Byte? =
        MkcOptionAccess.number(options, key, Byte.SIZE_BYTES) { it.get() }

    fun getOptionUByte(key: String): UByte? =
        getOptionRaw(key)?.takeIf { it.size == UByte.SIZE_BYTES }?.get(0)?.toUByte()

    fun getOptionShort(key: String): Short? =
        MkcOptionAccess.number(options, key, Short.SIZE_BYTES) { it.short }

    fun getOptionUShort(key: String): UShort? =
        getOptionRaw(key)?.takeIf { it.size == UShort.SIZE_BYTES }
            ?.let { ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN).short.toUShort() }

    fun getOptionInt(key: String): Int? =
        MkcOptionAccess.number(options, key, Int.SIZE_BYTES) { it.int }

    fun getOptionUInt(key: String): UInt? =
        getOptionRaw(key)?.takeIf { it.size == UInt.SIZE_BYTES }
            ?.let { ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN).int.toUInt() }

    fun getOptionLong(key: String): Long? =
        MkcOptionAccess.number(options, key, Long.SIZE_BYTES) { it.long }

    fun getOptionULong(key: String): ULong? =
        getOptionRaw(key)?.takeIf { it.size == ULong.SIZE_BYTES }
            ?.let { ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN).long.toULong() }

    fun getOptionInt128(key: String) =
        getOptionRaw(key)?.takeIf { it.size == 16 }?.let(::BigInteger)

    fun getOptionUInt128(key: String) =
        getOptionRaw(key)?.takeIf { it.size == 16 }?.let { BigInteger(1, it) }

    fun getOptionFloat(key: String): Float? =
        MkcOptionAccess.number(options, key, Float.SIZE_BYTES) { it.float }

    fun getOptionDouble(key: String): Double? =
        MkcOptionAccess.number(options, key, Double.SIZE_BYTES) { it.double }

    private fun putOption(key: String, value: ByteArray) {
        val keyBytes = key.toByteArray(StandardCharsets.UTF_8)
        val existingIndex = mutableOptions.indexOfFirst { it.key.contentEquals(keyBytes) }
        val option = MkcOption(keyBytes, value.copyOf())

        if (existingIndex >= 0) {
            mutableOptions[existingIndex] = option
        } else {
            mutableOptions.add(option)
        }
    }


    override fun equals(other: Any?): Boolean =
        this === other || (other is Request &&
            headers == other.headers &&
            payload.contentEquals(other.payload) &&
            route.contentEquals(other.route) &&
            options == other.options)

    override fun hashCode(): Int {
        var result = headers.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + route.contentHashCode()
        result = 31 * result + options.hashCode()
        return result
    }

    companion object {
        fun create(
            opcode: RequestOpcode,
            reqId: UInt,
            route: ByteArray,
            payload: ByteArray = byteArrayOf(),
            options: List<MkcOption> = emptyList(),
        ): Request {
            require(route.size <= UByte.MAX_VALUE.toInt()) {
                "Route is longer than 255 bytes"
            }
            require(options.size <= UByte.MAX_VALUE.toInt()) {
                "Too many options"
            }

            val optionsLength = options.sumOf { option ->
                4L + option.key.size.toLong() + option.value.size.toLong()
            }
            require(optionsLength <= UInt.MAX_VALUE.toLong()) {
                "Options section is too large"
            }
            require(payload.size.toLong() <= UInt.MAX_VALUE.toLong()) {
                "Payload section is too large"
            }

            return Request(
                headers = RequestHeaders(
                    opcode = opcode,
                    version = MMA_VERSION.toUByte(),
                    reqId = reqId,
                ),
                payload = payload,
                route = route,
                options = options,
            )
        }
    }

    fun copy(
        headers: RequestHeaders = this.headers,
        payload: ByteArray = this.payload,
        route: ByteArray = this.route,
        options: List<MkcOption> = this.options,
    ): Request = Request(
        headers = headers,
        payload = payload,
        route = route,
        options = options,
    )
}
