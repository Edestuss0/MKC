package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestHeaders
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MkcCodec(
    val config: MkcFramerConfig = MkcFramerConfig(),
) {
    private val headerSize = config.headerLength.toInt()
    private val maxFrameSize: Int

    init {
        config.validate().getOrElse {
            throw MkcCodecException.InvalidConfiguration(it.message ?: "Invalid MMA codec configuration")
        }
        val max = headerSize.toLong() + config.maxMessageLength.toLong()
        if (max > Int.MAX_VALUE) {
            throw MkcCodecException.InvalidConfiguration("headerLength + maxMessageLength exceeds Int.MAX_VALUE")
        }
        maxFrameSize = max.toInt()
    }

    fun encodeRequest(request: Request): ByteArray {
        val frameSize = requestFrameSize(request)
        val output = ByteBuffer.allocate(frameSize)
        encodeRequest(request, output)
        return output.array()
    }

    fun encodeRequest(request: Request, destination: ByteBuffer): Int {
        val optionsLength = encodedOptionsLength(request.options, request.headers.reqId)
        val routeLength = request.route.size
        if (routeLength > UByte.MAX_VALUE.toInt()) {
            throw MkcCodecException.InvalidFrame("Route is longer than 255 bytes", request.headers.reqId)
        }
        val bodyLength = checkedBodyLength(
            payloadLength = request.payload.size.toLong(),
            routeLength = routeLength.toLong(),
            optionsLength = optionsLength.toLong(),
            reqId = request.headers.reqId,
        )
        val frameLength = headerSize + bodyLength
        val target = writableSlice(destination, frameLength)
        writeHeader(
            destination = target,
            opcode = request.headers.opcode.wireValue,
            version = request.headers.version,
            routeLength = routeLength.toUByte(),
            optionsCount = request.options.size,
            optionsLength = optionsLength,
            payloadLength = request.payload.size,
            reqId = request.headers.reqId,
        )
        target.position(headerSize)
        writeRequestBody(target, request.route, request.options, request.payload, request.headers.reqId)
        destination.position(destination.position() + frameLength)
        return frameLength
    }

    fun encodeResponse(response: Response): ByteArray {
        val frameSize = responseFrameSize(response)
        val output = ByteBuffer.allocate(frameSize)
        encodeResponse(response, output)
        return output.array()
    }

    fun encodeResponse(response: Response, destination: ByteBuffer): Int {
        val optionsLength = encodedOptionsLength(response.options, response.headers.reqId)
        val bodyLength = checkedBodyLength(
            payloadLength = response.payload.size.toLong(),
            routeLength = 0L,
            optionsLength = optionsLength.toLong(),
            reqId = response.headers.reqId,
        )
        val frameLength = headerSize + bodyLength
        val target = writableSlice(destination, frameLength)
        writeHeader(
            destination = target,
            opcode = response.headers.opcode.wireValue,
            version = response.headers.version,
            routeLength = 0u,
            optionsCount = response.options.size,
            optionsLength = optionsLength,
            payloadLength = response.payload.size,
            reqId = response.headers.reqId,
        )
        target.position(headerSize)
        writeResponseBody(target, response.options, response.payload, response.headers.reqId)
        destination.position(destination.position() + frameLength)
        return frameLength
    }

    private fun requestFrameSize(request: Request): Int {
        val optionsLength = encodedOptionsLength(request.options, request.headers.reqId)
        if (request.route.size > UByte.MAX_VALUE.toInt()) {
            throw MkcCodecException.InvalidFrame("Route is longer than 255 bytes", request.headers.reqId)
        }
        val bodyLength = checkedBodyLength(
            request.payload.size.toLong(),
            request.route.size.toLong(),
            optionsLength.toLong(),
            request.headers.reqId,
        )
        return headerSize + bodyLength
    }

    private fun responseFrameSize(response: Response): Int {
        val optionsLength = encodedOptionsLength(response.options, response.headers.reqId)
        val bodyLength = checkedBodyLength(
            response.payload.size.toLong(),
            0L,
            optionsLength.toLong(),
            response.headers.reqId,
        )
        return headerSize + bodyLength
    }

    private fun writableSlice(destination: ByteBuffer, required: Int): ByteBuffer {
        if (destination.isReadOnly) {
            throw IllegalArgumentException("Destination ByteBuffer is read-only")
        }
        if (destination.remaining() < required) {
            throw java.nio.BufferOverflowException()
        }
        return destination.slice().order(ByteOrder.BIG_ENDIAN)
    }

    fun decodeRequest(source: ByteBuffer): Request? {
        val start = source.position()
        val header = readHeader(source) ?: return null
        val requestOpcode = header.requireRequestOpcode()
        val bodyLength = checkedBodyLength(
            payloadLength = header.payloadLength.toLong(),
            routeLength = header.routeLength.toLong(),
            optionsLength = header.optionsLength.toLong(),
            reqId = header.reqId,
        )
        val frameLength = headerSize + bodyLength
        if (source.remaining() < frameLength) return null

        var cursor = start + headerSize
        var route = EMPTY_BYTES
        var payload = EMPTY_BYTES
        var options: List<MkcOption> = emptyList()

        for (order in 1..3) {
            when (order.toUByte()) {
                config.porConfig.routeOrder -> {
                    route = copyRange(source, cursor, header.routeLength.toInt())
                    cursor += header.routeLength.toInt()
                }
                config.porConfig.optionsOrder -> {
                    val sectionLength = header.optionsLength.toIntChecked("options length", header.reqId)
                    options = decodeOptions(source, cursor, sectionLength, header.optionsCount.toInt(), header.reqId)
                    cursor += sectionLength
                }
                config.porConfig.payloadOrder -> {
                    payload = copyRange(source, cursor, header.payloadLength.toIntChecked("payload length", header.reqId))
                    cursor += payload.size
                }
            }
        }

        source.position(start + frameLength)
        return Request(
            headers = RequestHeaders(
                opcode = requestOpcode,
                version = header.version,
                reqId = header.reqId,
                payloadLength = header.payloadLength,
                routeLength = header.routeLength,
                optionsLength = header.optionsLength,
                optionsCount = header.optionsCount,
            ),
            payload = payload,
            route = route,
            options = options,
        )
    }

    fun decodeResponse(source: ByteBuffer): Response? {
        val start = source.position()
        val header = readHeader(source) ?: return null
        val responseOpcode = header.requireResponseOpcode()

        if (header.routeLength != 0.toUByte()) {
            throw MkcCodecException.InvalidFrame(
                "Response routeLength must be zero",
                header.reqId,
            )
        }

        val bodyLength = checkedBodyLength(
            payloadLength = header.payloadLength.toLong(),
            routeLength = 0L,
            optionsLength = header.optionsLength.toLong(),
            reqId = header.reqId,
        )
        val frameLength = headerSize + bodyLength
        if (source.remaining() < frameLength) return null

        var cursor = start + headerSize
        var payload = EMPTY_BYTES
        var options: List<MkcOption> = emptyList()

        for (order in 1..3) {
            when (order.toUByte()) {
                config.porConfig.optionsOrder -> {
                    val sectionLength = header.optionsLength.toIntChecked("options length", header.reqId)
                    options = decodeOptions(source, cursor, sectionLength, header.optionsCount.toInt(), header.reqId)
                    cursor += sectionLength
                }
                config.porConfig.payloadOrder -> {
                    payload = copyRange(source, cursor, header.payloadLength.toIntChecked("payload length", header.reqId))
                    cursor += payload.size
                }
                config.porConfig.routeOrder -> Unit
            }
        }

        source.position(start + frameLength)
        return Response(
            headers = ResponseHeaders(
                opcode = responseOpcode,
                version = header.version,
                reqId = header.reqId,
            ),
            payload = payload,
            options = options,
        )
    }

    fun decodeRequests(source: ByteBuffer): List<Request> {
        val result = ArrayList<Request>()
        while (true) result.add(decodeRequest(source) ?: break)
        return result
    }

    fun decodeResponses(source: ByteBuffer): List<Response> {
        val result = ArrayList<Response>()
        while (true) result.add(decodeResponse(source) ?: break)
        return result
    }

    fun newRequestStreamDecoder(initialCapacity: Int = DEFAULT_STREAM_BUFFER_SIZE) =
        MkcRequestStreamDecoder(this, initialCapacity, maxFrameSize)

    fun newResponseStreamDecoder(initialCapacity: Int = DEFAULT_STREAM_BUFFER_SIZE) =
        MkcResponseStreamDecoder(this, initialCapacity, maxFrameSize)

    internal fun maxFrameSize(): Int = maxFrameSize

    private fun checkedBodyLength(
        payloadLength: Long,
        routeLength: Long,
        optionsLength: Long,
        reqId: UInt?,
    ): Int {
        if (payloadLength < 0 || routeLength < 0 || optionsLength < 0) {
            throw MkcCodecException.InvalidFrame("Negative section length", reqId)
        }
        val bodyLength = payloadLength + routeLength + optionsLength
        if (bodyLength < 0 || bodyLength > config.maxMessageLength.toLong()) {
            throw MkcCodecException.MessageTooLarge(bodyLength, reqId)
        }
        if (bodyLength > Int.MAX_VALUE) {
            throw MkcCodecException.MessageTooLarge(bodyLength, reqId)
        }
        return bodyLength.toInt()
    }

    private fun writeHeader(
        destination: ByteBuffer,
        opcode: UByte,
        version: UByte,
        routeLength: UByte,
        optionsCount: Int,
        optionsLength: Int,
        payloadLength: Int,
        reqId: UInt,
    ) {
        if (optionsCount !in 0..UByte.MAX_VALUE.toInt()) {
            throw MkcCodecException.InvalidFrame("Too many options", reqId)
        }
        if (optionsLength < 0 || payloadLength < 0) {
            throw MkcCodecException.InvalidFrame("Negative section length", reqId)
        }

        destination.put(config.opcodePos.toInt() - 1, opcode.toByte())
        destination.put(config.versionPos.toInt() - 1, version.toByte())
        destination.put(config.routeLengthPos.toInt() - 1, routeLength.toByte())
        destination.put(config.optionsCountPos.toInt() - 1, optionsCount.toByte())

        val suffixStart = headerSize - RESERVED_SUFFIX
        putUIntAt(
            destination,
            suffixStart + (config.bigBytesConfig.optionsLengthOrder.toInt() - 1) * 4,
            optionsLength.toUInt(),
        )
        putUIntAt(
            destination,
            suffixStart + (config.bigBytesConfig.payloadLengthOrder.toInt() - 1) * 4,
            payloadLength.toUInt(),
        )
        putUIntAt(
            destination,
            suffixStart + (config.bigBytesConfig.reqIdOrder.toInt() - 1) * 4,
            reqId,
        )
    }

    private fun writeRequestBody(
        destination: ByteBuffer,
        route: ByteArray,
        options: List<MkcOption>,
        payload: ByteArray,
        reqId: UInt,
    ) {
        for (order in 1..3) {
            when (order.toUByte()) {
                config.porConfig.routeOrder -> destination.put(route)
                config.porConfig.optionsOrder -> writeOptions(destination, options, reqId)
                config.porConfig.payloadOrder -> destination.put(payload)
            }
        }
    }

    private fun writeResponseBody(
        destination: ByteBuffer,
        options: List<MkcOption>,
        payload: ByteArray,
        reqId: UInt,
    ) {
        for (order in 1..3) {
            when (order.toUByte()) {
                config.porConfig.optionsOrder -> writeOptions(destination, options, reqId)
                config.porConfig.payloadOrder -> destination.put(payload)
                config.porConfig.routeOrder -> Unit
            }
        }
    }

    private fun encodedOptionsLength(options: List<MkcOption>, reqId: UInt): Int {
        if (options.size > UByte.MAX_VALUE.toInt()) {
            throw MkcCodecException.InvalidFrame("Too many options", reqId)
        }

        var totalLength = 0L
        for (option in options) {
            if (option.key.isEmpty() || option.value.isEmpty()) {
                throw MkcCodecException.InvalidFrame("Option key and value cannot be empty", reqId)
            }
            if (option.key.size > UShort.MAX_VALUE.toInt() ||
                option.value.size > UShort.MAX_VALUE.toInt()
            ) {
                throw MkcCodecException.InvalidFrame("Option key or value is longer than 65535 bytes", reqId)
            }
            totalLength += OPTION_LENGTH_PREFIX_SIZE.toLong() +
                option.key.size.toLong() + option.value.size.toLong()
            if (totalLength > UInt.MAX_VALUE.toLong() || totalLength > Int.MAX_VALUE) {
                throw MkcCodecException.MessageTooLarge(totalLength, reqId)
            }
        }
        return totalLength.toInt()
    }

    private fun writeOptions(destination: ByteBuffer, options: List<MkcOption>, reqId: UInt) {
        for (option in options) {
            if (option.key.isEmpty() || option.value.isEmpty() ||
                option.key.size > UShort.MAX_VALUE.toInt() ||
                option.value.size > UShort.MAX_VALUE.toInt()
            ) {
                throw MkcCodecException.InvalidFrame("Invalid option length", reqId)
            }
            destination.putShort(option.key.size.toShort())
            destination.putShort(option.value.size.toShort())
            if (config.optionsKeyFirst) {
                destination.put(option.key)
                destination.put(option.value)
            } else {
                destination.put(option.value)
                destination.put(option.key)
            }
        }
    }

    private fun decodeOptions(
        source: ByteBuffer,
        start: Int,
        length: Int,
        count: Int,
        reqId: UInt,
    ): List<MkcOption> {
        if (count == 0) {
            if (length != 0) {
                throw MkcCodecException.InvalidFrame("Options count is zero but options section is not empty", reqId)
            }
            return emptyList()
        }

        if (length < count * OPTION_LENGTH_PREFIX_SIZE) {
            throw MkcCodecException.InvalidFrame("Invalid options format", reqId)
        }

        val buffer = source.duplicate().order(ByteOrder.BIG_ENDIAN)
        buffer.position(start)
        buffer.limit(start + length)
        val options = ArrayList<MkcOption>(count)
        repeat(count) {
            if (buffer.remaining() < OPTION_LENGTH_PREFIX_SIZE) {
                throw MkcCodecException.InvalidFrame("Invalid options format", reqId)
            }

            val keyLength = buffer.short.toInt() and 0xFFFF
            val valueLength = buffer.short.toInt() and 0xFFFF
            if (keyLength == 0 || valueLength == 0) {
                throw MkcCodecException.InvalidFrame("Option key and value cannot be empty", reqId)
            }
            val dataLength = keyLength.toLong() + valueLength.toLong()
            if (dataLength > buffer.remaining().toLong()) {
                throw MkcCodecException.InvalidFrame("Invalid options format", reqId)
            }

            val key: ByteArray
            val value: ByteArray
            if (config.optionsKeyFirst) {
                key = ByteArray(keyLength).also(buffer::get)
                value = ByteArray(valueLength).also(buffer::get)
            } else {
                value = ByteArray(valueLength).also(buffer::get)
                key = ByteArray(keyLength).also(buffer::get)
            }
            options += MkcOption(key, value)
        }

        if (buffer.hasRemaining()) {
            throw MkcCodecException.InvalidFrame("Trailing bytes in options section", reqId)
        }
        return options
    }

    private fun readHeader(source: ByteBuffer): ParsedHeader? {
        if (source.remaining() < headerSize) return null
        val start = source.position()
        val view = source.duplicate().order(ByteOrder.BIG_ENDIAN)

        fun readSmall(position: UByte): UByte = view.get(start + position.toInt() - 1).toUByte()

        val opcode = readSmall(config.opcodePos)
        val version = readSmall(config.versionPos)
        val routeLength = readSmall(config.routeLengthPos)
        val optionsCount = readSmall(config.optionsCountPos)

        val suffixStart = start + headerSize - RESERVED_SUFFIX
        val slot1 = view.getInt(suffixStart).toUInt()
        val slot2 = view.getInt(suffixStart + 4).toUInt()
        val slot3 = view.getInt(suffixStart + 8).toUInt()
        val slots = arrayOf(slot1, slot2, slot3)

        val payloadLength = slots[config.bigBytesConfig.payloadLengthOrder.toInt() - 1]
        val optionsLength = slots[config.bigBytesConfig.optionsLengthOrder.toInt() - 1]
        val reqId = slots[config.bigBytesConfig.reqIdOrder.toInt() - 1]

        val requestOpcode = RequestOpcode.fromWire(opcode)
        val responseOpcode = ResponseOpcode.fromWire(opcode)

        return ParsedHeader(
            requestOpcode = requestOpcode,
            responseOpcode = responseOpcode,
            version = version,
            routeLength = routeLength,
            optionsCount = optionsCount,
            payloadLength = payloadLength,
            optionsLength = optionsLength,
            reqId = reqId,
        )
    }

    private fun copyRange(source: ByteBuffer, start: Int, length: Int): ByteArray {
        if (length == 0) return EMPTY_BYTES
        val view = source.duplicate()
        view.position(start)
        view.limit(start + length)
        return ByteArray(length).also(view::get)
    }

    private fun putUIntAt(destination: ByteBuffer, offset: Int, value: UInt) {
        destination.putInt(offset, value.toInt())
    }

    private data class ParsedHeader(
        val requestOpcode: RequestOpcode?,
        val responseOpcode: ResponseOpcode?,
        val version: UByte,
        val routeLength: UByte,
        val optionsCount: UByte,
        val payloadLength: UInt,
        val optionsLength: UInt,
        val reqId: UInt,
    ) {
        fun requireRequestOpcode(): RequestOpcode = requestOpcode
            ?: throw MkcCodecException.InvalidFrame("Invalid request opcode", reqId)

        fun requireResponseOpcode(): ResponseOpcode = responseOpcode
            ?: throw MkcCodecException.InvalidFrame("Invalid response opcode", reqId)
    }

    private fun UInt.toIntChecked(@Suppress("UNUSED_PARAMETER") field: String, reqId: UInt): Int {
        if (this > Int.MAX_VALUE.toUInt()) {
            throw MkcCodecException.MessageTooLarge(toLong(), reqId)
        }
        return toInt()
    }

    private companion object {
        const val OPTION_LENGTH_PREFIX_SIZE = 4
        const val DEFAULT_STREAM_BUFFER_SIZE = 8 * 1024
        val EMPTY_BYTES = ByteArray(0)
    }
}

