package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import java.nio.BufferOverflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ReadOnlyBufferException

class MkcCodec(
    config: MkcFramerConfig = MkcFramerConfig(),
) {
    @Volatile
    private var layout: CodecLayout = CodecLayout.create(config, generation = 0L)

    val config: MkcFramerConfig
        get() = layout.config

    @Synchronized
    fun changeConfig(newConfig: MkcFramerConfig) {
        val current = layout
        if (current.generation == Long.MAX_VALUE) {
            throw MkcCodecException.InvalidConfiguration(
                "Codec configuration generation is exhausted",
            )
        }

        val replacement = CodecLayout.create(
            config = newConfig,
            generation = current.generation + 1L,
        )

        layout = replacement
    }

    fun encodeRequest(request: Request): ByteArray {
        val current = layout
        val sizes = calculateRequestSizes(request, current)
        val result = ByteArray(sizes.frameLength)
        encodeRequestInto(request, ByteBuffer.wrap(result), current, sizes)
        return result
    }

    fun encodeRequest(request: Request, destination: ByteBuffer): Int {
        val current = layout
        val sizes = calculateRequestSizes(request, current)
        return encodeRequestInto(request, destination, current, sizes)
    }

    fun decodeResponse(source: ByteBuffer): Response? = decodeResponse(source, layout)

    fun newResponseStreamDecoder(
        initialCapacity: Int = DEFAULT_STREAM_BUFFER_SIZE,
    ): MkcResponseStreamDecoder {
        require(initialCapacity > 0) { "initialCapacity must be positive" }
        return MkcResponseStreamDecoder(this, initialCapacity)
    }

    internal fun currentLayout(): CodecLayout = layout

    internal fun decodeResponse(source: ByteBuffer, current: CodecLayout): Response? {
        val frameStart = source.position()
        if (source.remaining() < current.headerSize) return null

        val header = readResponseHeader(source, frameStart, current)
        validateOptionsHeader(header.optionsCount, header.optionsLength, header.reqId)

        val bodyLength = checkedBodyLength(
            routeLength = header.routeLength.toLong(),
            optionsLength = header.optionsLength.toLong(),
            payloadLength = header.payloadLength.toLong(),
            maxMessageLength = current.config.maxMessageLength,
            reqId = header.reqId,
        )
        val frameLength = current.headerSize + bodyLength

        if (source.remaining() < frameLength) return null

        var cursor = frameStart + current.headerSize
        var route = EMPTY_BYTES
        var options: List<MkcOption> = emptyList()
        var payload = EMPTY_BYTES

        for (order in 1..3) {
            when (order) {
                current.routeOrder -> {
                    val length = header.routeLength
                    route = copyRange(source, cursor, length)
                    cursor += length
                }

                current.optionsOrder -> {
                    val length = header.optionsLength.toInt()
                    options = decodeOptions(
                        source = source,
                        start = cursor,
                        length = length,
                        count = header.optionsCount,
                        reqId = header.reqId,
                        keyFirst = current.config.optionsKeyFirst,
                    )
                    cursor += length
                }

                current.payloadOrder -> {
                    val length = header.payloadLength.toInt()
                    payload = copyRange(source, cursor, length)
                    cursor += length
                }
            }
        }

        if (cursor != frameStart + frameLength) {
            throw MkcCodecException.InvalidFrame(
                "Decoded sections do not match the declared frame length",
                header.reqId,
            )
        }

        source.position(frameStart + frameLength)
        return Response(
            headers = ResponseHeaders(
                opcode = header.opcode,
                version = header.version,
                reqId = header.reqId,
            ),
            payload = payload,
            options = options,
            route = route,
        )
    }

    private fun calculateRequestSizes(request: Request, current: CodecLayout): RequestSizes {
        val routeLength = request.route.size
        if (routeLength > UByte.MAX_VALUE.toInt()) {
            throw MkcCodecException.InvalidFrame(
                "Route is longer than 255 bytes",
                request.headers.reqId,
            )
        }

        val optionCount = request.options.size
        if (optionCount > UByte.MAX_VALUE.toInt()) {
            throw MkcCodecException.InvalidFrame(
                "Too many options: $optionCount",
                request.headers.reqId,
            )
        }

        var optionsLength = 0L
        for (option in request.options) {
            val keyLength = option.key.size
            val valueLength = option.value.size

            if (keyLength == 0 || valueLength == 0) {
                throw MkcCodecException.InvalidFrame(
                    "Option key and value cannot be empty",
                    request.headers.reqId,
                )
            }
            if (keyLength > UShort.MAX_VALUE.toInt() || valueLength > UShort.MAX_VALUE.toInt()) {
                throw MkcCodecException.InvalidFrame(
                    "Option key or value is longer than 65535 bytes",
                    request.headers.reqId,
                )
            }

            optionsLength += OPTION_LENGTH_PREFIX_SIZE.toLong() + keyLength + valueLength
        }

        if (optionsLength > Int.MAX_VALUE.toLong()) {
            throw MkcCodecException.MessageTooLarge(optionsLength, request.headers.reqId)
        }

        val payloadLength = request.payload.size
        val bodyLength = checkedBodyLength(
            routeLength = routeLength.toLong(),
            optionsLength = optionsLength,
            payloadLength = payloadLength.toLong(),
            maxMessageLength = current.config.maxMessageLength,
            reqId = request.headers.reqId,
        )

        return RequestSizes(
            routeLength = routeLength,
            optionsLength = optionsLength.toInt(),
            payloadLength = payloadLength,
            optionCount = optionCount,
            frameLength = current.headerSize + bodyLength,
        )
    }

    private fun encodeRequestInto(
        request: Request,
        destination: ByteBuffer,
        current: CodecLayout,
        sizes: RequestSizes,
    ): Int {
        if (destination.isReadOnly) throw ReadOnlyBufferException()
        if (destination.remaining() < sizes.frameLength) throw BufferOverflowException()

        val destinationStart = destination.position()
        val target = destination.slice().order(ByteOrder.BIG_ENDIAN)
        target.limit(sizes.frameLength)

        for (index in 0 until current.headerSize) {
            target.put(index, 0.toByte())
        }

        writeHeader(
            target = target,
            current = current,
            opcode = request.headers.opcode.wireValue,
            version = request.headers.version,
            routeLength = sizes.routeLength,
            optionsCount = sizes.optionCount,
            optionsLength = sizes.optionsLength,
            payloadLength = sizes.payloadLength,
            reqId = request.headers.reqId,
        )

        target.position(current.headerSize)
        writeRequestBody(target, request, current)

        destination.position(destinationStart + sizes.frameLength)
        return sizes.frameLength
    }

    private fun writeHeader(
        target: ByteBuffer,
        current: CodecLayout,
        opcode: UByte,
        version: UByte,
        routeLength: Int,
        optionsCount: Int,
        optionsLength: Int,
        payloadLength: Int,
        reqId: UInt,
    ) {
        target.put(current.opcodeOffset, opcode.toByte())
        target.put(current.versionOffset, version.toByte())
        target.put(current.routeLengthOffset, routeLength.toByte())
        target.put(current.optionsCountOffset, optionsCount.toByte())

        target.putInt(current.reqIdOffset, reqId.toInt())
        target.putInt(current.optionsLengthOffset, optionsLength)
        target.putInt(current.payloadLengthOffset, payloadLength)
    }

    private fun writeRequestBody(
        target: ByteBuffer,
        request: Request,
        current: CodecLayout,
    ) {
        for (order in 1..3) {
            when (order) {
                current.routeOrder -> target.put(request.route)
                current.optionsOrder -> writeOptions(
                    target = target,
                    options = request.options,
                    keyFirst = current.config.optionsKeyFirst,
                )
                current.payloadOrder -> target.put(request.payload)
            }
        }
    }

    private fun writeOptions(
        target: ByteBuffer,
        options: List<MkcOption>,
        keyFirst: Boolean,
    ) {
        for (option in options) {
            target.putShort(option.key.size.toShort())
            target.putShort(option.value.size.toShort())

            if (keyFirst) {
                target.put(option.key)
                target.put(option.value)
            } else {
                target.put(option.value)
                target.put(option.key)
            }
        }
    }

    private fun readResponseHeader(
        source: ByteBuffer,
        frameStart: Int,
        current: CodecLayout,
    ): ParsedResponseHeader {
        val view = source.duplicate().order(ByteOrder.BIG_ENDIAN)

        val opcodeByte = view.get(frameStart + current.opcodeOffset).toUByte()
        val opcode = ResponseOpcode.fromWire(opcodeByte)
            ?: throw MkcCodecException.InvalidFrame(
                "Unsupported response opcode: $opcodeByte",
            )

        val version = view.get(frameStart + current.versionOffset).toUByte()
        val routeLength = view.get(frameStart + current.routeLengthOffset).toInt() and 0xFF
        val optionsCount = view.get(frameStart + current.optionsCountOffset).toInt() and 0xFF

        val reqId = view.getInt(frameStart + current.reqIdOffset).toUInt()
        val optionsLength = view.getInt(frameStart + current.optionsLengthOffset).toUInt().toLong()
        val payloadLength = view.getInt(frameStart + current.payloadLengthOffset).toUInt().toLong()

        return ParsedResponseHeader(
            opcode = opcode,
            version = version,
            routeLength = routeLength,
            optionsCount = optionsCount,
            optionsLength = optionsLength,
            payloadLength = payloadLength,
            reqId = reqId,
        )
    }

    private fun decodeOptions(
        source: ByteBuffer,
        start: Int,
        length: Int,
        count: Int,
        reqId: UInt,
        keyFirst: Boolean,
    ): List<MkcOption> {
        if (count == 0) {
            if (length != 0) {
                throw MkcCodecException.InvalidFrame(
                    "Options count is zero but options length is not zero",
                    reqId,
                )
            }
            return emptyList()
        }

        if (length < count * MIN_OPTION_ENTRY_SIZE) {
            throw MkcCodecException.InvalidFrame("Options section is too short", reqId)
        }

        val view = source.duplicate().order(ByteOrder.BIG_ENDIAN)
        view.position(start)
        view.limit(start + length)

        val result = ArrayList<MkcOption>(count)
        repeat(count) {
            if (view.remaining() < OPTION_LENGTH_PREFIX_SIZE) {
                throw MkcCodecException.InvalidFrame("Truncated option length prefix", reqId)
            }

            val keyLength = view.short.toInt() and 0xFFFF
            val valueLength = view.short.toInt() and 0xFFFF
            if (keyLength == 0 || valueLength == 0) {
                throw MkcCodecException.InvalidFrame("Option key and value cannot be empty", reqId)
            }

            val dataLength = keyLength.toLong() + valueLength.toLong()
            if (dataLength > view.remaining().toLong()) {
                throw MkcCodecException.InvalidFrame("Option data exceeds its section", reqId)
            }

            val key: ByteArray
            val value: ByteArray
            if (keyFirst) {
                key = ByteArray(keyLength)
                value = ByteArray(valueLength)
                view.get(key)
                view.get(value)
            } else {
                value = ByteArray(valueLength)
                key = ByteArray(keyLength)
                view.get(value)
                view.get(key)
            }
            result += MkcOption(key, value)
        }

        if (view.hasRemaining()) {
            throw MkcCodecException.InvalidFrame("Trailing bytes in options section", reqId)
        }

        return result
    }

    private fun validateOptionsHeader(
        optionsCount: Int,
        optionsLength: Long,
        reqId: UInt,
    ) {
        if (optionsCount == 0 && optionsLength != 0L) {
            throw MkcCodecException.InvalidFrame(
                "Options count is zero but options length is not zero",
                reqId,
            )
        }

        val minimumLength = optionsCount.toLong() * MIN_OPTION_ENTRY_SIZE
        if (optionsCount != 0 && optionsLength < minimumLength) {
            throw MkcCodecException.InvalidFrame(
                "Options section is too short for options_count",
                reqId,
            )
        }
    }

    private fun checkedBodyLength(
        routeLength: Long,
        optionsLength: Long,
        payloadLength: Long,
        maxMessageLength: Int,
        reqId: UInt?,
    ): Int {
        val bodyLength = routeLength + optionsLength + payloadLength
        if (bodyLength > maxMessageLength.toLong() || bodyLength > Int.MAX_VALUE.toLong()) {
            throw MkcCodecException.MessageTooLarge(bodyLength, reqId)
        }
        return bodyLength.toInt()
    }

    private fun copyRange(source: ByteBuffer, start: Int, length: Int): ByteArray {
        if (length == 0) return EMPTY_BYTES
        val view = source.duplicate()
        view.position(start)
        view.limit(start + length)
        return ByteArray(length).also(view::get)
    }

    private data class RequestSizes(
        val routeLength: Int,
        val optionsLength: Int,
        val payloadLength: Int,
        val optionCount: Int,
        val frameLength: Int,
    )

    private data class ParsedResponseHeader(
        val opcode: ResponseOpcode,
        val version: UByte,
        val routeLength: Int,
        val optionsCount: Int,
        val optionsLength: Long,
        val payloadLength: Long,
        val reqId: UInt,
    )

    companion object {
        const val OPTION_LENGTH_PREFIX_SIZE: Int = 4
        const val MIN_OPTION_ENTRY_SIZE: Int = OPTION_LENGTH_PREFIX_SIZE + 2
        const val DEFAULT_STREAM_BUFFER_SIZE: Int = 8 * 1024
        private val EMPTY_BYTES = ByteArray(0)
    }
}

