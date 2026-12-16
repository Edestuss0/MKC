package io.github.edestuss.mkc_core.commands.request

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.options.MkcOptionAccess
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder

const val MMA_VERSION = 2

data class Request(
    val headers: RequestHeaders,
    val payload: ByteArray,
    val route: ByteArray,
    val options: List<MkcOption> = emptyList(),
) {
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
                    payloadLength = payload.size.toUInt(),
                    routeLength = route.size.toUByte(),
                    optionsLength = optionsLength.toUInt(),
                    optionsCount = options.size.toUByte(),
                ),
                payload = payload,
                route = route,
                options = options,
            )
        }
    }
}
