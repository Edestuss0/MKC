package io.github.edestuss.mkc_codec

import org.junit.Test
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MkcCodecMalformedFrameTest {
    @Test
    fun `request decoder rejects every unsupported opcode`() {
        val codec = MkcCodec()
        for (opcode in 0..255) {
            if (opcode in 1..3) continue
            val frame = CodecTestFixtures.rawFrame(opcode = opcode)
            assertFailsWith<MkcCodecException.InvalidFrame>("opcode=$opcode") {
                codec.decodeRequest(ByteBuffer.wrap(frame))
            }
        }
    }

    @Test
    fun `response decoder rejects unsupported opcodes`() {
        val codec = MkcCodec()
        val invalidOpcodes = listOf(0) + (12..255).toList()
        invalidOpcodes.forEach { opcode ->
            val frame = CodecTestFixtures.rawFrame(opcode = opcode)
            assertFailsWith<MkcCodecException.InvalidFrame>("opcode=$opcode") {
                codec.decodeResponse(ByteBuffer.wrap(frame))
            }
        }
    }

    @Test
    fun `response decoder rejects nonzero route length`() {
        val frame = CodecTestFixtures.rawFrame(
            opcode = 1,
            routeLength = 1,
        )
        val error = assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
        }
        assertTrue(error.message.orEmpty().contains("routeLength"))
    }

    @Test
    fun `oversized body is rejected immediately after header`() {
        val config = MkcFramerConfig(maxMessageLength = 8)
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            payloadLength = 9u,
            config = config,
        )
        assertFailsWith<MkcCodecException.MessageTooLarge> {
            MkcCodec(config).decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `zero options count requires zero options length`() {
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 0,
            optionsLength = 1u,
            body = byteArrayOf(0x7F),
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `options section must contain at least four prefix bytes per option`() {
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 1,
            optionsLength = 3u,
            body = byteArrayOf(0, 0, 0),
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `empty option key is rejected`() {
        val option = CodecTestFixtures.hex("00 00 00 01 76")
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 1,
            optionsLength = option.size.toUInt(),
            body = option,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `empty option value is rejected`() {
        val option = CodecTestFixtures.hex("00 01 00 00 6B")
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 1,
            optionsLength = option.size.toUInt(),
            body = option,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `option data shorter than declared lengths is rejected`() {
        val option = CodecTestFixtures.hex("00 01 00 02 6B")
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 1,
            optionsLength = option.size.toUInt(),
            body = option,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `declared options count cannot exceed actual entries`() {
        val option = CodecTestFixtures.optionBytes("k".encodeToByteArray(), "v".encodeToByteArray())
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 2,
            optionsLength = option.size.toUInt(),
            body = option,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `trailing bytes after declared options are rejected`() {
        val option = CodecTestFixtures.optionBytes("k".encodeToByteArray(), "v".encodeToByteArray())
        val bytes = option + byteArrayOf(0x55)
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 1,
            optionsLength = bytes.size.toUInt(),
            body = bytes,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `response options parser rejects malformed entries too`() {
        val option = CodecTestFixtures.hex("00 00 00 01 76")
        val frame = CodecTestFixtures.rawFrame(
            opcode = 1,
            optionsCount = 1,
            optionsLength = option.size.toUInt(),
            body = option,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeResponse(ByteBuffer.wrap(frame))
        }
    }

    @Test
    fun `incomplete option section returns null without consuming frame`() {
        val validOption = CodecTestFixtures.optionBytes("k".encodeToByteArray(), "v".encodeToByteArray())
        val complete = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsCount = 1,
            optionsLength = validOption.size.toUInt(),
            body = validOption,
        )
        val partial = ByteBuffer.wrap(complete.copyOf(complete.size - 1))
        val initialPosition = partial.position()

        assertNull(MkcCodec().decodeRequest(partial))
        assertEquals(initialPosition, partial.position())
    }

    @Test
    fun `malformed frame does not advance source position`() {
        val malformed = CodecTestFixtures.rawFrame(opcode = 77)
        val source = ByteBuffer.wrap(byteArrayOf(9, 9) + malformed)
        source.position(2)
        val initialPosition = source.position()

        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().decodeRequest(source)
        }
        assertEquals(initialPosition, source.position())
    }

    @Test
    fun `response header may not claim route bytes`() {
        val config = MkcFramerConfig()
        val headerOnly = CodecTestFixtures.rawFrame(
            opcode = 1,
            routeLength = 3,
            config = config,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec(config).decodeResponse(ByteBuffer.wrap(headerOnly))
        }
    }
}
