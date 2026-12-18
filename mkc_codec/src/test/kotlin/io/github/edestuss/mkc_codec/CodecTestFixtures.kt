package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestHeaders
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode

/** Test-only wire builders. These deliberately do not call MkcCodec. */
internal object CodecTestFixtures {
    fun option(key: String, value: String) = MkcOption(
        key = key.encodeToByteArray(),
        value = value.encodeToByteArray(),
    )

    val sampleOptions = listOf(
        MkcOption("token".encodeToByteArray(), byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())),
        option("client", "android"),
    )

    fun request(
        opcode: RequestOpcode = RequestOpcode.Once,
        version: UByte = 2u,
        reqId: UInt = 0x11223344u,
        route: ByteArray = "ECHO".encodeToByteArray(),
        payload: ByteArray = "hello".encodeToByteArray(),
        options: List<MkcOption> = sampleOptions,
    ): Request {
        val optionsLength = options.sumOf { 4L + it.key.size + it.value.size }
        return Request(
            headers = RequestHeaders(
                opcode = opcode,
                version = version,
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

    fun response(
        opcode: ResponseOpcode = ResponseOpcode.Ok,
        version: UByte = 2u,
        reqId: UInt = 0x11223344u,
        route: ByteArray = "ECHO".encodeToByteArray(),
        payload: ByteArray = "world".encodeToByteArray(),
        options: List<MkcOption> = sampleOptions,
    ): Response = Response(
        headers = ResponseHeaders(opcode, version, reqId),
        payload = payload,
        options = options,
        route = route,
    )

    fun permutations(values: List<Int>): List<List<Int>> {
        if (values.size <= 1) return listOf(values)
        return values.flatMap { first ->
            permutations(values - first).map { rest -> listOf(first) + rest }
        }
    }

    /** All ordered selections of [length] distinct values. */
    fun orderedSelections(values: List<Int>, length: Int): List<List<Int>> {
        if (length == 0) return listOf(emptyList())
        return values.flatMap { first ->
            orderedSelections(values - first, length - 1).map { rest -> listOf(first) + rest }
        }
    }

    fun hex(value: String): ByteArray = value.trim()
        .split(Regex("\\s+"))
        .filter(String::isNotEmpty)
        .map { it.toInt(16).toByte() }
        .toByteArray()

    fun optionBytes(option: MkcOption, keyFirst: Boolean): ByteArray {
        val result = ByteArray(4 + option.key.size + option.value.size)
        putUShort(result, 0, option.key.size)
        putUShort(result, 2, option.value.size)
        var cursor = 4
        if (keyFirst) {
            option.key.copyInto(result, cursor)
            cursor += option.key.size
            option.value.copyInto(result, cursor)
        } else {
            option.value.copyInto(result, cursor)
            cursor += option.value.size
            option.key.copyInto(result, cursor)
        }
        return result
    }

    fun optionsBytes(options: List<MkcOption>, keyFirst: Boolean): ByteArray {
        val size = options.sumOf { 4 + it.key.size + it.value.size }
        val result = ByteArray(size)
        var cursor = 0
        options.forEach { option ->
            val bytes = optionBytes(option, keyFirst)
            bytes.copyInto(result, cursor)
            cursor += bytes.size
        }
        return result
    }

    /** Independent request-frame builder used as an encoder oracle. */
    fun expectedRequestFrame(request: Request, config: MkcFramerConfig): ByteArray {
        val optionBytes = optionsBytes(request.options, config.optionsKeyFirst)
        val sections = arrayOf(
            request.route,
            optionBytes,
            request.payload,
        )
        val orders = listOf(
            config.porConfig.routeOrder.toInt(),
            config.porConfig.optionsOrder.toInt(),
            config.porConfig.payloadOrder.toInt(),
        )
        val body = ByteArray(sections.sumOf { it.size })
        var cursor = 0
        for (order in 1..3) {
            val index = orders.indexOf(order)
            val section = sections[index]
            section.copyInto(body, cursor)
            cursor += section.size
        }

        return rawFrame(
            opcode = request.headers.opcode.wireValue.toInt(),
            version = request.headers.version.toInt(),
            routeLength = request.route.size,
            optionsCount = request.options.size,
            reqId = request.headers.reqId,
            optionsLength = optionBytes.size.toUInt(),
            payloadLength = request.payload.size.toUInt(),
            body = body,
            config = config,
        )
    }

    /** Builds a response frame from semantic fields without using MkcCodec. */
    fun responseFrame(response: Response, config: MkcFramerConfig = MkcFramerConfig()): ByteArray {
        val optionBytes = optionsBytes(response.options, config.optionsKeyFirst)
        val sections = arrayOf(response.route, optionBytes, response.payload)
        val orders = listOf(
            config.porConfig.routeOrder.toInt(),
            config.porConfig.optionsOrder.toInt(),
            config.porConfig.payloadOrder.toInt(),
        )
        val body = ByteArray(sections.sumOf { it.size })
        var cursor = 0
        for (order in 1..3) {
            val section = sections[orders.indexOf(order)]
            section.copyInto(body, cursor)
            cursor += section.size
        }

        return rawFrame(
            opcode = response.headers.opcode.wireValue.toInt(),
            version = response.headers.version.toInt(),
            routeLength = response.route.size,
            optionsCount = response.options.size,
            reqId = response.headers.reqId,
            optionsLength = optionBytes.size.toUInt(),
            payloadLength = response.payload.size.toUInt(),
            body = body,
            config = config,
        )
    }

    /**
     * Writes only the header fields and appends the supplied body. Useful for
     * malformed/truncated response fixtures. Header integers are big-endian.
     */
    fun rawFrame(
        opcode: Int,
        version: Int = 2,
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
        putUInt(
            header,
            suffix + (config.bigBytesConfig.reqIdOrder.toInt() - 1) * 4,
            reqId,
        )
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

    fun customConfig(
        bigOrder: List<Int> = listOf(3, 1, 2),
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

    private fun putUShort(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 8).toByte()
        target[offset + 1] = value.toByte()
    }

    private fun putUInt(target: ByteArray, offset: Int, value: UInt) {
        target[offset] = (value shr 24).toByte()
        target[offset + 1] = (value shr 16).toByte()
        target[offset + 2] = (value shr 8).toByte()
        target[offset + 3] = value.toByte()
    }
}
