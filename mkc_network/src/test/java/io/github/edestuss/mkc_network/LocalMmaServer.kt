package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_codec.RESERVED_SUFFIX
import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** A decoded Request frame received by [LocalMmaServer]. */
internal data class FakeMmaRequest(
    val opcode: UByte,
    val version: UByte,
    val reqId: UInt,
    val route: ByteArray,
    val options: List<MkcOption>,
    val payload: ByteArray,
    val config: MkcFramerConfig,
)

/**
 * A small loopback-only MMA peer for JVM tests.
 *
 * It speaks the configured binary framing format over a real TCP socket, but it does not start
 * the Rust MMA server and does not use HTTP. The default handler echoes Once requests, completes
 * channel handshakes, and emits an EVENT callback for ChannelMessage requests.
 */
internal class LocalMmaServer(
    initialConfig: MkcFramerConfig = MkcFramerConfig(),
    serverSocketFactory: (() -> ServerSocket)? = null,
    private val requestHandler: ((LocalMmaServer, Socket, FakeMmaRequest) -> Unit)? = null,
) : Closeable {
    private val listener: ServerSocket = serverSocketFactory?.invoke() ?: ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
    }

    @Volatile
    private var activeConfig: MkcFramerConfig = initialConfig

    private val running = AtomicBoolean(true)
    private val accepted = AtomicInteger(0)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val writeLocks = ConcurrentHashMap<Socket, Any>()
    private val workers = Executors.newCachedThreadPool { task ->
        Thread(task, "mkc-test-peer-worker").apply { isDaemon = true }
    }
    private val scheduler: ScheduledExecutorService = Executors.newScheduledThreadPool(2) { task ->
        Thread(task, "mkc-test-peer-scheduler").apply { isDaemon = true }
    }

    private val acceptThread = Thread(::acceptLoop, "mkc-test-peer-acceptor").apply {
        isDaemon = true
        start()
    }

    val port: Int
        get() = listener.localPort

    val acceptedConnectionCount: Int
        get() = accepted.get()

    fun changeFramerConfig(config: MkcFramerConfig) {
        config.validate().getOrThrow()
        activeConfig = config
    }

    private fun acceptLoop() {
        while (running.get()) {
            try {
                val socket = listener.accept()
                socket.tcpNoDelay = true
                clients.add(socket)
                accepted.incrementAndGet()
                workers.execute { serve(socket) }
            } catch (e: IOException) {
                if (running.get()) throw e
            }
        }
    }

    private fun serve(socket: Socket) {
        try {
            val input = socket.getInputStream()
            while (running.get() && !socket.isClosed) {
                val configSnapshot = activeConfig
                val request = MmaTestWire.readRequest(input, configSnapshot) ?: break
                val handler = requestHandler
                if (handler == null) {
                    handleDefault(socket, request)
                } else {
                    handler(this, socket, request)
                }
            }
        } catch (_: EOFException) {
            // Normal peer shutdown while a frame is being read.
        } catch (_: IOException) {
            // The client may close the socket while a test is ending.
        } finally {
            clients.remove(socket)
            writeLocks.remove(socket)
            runCatching { socket.close() }
        }
    }

    private fun handleDefault(socket: Socket, request: FakeMmaRequest) {
        val route = request.route.decodeToString()
        when (request.opcode) {
            RequestOpcode.ChannelConnect.wireValue -> reply(
                socket = socket,
                request = request,
                opcode = ResponseOpcode.ChannelConnected,
                route = request.route,
                payload = "connected".encodeToByteArray(),
            )

            RequestOpcode.Once.wireValue -> {
                if (route != "HANG" && route != "NO_REPLY") {
                    reply(
                        socket = socket,
                        request = request,
                        opcode = ResponseOpcode.Ok,
                        route = request.route,
                        payload = request.payload,
                        options = request.options,
                    )
                }
            }

            RequestOpcode.ChannelMessage.wireValue -> reply(
                socket = socket,
                request = request,
                opcode = ResponseOpcode.ChannelMessage,
                route = "EVENT".encodeToByteArray(),
                payload = request.payload,
                options = request.options,
            )

            else -> reply(
                socket = socket,
                request = request,
                opcode = ResponseOpcode.BadRequest,
                route = request.route,
                payload = "unsupported request opcode".encodeToByteArray(),
            )
        }
    }

    fun reply(
        socket: Socket,
        request: FakeMmaRequest,
        opcode: ResponseOpcode,
        route: ByteArray = request.route,
        payload: ByteArray = byteArrayOf(),
        options: List<MkcOption> = emptyList(),
    ) {
        val response = Response(
            headers = ResponseHeaders(opcode, request.version, request.reqId),
            payload = payload,
            options = options,
            route = route,
        )
        writeRaw(socket, MmaTestWire.encodeResponse(response, request.config))
    }

    fun scheduleReply(
        socket: Socket,
        request: FakeMmaRequest,
        opcode: ResponseOpcode = ResponseOpcode.Ok,
        route: ByteArray = request.route,
        payload: ByteArray = request.payload,
        delayMillis: Long,
    ) {
        scheduler.schedule(
            {
                runCatching {
                    reply(socket, request, opcode, route, payload, request.options)
                }
            },
            delayMillis,
            TimeUnit.MILLISECONDS,
        )
    }

    fun writeRaw(socket: Socket, bytes: ByteArray) {
        val lock = writeLocks.computeIfAbsent(socket) { Any() }
        synchronized(lock) {
            if (socket.isClosed) throw IOException("Test peer socket is closed")
            socket.getOutputStream().write(bytes)
            socket.getOutputStream().flush()
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { listener.close() }
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        scheduler.shutdownNow()
        workers.shutdownNow()
        runCatching { acceptThread.join(1_000) }
    }
}