internal data class CodecLayout(
    val config: MkcFramerConfig,
    val generation: Long,
    val headerSize: Int,
    val maxFrameSize: Int,
    val opcodeOffset: Int,
    val versionOffset: Int,
    val routeLengthOffset: Int,
    val optionsCountOffset: Int,
    val reqIdOffset: Int,
    val optionsLengthOffset: Int,
    val payloadLengthOffset: Int,
    val routeOrder: Int,
    val optionsOrder: Int,
    val payloadOrder: Int,
) {
    companion object {
        fun create(config: MkcFramerConfig, generation: Long): CodecLayout {
            config.validate().getOrElse { error ->
                throw MkcCodecException.InvalidConfiguration(
                    error.message ?: "Invalid MMA codec configuration",
                )
            }

            val headerSize = config.headerLength.toInt()
            val suffixStart = headerSize - RESERVED_SUFFIX
            val maxFrameSizeLong = headerSize.toLong() + config.maxMessageLength.toLong()
            if (maxFrameSizeLong > Int.MAX_VALUE.toLong()) {
                throw MkcCodecException.InvalidConfiguration(
                    "headerLength + maxMessageLength exceeds Int.MAX_VALUE",
                )
            }

            return CodecLayout(
                config = config,
                generation = generation,
                headerSize = headerSize,
                maxFrameSize = maxFrameSizeLong.toInt(),
                opcodeOffset = config.opcodePos.toInt() - 1,
                versionOffset = config.versionPos.toInt() - 1,
                routeLengthOffset = config.routeLengthPos.toInt() - 1,
                optionsCountOffset = config.optionsCountPos.toInt() - 1,
                reqIdOffset = suffixStart + (config.bigBytesConfig.reqIdOrder.toInt() - 1) * 4,
                optionsLengthOffset = suffixStart + (config.bigBytesConfig.optionsLengthOrder.toInt() - 1) * 4,
                payloadLengthOffset = suffixStart + (config.bigBytesConfig.payloadLengthOrder.toInt() - 1) * 4,
                routeOrder = config.porConfig.routeOrder.toInt(),
                optionsOrder = config.porConfig.optionsOrder.toInt(),
                payloadOrder = config.porConfig.payloadOrder.toInt(),
            )
        }
    }
}

