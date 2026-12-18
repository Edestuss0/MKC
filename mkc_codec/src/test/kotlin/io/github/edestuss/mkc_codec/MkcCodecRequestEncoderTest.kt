package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import org.junit.Test
import java.nio.BufferOverflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ReadOnlyBufferException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MkcCodecRequestEncoderTest {
    @Test
    fun `default request encoding matches independent golden wire bytes`() {
        val request = CodecTestFixtures.request(
            opcode = RequestOpcode.Once,
            version = 2u,
            reqId = 0x11223344u,
            route = "RTE".encodeToByteArray(),
            payload = "P".encodeToByteArray(),
            options = listOf(CodecTestFixtures.option("k", "v")),
        )
        val expected = CodecTestFixtures.hex(
            "02 02 03 01 00 " +
                    "00 00 00 06 " +
                    "00 00 00 01 " +
                    "11 22 33 44 " +
                    "52 54 45 " +
                    "00 01 00 01 6B 76 " +
                    "50"
        )
        assertContentEquals(expected, MkcCodec().encodeRequest(request))
    }

    @Test
    fun `all request opcodes are written with their wire values`() {
        RequestOpcode.values().forEachIndexed { index, opcode ->
            val request = CodecTestFixtures.request(opcode = opcode, reqId = (index + 10).toUInt())
            val frame = MkcCodec().encodeRequest(request)
            assertEquals(opcode.wireValue, frame[0].toUByte())
        }
    }

    @Test
    fun `all valid layout permutations produce the independently built frame`() {
        val smallSelections = CodecTestFixtures.orderedSelections((1..5).toList(), 4)
        val permutations = CodecTestFixtures.permutations(listOf(1, 2, 3))
        val request = CodecTestFixtures.request(
            opcode = RequestOpcode.ChannelMessage,
            version = 0xFEu,
            reqId = 0xFEDCBA98u,
            route = "CHANNEL/SEND".encodeToByteArray(),
            payload = byteArrayOf(0, 0x7F, 0x80.toByte(), 0xFF.toByte()),
            options = listOf(
                CodecTestFixtures.option("alpha", "one"),
                CodecTestFixtures.option("beta", "two"),
            ),
        )

        var cases = 0
        for (small in smallSelections) {
            for (big in permutations) {
                for (por in permutations) {
                    for (keyFirst in listOf(true, false)) {
                        val config = MkcFramerConfig(
                            maxMessageLength = 4096,
                            opcodePos = small[0].toUByte(),
                            versionPos = small[1].toUByte(),
                            routeLengthPos = small[2].toUByte(),
                            optionsCountPos = small[3].toUByte(),
                            optionsKeyFirst = keyFirst,
                            bigBytesConfig = BigBytesConfig(
                                reqIdOrder = big[0].toUByte(),
                                optionsLengthOrder = big[1].toUByte(),
                                payloadLengthOrder = big[2].toUByte(),
                            ),
                            porConfig = PORConfig(
                                routeOrder = por[0].toUByte(),
                                optionsOrder = por[1].toUByte(),
                                payloadOrder = por[2].toUByte(),
                            ),
                        )
                        assertContentEquals(
                            CodecTestFixtures.expectedRequestFrame(request, config),
                            MkcCodec(config).encodeRequest(request),
                            "config=$config",
                        )
                        cases++
                    }
                }
            }
        }
        assertEquals(8_640, cases)
    }

    @Test
    fun `empty route options and payload are valid`() {
        val request = CodecTestFixtures.request(
            route = byteArrayOf(),
            payload = byteArrayOf(),
            options = emptyList(),
        )
        val frame = MkcCodec().encodeRequest(request)
        assertEquals(MIN_HEADER_LEN, frame.size)
        assertEquals(0, frame[2].toInt())
        assertEquals(0, frame[3].toInt())
    }

    @Test
    fun `255 byte route is accepted and encoded as unsigned length`() {
        val route = ByteArray(255) { it.toByte() }
        val request =
            CodecTestFixtures.request(route = route, payload = byteArrayOf(), options = emptyList())
        val frame = MkcCodec().encodeRequest(request)
        assertEquals(255u.toUByte(), frame[2].toUByte())
        assertContentEquals(route, frame.copyOfRange(MIN_HEADER_LEN, frame.size))
    }

    @Test
    fun `route longer than 255 bytes is rejected with request id`() {
        val base = CodecTestFixtures.request()
        val request = base.copy(route = ByteArray(256))
        val error = assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().encodeRequest(request)
        }
        assertEquals(request.headers.reqId, error.reqId)
    }

    @Test
    fun `255 options are accepted`() {
        val options = List(255) { index ->
            MkcOption("k$index".encodeToByteArray(), byteArrayOf(index.toByte()))
        }
        val request = CodecTestFixtures.request(
            route = byteArrayOf(),
            payload = byteArrayOf(),
            options = options
        )
        val frame = MkcCodec().encodeRequest(request)
        assertEquals(255u.toUByte(), frame[3].toUByte())
    }

    @Test
    fun `more than 255 options are rejected`() {
        val options = List(256) { index ->
            MkcOption("k$index".encodeToByteArray(), byteArrayOf(1))
        }
        val request = CodecTestFixtures.request(
            route = byteArrayOf(),
            payload = byteArrayOf(),
            options = options
        )
        assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().encodeRequest(request) }
    }

    @Test
    fun `65535 byte option key and value are accepted`() {
        val option = MkcOption(ByteArray(65_535) { 0x11 }, ByteArray(65_535) { 0x22 })
        val request = CodecTestFixtures.request(
            route = byteArrayOf(),
            payload = byteArrayOf(),
            options = listOf(option)
        )
        val frame = MkcCodec(MkcFramerConfig(maxMessageLength = 140_000)).encodeRequest(request)
        assertEquals(17 + 4 + 65_535 + 65_535, frame.size)
        assertEquals(0xFF, frame[MIN_HEADER_LEN + 0].toInt() and 0xFF)
        assertEquals(0xFF, frame[MIN_HEADER_LEN + 1].toInt() and 0xFF)
    }

    @Test
    fun `option key or value longer than 65535 bytes is rejected`() {
        val oversizedKey = MkcOption(ByteArray(65_536) { 1 }, byteArrayOf(2))
        val oversizedValue = MkcOption(byteArrayOf(1), ByteArray(65_536) { 2 })
        for (option in listOf(oversizedKey, oversizedValue)) {
            val request = CodecTestFixtures.request(
                route = byteArrayOf(),
                payload = byteArrayOf(),
                options = listOf(option)
            )
            assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().encodeRequest(request) }
        }
    }

    @Test
    fun `empty option key and value are rejected`() {
        val invalid = listOf(
            MkcOption(byteArrayOf(), byteArrayOf(1)),
            MkcOption(byteArrayOf(1), byteArrayOf()),
        )
        invalid.forEach { option ->
            val request = CodecTestFixtures.request(
                route = byteArrayOf(),
                payload = byteArrayOf(),
                options = listOf(option)
            )
            assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().encodeRequest(request) }
        }
    }

    @Test
    fun `body exactly at configured maximum is accepted`() {
        val config = MkcFramerConfig(maxMessageLength = 10)
        val request = CodecTestFixtures.request(
            route = byteArrayOf(1),
            payload = ByteArray(3),
            options = listOf(MkcOption(byteArrayOf(2), ByteArray(1))), // 6-byte option record
        )
        assertEquals(10, MkcCodec(config).encodeRequest(request).size - config.headerLength.toInt())
    }

    @Test
    fun `body one byte above configured maximum throws MessageTooLarge`() {
        val config = MkcFramerConfig(maxMessageLength = 10)
        val request = CodecTestFixtures.request(
            route = byteArrayOf(1),
            payload = ByteArray(10),
            options = emptyList()
        )
        val error = assertFailsWith<MkcCodecException.MessageTooLarge> {
            MkcCodec(config).encodeRequest(request)
        }
        assertEquals(11L, error.messageLength)
        assertEquals(request.headers.reqId, error.reqId)
    }

    @Test
    fun `body limit counts route option framing and payload together`() {
        val option = MkcOption(byteArrayOf(1), byteArrayOf(2)) // 4-byte prefix plus two data bytes
        val config = MkcFramerConfig(maxMessageLength = 10)
        val valid = CodecTestFixtures.request(
            route = byteArrayOf(1, 2), payload = byteArrayOf(3, 4), options = listOf(option),
        )
        assertEquals(10, MkcCodec(config).encodeRequest(valid).size - config.headerLength.toInt())

        val invalid = valid.copy(route = byteArrayOf(1, 2, 3))
        assertFailsWith<MkcCodecException.MessageTooLarge> { MkcCodec(config).encodeRequest(invalid) }
    }

    @Test
    fun `header derived lengths come from actual request arrays not stale header metadata`() {
        val base = CodecTestFixtures.request(
            route = "actual".encodeToByteArray(),
            payload = "body".encodeToByteArray(),
            options = listOf(CodecTestFixtures.option("k", "v")),
        )
        val staleHeaders = base.headers.copy(
            routeLength = 0u,
            payloadLength = 999u,
            optionsLength = 123u,
            optionsCount = 0u,
        )
        val frame = MkcCodec().encodeRequest(base.copy(headers = staleHeaders))
        assertEquals(base.route.size.toUByte(), frame[2].toUByte())
        assertEquals(base.options.size.toUByte(), frame[3].toUByte())
        assertEquals(
            CodecTestFixtures.expectedRequestFrame(base, MkcFramerConfig()).size,
            frame.size,
        )
    }

    @Test
    fun `ByteBuffer encoding matches byte array encoding and advances only its position`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val expected = codec.encodeRequest(request)
        val destination = ByteBuffer.allocate(expected.size + 10)
        destination.put(ByteArray(3) { 0x55 })
        destination.order(ByteOrder.LITTLE_ENDIAN)
        val originalLimit = destination.limit()
        val start = destination.position()

        val written = codec.encodeRequest(request, destination)

        assertEquals(expected.size, written)
        assertEquals(start + expected.size, destination.position())
        assertEquals(originalLimit, destination.limit())
        assertEquals(ByteOrder.LITTLE_ENDIAN, destination.order())
        assertContentEquals(ByteArray(3) { 0x55 }, destination.array().copyOfRange(0, 3))
        assertContentEquals(expected, destination.array().copyOfRange(start, start + written))
    }

    @Test
    fun `ByteBuffer encoding supports direct and sliced destinations`() {
        val request = CodecTestFixtures.request()
        val expected = MkcCodec().encodeRequest(request)
        val direct = ByteBuffer.allocateDirect(expected.size + 4)
        direct.position(2)
        assertEquals(expected.size, MkcCodec().encodeRequest(request, direct))
        direct.flip()
        direct.position(2)
        val actual = ByteArray(expected.size)
        direct.get(actual)
        assertContentEquals(expected, actual)

        val parent = ByteBuffer.allocate(expected.size + 8)
        parent.position(4)
        parent.limit(4 + expected.size)
        val slice = parent.slice()
        assertEquals(expected.size, MkcCodec().encodeRequest(request, slice))
        val sliceBytes = ByteArray(expected.size)
        slice.position(0)
        slice.get(sliceBytes)
        assertContentEquals(expected, sliceBytes)
    }

    @Test
    fun `insufficient destination capacity throws without changing position or bytes`() {
        val destination = ByteBuffer.allocate(4)
        destination.put(byteArrayOf(7, 7))
        val before = destination.array().copyOf()
        val position = destination.position()
        assertFailsWith<BufferOverflowException> {
            MkcCodec().encodeRequest(CodecTestFixtures.request(), destination)
        }
        assertEquals(position, destination.position())
        assertContentEquals(before, destination.array())
    }

    @Test
    fun `read only destination is rejected`() {
        val destination = ByteBuffer.allocate(128).asReadOnlyBuffer()
        assertFailsWith<ReadOnlyBufferException> {
            MkcCodec().encodeRequest(CodecTestFixtures.request(), destination)
        }
        assertEquals(0, destination.position())
    }
}
