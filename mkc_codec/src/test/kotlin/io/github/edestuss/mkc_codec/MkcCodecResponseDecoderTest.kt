package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MkcCodecResponseDecoderTest {
    @Test
    fun `decodes a standard response from an independently built wire frame`() {
        val expected = CodecTestFixtures.response(
            opcode = ResponseOpcode.Ok,
            version = 2u,
            reqId = 0xFEDCBA98u,
            route = "ECHO".encodeToByteArray(),
            payload = byteArrayOf(0, 0x7F, 0x80.toByte(), 0xFF.toByte()),
            options = listOf(
                CodecTestFixtures.option("session", "abc"),
                MkcOption("binary".encodeToByteArray(), byteArrayOf(0, 1, 0xFE.toByte())),
            ),
        )
        val bytes = CodecTestFixtures.responseFrame(expected)
        val source = ByteBuffer.wrap(bytes)
        val actual = assertNotNull(MkcCodec().decodeResponse(source))

        assertEquals(expected, actual)
        assertEquals(bytes.size, source.position())
        assertEquals(0, source.remaining())
    }

    @Test
    fun `every declared response opcode decodes`() {
        ResponseOpcode.values().forEachIndexed { index, opcode ->
            val response = CodecTestFixtures.response(
                opcode = opcode,
                reqId = (index + 1).toUInt(),
                route = byteArrayOf(),
                payload = byteArrayOf(index.toByte()),
                options = emptyList(),
            )
            val decoded = assertNotNull(
                MkcCodec().decodeResponse(ByteBuffer.wrap(CodecTestFixtures.responseFrame(response)))
            )
            assertEquals(response, decoded)
        }
    }

    @Test
    fun `all header positions big bytes orders body orders and option byte orders decode`() {
        val smallSelections = CodecTestFixtures.orderedSelections((1..5).toList(), 4)
        val permutations = CodecTestFixtures.permutations(listOf(1, 2, 3))
        val response = CodecTestFixtures.response(
            opcode = ResponseOpcode.ChannelMessage,
            version = 0xFDu,
            reqId = 0x89ABCDEFu,
            route = "ROOM/UPDATE".encodeToByteArray(),
            payload = byteArrayOf(0, 3, 0x80.toByte(), 0xFF.toByte()),
            options = listOf(
                CodecTestFixtures.option("id", "42"),
                CodecTestFixtures.option("role", "moderator"),
            ),
        )

        var cases = 0
        for (small in smallSelections) {
            for (big in permutations) {
                for (por in permutations) {
                    for (keyFirst in listOf(true, false)) {
                        val config = MkcFramerConfig(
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
                        val frame = CodecTestFixtures.responseFrame(response, config)
                        val decoded = assertNotNull(
                            MkcCodec(config).decodeResponse(ByteBuffer.wrap(frame)),
                            "config=$config",
                        )
                        assertEquals(response, decoded, "config=$config")
                        cases++
                    }
                }
            }
        }
        assertEquals(8_640, cases)
    }

    @Test
    fun `empty route options and payload decode`() {
        val expected = CodecTestFixtures.response(
            route = byteArrayOf(),
            payload = byteArrayOf(),
            options = emptyList()
        )
        val actual =
            MkcCodec().decodeResponse(ByteBuffer.wrap(CodecTestFixtures.responseFrame(expected)))
        assertEquals(expected, actual)
    }

    @Test
    fun `incomplete header returns null and does not consume source`() {
        val frame = CodecTestFixtures.responseFrame(CodecTestFixtures.response())
        for (length in 0 until MIN_HEADER_LEN) {
            val source = ByteBuffer.wrap(frame.copyOf(length))
            val position = source.position()
            assertNull(MkcCodec().decodeResponse(source), "length=$length")
            assertEquals(position, source.position(), "length=$length")
        }
    }

    @Test
    fun `incomplete body returns null and does not consume source`() {
        val frame = CodecTestFixtures.responseFrame(CodecTestFixtures.response())
        for (length in MIN_HEADER_LEN until frame.size) {
            val source = ByteBuffer.wrap(frame.copyOf(length))
            val position = source.position()
            assertNull(MkcCodec().decodeResponse(source), "length=$length")
            assertEquals(position, source.position(), "length=$length")
        }
    }

    @Test
    fun `decoder respects nonzero source position and leaves following bytes untouched`() {
        val expected = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(expected)
        val source = ByteBuffer.wrap(byteArrayOf(9, 8, 7) + frame + byteArrayOf(6, 5))
        source.position(3)
        val decoded = MkcCodec().decodeResponse(source)
        assertEquals(expected, decoded)
        assertEquals(3 + frame.size, source.position())
        assertEquals(2, source.remaining())
        assertEquals(6, source.get(source.position()).toInt())
    }

    @Test
    fun `decoder supports direct read only and little endian source buffers`() {
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)
        val direct = ByteBuffer.allocateDirect(frame.size)
        direct.put(frame).flip()
        direct.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(response, MkcCodec().decodeResponse(direct))
        assertEquals(ByteOrder.LITTLE_ENDIAN, direct.order())

        val readOnly = ByteBuffer.wrap(frame).asReadOnlyBuffer()
        assertEquals(response, MkcCodec().decodeResponse(readOnly))
    }

    @Test
    fun `unsupported response opcodes are rejected`() {
        listOf(0, 12, 255).forEach { opcode ->
            val frame = CodecTestFixtures.rawFrame(opcode = opcode)
            val error = assertFailsWith<MkcCodecException.InvalidFrame> {
                MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
            }
            assertTrue(error.message!!.contains("Unsupported response opcode"))
        }
    }

    @Test
    fun `zero options count with nonzero options length is invalid`() {
        val frame = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            reqId = 123u,
            optionsCount = 0,
            optionsLength = 6u,
            body = ByteArray(6),
        )
        val error = assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
        }
        assertEquals(123u, error.reqId)
    }

    @Test
    fun `nonzero options count with section shorter than minimum entry size is invalid`() {
        val frame = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            reqId = 123u,
            optionsCount = 1,
            optionsLength = 5u,
            body = ByteArray(5),
        )
        val error = assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
        }
        assertEquals(123u, error.reqId)
    }

    @Test
    fun `option with empty key or value is invalid`() {
        val malformedOptions = listOf(
            CodecTestFixtures.hex("00 00 00 01 76 FF"),
            CodecTestFixtures.hex("00 01 00 00 6B FF"),
        )
        malformedOptions.forEach { optionBody ->
            val frame = CodecTestFixtures.rawFrame(
                opcode = ResponseOpcode.Ok.wireValue.toInt(),
                optionsCount = 1,
                optionsLength = optionBody.size.toUInt(),
                body = optionBody,
            )
            assertFailsWith<MkcCodecException.InvalidFrame> {
                MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
            }
        }
    }

    @Test
    fun `option data exceeding its declared section is invalid`() {
        val malformed = CodecTestFixtures.hex("00 02 00 02 6B 76")
        val frame = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            optionsCount = 1,
            optionsLength = malformed.size.toUInt(),
            body = malformed,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `option section with trailing bytes is invalid`() {
        val malformed = CodecTestFixtures.hex("00 01 00 01 6B 76 FF")
        val frame = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            optionsCount = 1,
            optionsLength = malformed.size.toUInt(),
            body = malformed,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `missing prefix for a later declared option is invalid`() {
        // First record consumes 10 bytes. Two bytes remain, insufficient for option #2's prefix.
        val malformed = CodecTestFixtures.hex("00 01 00 05 6B 31 32 33 34 35 AA BB")
        val frame = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            optionsCount = 2,
            optionsLength = malformed.size.toUInt(),
            body = malformed,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `declared body larger than configured maximum throws MessageTooLarge`() {
        val config = MkcFramerConfig(maxMessageLength = 16)
        val frame = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            payloadLength = 17u,
            config = config,
        )
        assertFailsWith<MkcCodecException.MessageTooLarge> {
            MkcCodec(config).decodeResponse(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `unsigned wire lengths above signed Int range are rejected as too large`() {
        val config = MkcFramerConfig(maxMessageLength = 1024)
        val hugePayload = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            payloadLength = 0x80000000u,
            config = config,
        )
        val hugeOptions = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            optionsCount = 1,
            optionsLength = 0xFFFFFFFFu,
            config = config,
        )
        assertFailsWith<MkcCodecException.MessageTooLarge> {
            MkcCodec(config).decodeResponse(ByteBuffer.wrap(hugePayload))
        }
        assertFailsWith<MkcCodecException.MessageTooLarge> {
            MkcCodec(config).decodeResponse(ByteBuffer.wrap(hugeOptions))
        }
    }

    @Test
    fun `malformed frames do not advance source position`() {
        val malformed = CodecTestFixtures.rawFrame(opcode = 0)
        val source = ByteBuffer.wrap(byteArrayOf(11, 12) + malformed)
        source.position(2)
        val start = source.position()
        assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().decodeResponse(source) }
        assertEquals(start, source.position())
    }

    @Test
    fun `decoded arrays are copies and do not alias the input frame`() {
        val expected = CodecTestFixtures.response(
            route = byteArrayOf(1, 2),
            payload = byteArrayOf(3, 4, 5),
            options = listOf(MkcOption(byteArrayOf(6), byteArrayOf(7))),
        )
        val frame = CodecTestFixtures.responseFrame(expected)
        val decoded = assertNotNull(MkcCodec().decodeResponse(ByteBuffer.wrap(frame)))
        frame.fill(0)
        assertContentEquals(expected.route, decoded.route)
        assertContentEquals(expected.payload, decoded.payload)
        assertContentEquals(expected.options.single().key, decoded.options.single().key)
        assertContentEquals(expected.options.single().value, decoded.options.single().value)
    }
}
