package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object CodecTestFixtures {
    val sampleOptions = listOf(
        MkcOption("token".encodeToByteArray(), byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())),
        MkcOption("client".encodeToByteArray(), "android".encodeToByteArray()),
    )

    fun request(
        opcode: RequestOpcode = RequestOpcode.Once,
        version: UByte = 1u,
        reqId: UInt = 0x11223344u,
        route: ByteArray = "ECHO".encodeToByteArray(),
        payload: ByteArray = "hello".encodeToByteArray(),
        options: List<MkcOption> = sampleOptions,
    ): Request = Request.create(opcode, version, reqId, route, payload, options)

    fun response(
        opcode: ResponseOpcode = ResponseOpcode.Ok,
        version: UByte = 1u,
        reqId: UInt = 0x11223344u,
        payload: ByteArray = "world".encodeToByteArray(),
        options: List<MkcOption> = sampleOptions,
    ): Response = Response(
        headers = ResponseHeaders(opcode, version, reqId),
        payload = payload,
        options = options,
    )

    fun permutations(values: List<Int>): List<List<Int>> {
        if (values.size <= 1) return listOf(values)
        return values.flatMap { first ->
            permutations(values - first).map { rest -> listOf(first) + rest }
        }
    }

    /** All ordered selections of [length] distinct values from [values]. */
    fun orderedSelections(values: List<Int>, length: Int): List<List<Int>> {
        if (length == 0) return listOf(emptyList())
        return values.flatMap { first ->
            orderedSelections(values - first, length - 1).map { rest -> listOf(first) + rest }
        }
    }

    fun hex(value: String): ByteArray = value
        .trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .map { it.toInt(16).toByte() }
        .toByteArray()

    /**
     * Builds a raw frame without using MkcCodec's encoder. Defaults mirror the
     * standard 17-byte header layout and are useful for malformed-frame tests.
     */
    fun rawFrame(
        opcode: Int,
        version: Int = 1,
        routeLength: Int = 0,
        optionsCount: Int = 0,
        reqId: UInt = 1u,
        optionsLength: UInt = 0u,
        payloadLength: UInt = 0u,
        body: ByteArray = byteArrayOf(),
        config: MkcFramerConfig = MkcFramerConfig(),
    ): ByteArray {
        val header = ByteArray(config.headerLength.toInt())
        header[config.opcodePos.toInt() - 1] = opcode.toByte()
        header[config.versionPos.toInt() - 1] = version.toByte()
        header[config.routeLengthPos.toInt() - 1] = routeLength.toByte()
        header[config.optionsCountPos.toInt() - 1] = optionsCount.toByte()

        val suffix = header.size - RESERVED_SUFFIX
        putUInt(header, suffix + (config.bigBytesConfig.reqIdOrder.toInt() - 1) * 4, reqId)
        putUInt(
            header,
            suffix + (config.bigBytesConfig.optionsLengthOrder.toInt() - 1) * 4,
            optionsLength,
        )
        putUInt(
            header,
            suffix + (config.bigBytesConfig.payloadLengthOrder.toInt() - 1) * 4,
            payloadLength,
        )
        return header + body
    }

    fun optionBytes(key: ByteArray, value: ByteArray, keyFirst: Boolean = true): ByteArray {
        val result = ByteBuffer.allocate(4 + key.size + value.size).order(ByteOrder.BIG_ENDIAN)
        result.putShort(key.size.toShort())
        result.putShort(value.size.toShort())
        if (keyFirst) {
            result.put(key)
            result.put(value)
        } else {
            result.put(value)
            result.put(key)
        }
        return result.array()
    }

    private fun putUInt(target: ByteArray, offset: Int, value: UInt) {
        target[offset] = (value shr 24).toByte()
        target[offset + 1] = (value shr 16).toByte()
        target[offset + 2] = (value shr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    fun customConfig(
        bigOrder: List<Int> = listOf(1, 2, 3),
        porOrder: List<Int> = listOf(1, 2, 3),
        smallPositions: List<Int> = listOf(1, 2, 3, 4),
        headerLength: UByte = 17u,
        optionsKeyFirst: Boolean = true,
        maxMessageLength: Int = 1_000_000,
    ) = MkcFramerConfig(
        maxMessageLength = maxMessageLength,
        headerLength = headerLength,
        opcodePos = smallPositions[0].toUByte(),
        versionPos = smallPositions[1].toUByte(),
        routeLengthPos = smallPositions[2].toUByte(),
        optionsCountPos = smallPositions[3].toUByte(),
        optionsKeyFirst = optionsKeyFirst,
        bigBytesConfig = BigBytesConfig(
            reqIdOrder = bigOrder[0].toUByte(),
            optionsLengthOrder = bigOrder[1].toUByte(),
            payloadLengthOrder = bigOrder[2].toUByte(),
        ),
        porConfig = PORConfig(
            routeOrder = porOrder[0].toUByte(),
            optionsOrder = porOrder[1].toUByte(),
            payloadOrder = porOrder[2].toUByte(),
        ),
    )
}