/** Incremental decoder for server-to-client response frames. */
class MkcResponseStreamDecoder internal constructor(
    codec: MkcCodec,
    initialCapacity: Int,
    maxFrameSize: Int,
) {
    private val stream = MkcIncrementalStreamDecoder<Response>(
        initialCapacity = initialCapacity,
        maxCapacity = maxFrameSize,
        decodeOne = codec::decodeResponse,
    )

    fun feed(input: ByteBuffer): List<Response> = stream.feed(input)
    fun feed(input: ByteArray): List<Response> = feed(ByteBuffer.wrap(input))
    fun feed(input: ByteBuffer, emit: (Response) -> Unit) = stream.feed(input, emit)
    fun reset() = stream.reset()
    val bufferedBytes: Int get() = stream.bufferedBytes
}

/** Incremental decoder for client-to-server request frames. */
class MkcRequestStreamDecoder internal constructor(
    codec: MkcCodec,
    initialCapacity: Int,
    maxFrameSize: Int,
) {
    private val stream = MkcIncrementalStreamDecoder<Request>(
        initialCapacity = initialCapacity,
        maxCapacity = maxFrameSize,
        decodeOne = codec::decodeRequest,
    )

    fun feed(input: ByteBuffer): List<Request> = stream.feed(input)
    fun feed(input: ByteArray): List<Request> = feed(ByteBuffer.wrap(input))
    fun feed(input: ByteBuffer, emit: (Request) -> Unit) = stream.feed(input, emit)
    fun reset() = stream.reset()
    val bufferedBytes: Int get() = stream.bufferedBytes
}