/** Minimal independent wire implementation used only by the local fake peer. */
internal object MmaTestWire {
    fun encodeResponse(response: Response, config: MkcFramerConfig): ByteArray {
        config.validate().getOrThrow()

        val optionsBytes = encodeOptions(response.options, config.optionsKeyFirst)
        require(response.route.size <= UByte.MAX_VALUE.toInt())
        require(response.options.size <= UByte.MAX_VALUE.toInt())

        val sections = mapOf(
            config.porConfig.routeOrder.toInt() to response.route,
            config.porConfig.optionsOrder.toInt() to optionsBytes,
            config.porConfig.payloadOrder.toInt() to response.payload,
        )
        val bodySize = response.route.size + optionsBytes.size + response.payload.size
        require(bodySize <= config.maxMessageLength)

        val headerSize = config.headerLength.toInt()
        val header = ByteArray(headerSize)
        header[config.opcodePos.toInt() - 1] = response.headers.opcode.wireValue.toByte()
        header[config.versionPos.toInt() - 1] = response.headers.version.toByte()
        header[config.routeLengthPos.toInt() - 1] = response.route.size.toByte()
        header[config.optionsCountPos.toInt() - 1] = response.options.size.toByte()

        val suffixStart = headerSize - RESERVED_SUFFIX
        putInt(
            header,
            suffixStart + (config.bigBytesConfig.reqIdOrder.toInt() - 1) * 4,
            response.headers.reqId.toInt(),
        )
        putInt(
            header,
            suffixStart + (config.bigBytesConfig.optionsLengthOrder.toInt() - 1) * 4,
            optionsBytes.size,
        )
        putInt(
            header,
            suffixStart + (config.bigBytesConfig.payloadLengthOrder.toInt() - 1) * 4,
            response.payload.size,
        )

        val body = ByteArray(bodySize)
        var cursor = 0
        for (order in 1..3) {
            val section = sections.getValue(order)
            section.copyInto(body, cursor)
            cursor += section.size
        }
        return header + body
    }