class MkcResponseStreamDecoder internal constructor(
    private val codec: MkcCodec,
    initialCapacity: Int,
) {
    private val initialCapacity = initialCapacity.also {
        require(it > 0) { "initialCapacity must be positive" }
    }

    private var frameLayout: CodecLayout? = null

    private var buffer: ByteBuffer = ByteBuffer.allocate(
        initialCapacity.coerceAtMost(codec.currentLayout().maxFrameSize),
    )

    private var feeding: Boolean = false

    val bufferedBytes: Int
        @Synchronized get() = buffer.position()

    @Synchronized
    fun feed(input: ByteBuffer): List<Response> {
        val result = ArrayList<Response>()
        feed(input, result::add)
        return result
    }

    @Synchronized
    fun feed(input: ByteArray): List<Response> = feed(ByteBuffer.wrap(input))

    @Synchronized
    fun feed(input: ByteBuffer, emit: (Response) -> Unit) {
        check(!feeding) { "MkcResponseStreamDecoder.feed() cannot be called recursively" }
        feeding = true

        try {
            drain(emit)

            while (input.hasRemaining()) {
                if (!buffer.hasRemaining()) {
                    grow()
                }

                val count = minOf(input.remaining(), buffer.remaining())
                val oldLimit = input.limit()
                input.limit(input.position() + count)
                try {
                    buffer.put(input)
                } finally {
                    input.limit(oldLimit)
                }

                drain(emit)
            }

            drain(emit)
        } finally {
            feeding = false
        }
    }

    @Synchronized
    fun reset() {
        frameLayout = null
        val current = codec.currentLayout()
        buffer = ByteBuffer.allocate(initialCapacity.coerceAtMost(current.maxFrameSize))
    }

    private fun drain(emit: (Response) -> Unit) {
        buffer.flip()
        try {
            while (buffer.hasRemaining()) {
                val current = frameLayout ?: codec.currentLayout().also {
                    frameLayout = it
                }

                val response = codec.decodeResponse(buffer, current)
                    ?: break

                frameLayout = null
                emit(response)
            }
        } finally {
            buffer.compact()
        }
    }

    private fun grow() {
        val current = frameLayout ?: codec.currentLayout()
        val currentCapacity = buffer.capacity()

        if (currentCapacity >= current.maxFrameSize) {
            throw MkcCodecException.InvalidFrame(
                "Incomplete Response frame reached the configured maximum frame size",
            )
        }

        val nextCapacity = minOf(
            current.maxFrameSize.toLong(),
            maxOf(currentCapacity.toLong() * 2L, currentCapacity.toLong() + 1L),
        ).toInt()

        val expanded = ByteBuffer.allocate(nextCapacity)
        buffer.flip()
        expanded.put(buffer)
        buffer = expanded
    }
}