/**
 * Bounded growable accumulator. It accepts arbitrary TCP chunks, retains an
 * incomplete final frame, and emits every complete frame in the input.
 */
private class MkcIncrementalStreamDecoder<T>(
    initialCapacity: Int,
    private val maxCapacity: Int,
    private val decodeOne: (ByteBuffer) -> T?,
) {
    private var buffer: ByteBuffer

    init {
        require(maxCapacity > 0) { "maxCapacity must be positive" }
        require(initialCapacity > 0) { "initialCapacity must be positive" }
        buffer = ByteBuffer.allocate(initialCapacity.coerceAtMost(maxCapacity))
    }

    val bufferedBytes: Int get() = buffer.position()

    fun feed(input: ByteBuffer): List<T> {
        val result = ArrayList<T>()
        feed(input, result::add)
        return result
    }

    fun feed(input: ByteBuffer, emit: (T) -> Unit) {
        drain(emit)
        while (input.hasRemaining()) {
            if (!buffer.hasRemaining()) {
                drain(emit)
                if (!buffer.hasRemaining()) grow()
            }

            val count = minOf(input.remaining(), buffer.remaining())
            val oldLimit = input.limit()
            input.limit(input.position() + count)
            buffer.put(input)
            input.limit(oldLimit)

            drain(emit)
        }
        drain(emit)
    }

    fun reset() {
        buffer.clear()
    }

    private fun drain(emit: (T) -> Unit) {
        buffer.flip()
        while (true) {
            val item = decodeOne(buffer) ?: break
            emit(item)
        }
        buffer.compact()
    }

    private fun grow() {
        if (buffer.capacity() >= maxCapacity) {
            throw MkcCodecException.InvalidFrame(
                "Incomplete frame exhausted the configured maximum frame buffer"
            )
        }
        val doubled = buffer.capacity().toLong() * 2L
        val newCapacity = minOf(maxCapacity.toLong(), maxOf(doubled, buffer.capacity().toLong() + 1L)).toInt()
        val expanded = ByteBuffer.allocate(newCapacity)
        buffer.flip()
        expanded.put(buffer)
        buffer = expanded
    }
}