    fun readRequest(input: InputStream, config: MkcFramerConfig): FakeMmaRequest? {
        val headerSize = config.headerLength.toInt()
        val header = readExactly(input, headerSize, allowCleanEof = true) ?: return null

        val opcode = header[config.opcodePos.toInt() - 1].toUByte()
        val version = header[config.versionPos.toInt() - 1].toUByte()
        val routeLength = header[config.routeLengthPos.toInt() - 1].toInt() and 0xFF
        val optionsCount = header[config.optionsCountPos.toInt() - 1].toInt() and 0xFF

        val suffixStart = headerSize - RESERVED_SUFFIX
        val reqId = getUInt(
            header,
            suffixStart + (config.bigBytesConfig.reqIdOrder.toInt() - 1) * 4,
        )
        val optionsLength = getUInt(
            header,
            suffixStart + (config.bigBytesConfig.optionsLengthOrder.toInt() - 1) * 4,
        ).toLong()
        val payloadLength = getUInt(
            header,
            suffixStart + (config.bigBytesConfig.payloadLengthOrder.toInt() - 1) * 4,
        ).toLong()

        val bodyLength = routeLength.toLong() + optionsLength + payloadLength
        if (bodyLength > config.maxMessageLength.toLong() || bodyLength > Int.MAX_VALUE) {
            throw IOException("Invalid test frame length: $bodyLength")
        }
        val body = readExactly(input, bodyLength.toInt(), allowCleanEof = false)
            ?: throw EOFException("Unexpected EOF while reading request body")

        var cursor = 0
        var route = byteArrayOf()
        var options = emptyList<MkcOption>()
        var payload = byteArrayOf()
        for (order in 1..3) {
            when (order) {
                config.porConfig.routeOrder.toInt() -> {
                    route = body.copyOfRange(cursor, cursor + routeLength)
                    cursor += routeLength
                }

                config.porConfig.optionsOrder.toInt() -> {
                    val length = optionsLength.toInt()
                    options = decodeOptions(
                        body.copyOfRange(cursor, cursor + length),
                        optionsCount,
                        config.optionsKeyFirst,
                    )
                    cursor += length
                }

                config.porConfig.payloadOrder.toInt() -> {
                    val length = payloadLength.toInt()
                    payload = body.copyOfRange(cursor, cursor + length)
                    cursor += length
                }
            }
        }

        return FakeMmaRequest(opcode, version, reqId, route, options, payload, config)
    }

    private fun encodeOptions(options: List<MkcOption>, keyFirst: Boolean): ByteArray {
        val length = options.sumOf { 4 + it.key.size + it.value.size }
        val output = ByteBuffer.allocate(length).order(ByteOrder.BIG_ENDIAN)
        options.forEach { option ->
            require(option.key.isNotEmpty() && option.value.isNotEmpty())
            require(option.key.size <= UShort.MAX_VALUE.toInt())
            require(option.value.size <= UShort.MAX_VALUE.toInt())
            output.putShort(option.key.size.toShort())
            output.putShort(option.value.size.toShort())
            if (keyFirst) {
                output.put(option.key)
                output.put(option.value)
            } else {
                output.put(option.value)
                output.put(option.key)
            }
        }
        return output.array()
    }

    private fun decodeOptions(bytes: ByteArray, count: Int, keyFirst: Boolean): List<MkcOption> {
        if (count == 0) {
            if (bytes.isNotEmpty()) throw IOException("Unexpected bytes in empty options section")
            return emptyList()
        }

        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val options = ArrayList<MkcOption>(count)
        repeat(count) {
            if (input.remaining() < 4) throw EOFException("Truncated option prefix")
            val keyLength = input.short.toInt() and 0xFFFF
            val valueLength = input.short.toInt() and 0xFFFF
            if (keyLength == 0 || valueLength == 0 || input.remaining() < keyLength + valueLength) {
                throw IOException("Invalid option length")
            }
            val key: ByteArray
            val value: ByteArray
            if (keyFirst) {
                key = ByteArray(keyLength).also(input::get)
                value = ByteArray(valueLength).also(input::get)
            } else {
                value = ByteArray(valueLength).also(input::get)
                key = ByteArray(keyLength).also(input::get)
            }
            options += MkcOption(key, value)
        }
        if (input.hasRemaining()) throw IOException("Trailing bytes in options section")
        return options
    }

    private fun readExactly(
        input: InputStream,
        size: Int,
        allowCleanEof: Boolean,
    ): ByteArray? {
        if (size == 0) return ByteArray(0)
        val output = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = input.read(output, offset, size - offset)
            if (count < 0) {
                if (offset == 0 && allowCleanEof) return null
                throw EOFException("Expected $size bytes, received $offset")
            }
            if (count == 0) continue
            offset += count
        }
        return output
    }

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(target).order(ByteOrder.BIG_ENDIAN).putInt(offset, value)
    }

    private fun getUInt(source: ByteArray, offset: Int): UInt =
        ByteBuffer.wrap(source).order(ByteOrder.BIG_ENDIAN).getInt(offset).toUInt()
}
