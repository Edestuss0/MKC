package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class MkcCodecGoldenTest {
    @Test
    fun `default request encoding matches explicit wire fixture`() {
        val codec = MkcCodec()
        val request = Request.create(
            opcode = RequestOpcode.Once,
            version = 1u,
            reqId = 0x11223344u,
            route = "RTE".encodeToByteArray(),
            payload = "P".encodeToByteArray(),
            options = listOf(
                MkcOption("k".encodeToByteArray(), "v".encodeToByteArray()),
            ),
        )

        // Golden frame follows the Rust Framer's default field/section ordering.
        val expected = CodecTestFixtures.hex(
            "02 01 03 01 00 " +
                "11 22 33 44 " +
                "00 00 00 06 " +
                "00 00 00 01 " +
                "52 54 45 " +
                "00 01 00 01 6B 76 " +
                "50"
        )

        assertContentEquals(expected, codec.encodeRequest(request))
        val decoded = assertNotNull(codec.decodeRequest(ByteBuffer.wrap(expected)))
        assertEquals(request, decoded)
    }

    @Test
    fun `default response encoding matches explicit wire fixture`() {
        val codec = MkcCodec()
        val response = Response(
            headers = ResponseHeaders(ResponseOpcode.Ok, 1u, 0x11223344u),
            payload = "P".encodeToByteArray(),
            options = listOf(
                MkcOption("k".encodeToByteArray(), "v".encodeToByteArray()),
            ),
        )

        val expected = CodecTestFixtures.hex(
            "01 01 00 01 00 " +
                "11 22 33 44 " +
                "00 00 00 06 " +
                "00 00 00 01 " +
                "00 01 00 01 6B 76 " +
                "50"
        )

        assertContentEquals(expected, codec.encodeResponse(response))
        assertEquals(response, codec.decodeResponse(ByteBuffer.wrap(expected)))
    }

    @Test
    fun `non default body order and reversed option values match explicit wire fixture`() {
        val config = MkcFramerConfig(
            optionsKeyFirst = false,
            porConfig = io.github.edestuss.mkc_codec.config.PORConfig(
                routeOrder = 3u,
                optionsOrder = 1u,
                payloadOrder = 2u,
            ),
        )
        val codec = MkcCodec(config)
        val request = Request.create(
            opcode = RequestOpcode.Once,
            version = 1u,
            reqId = 1u,
            route = "R".encodeToByteArray(),
            payload = "P".encodeToByteArray(),
            options = listOf(MkcOption("K".encodeToByteArray(), "V".encodeToByteArray())),
        )
        val expected = CodecTestFixtures.hex(
            "02 01 01 01 00 " +
                "00 00 00 01 " +
                "00 00 00 06 " +
                "00 00 00 01 " +
                "00 01 00 01 56 4B " +
                "50 52"
        )

        assertContentEquals(expected, codec.encodeRequest(request))
        assertEquals(request, codec.decodeRequest(ByteBuffer.wrap(expected)))
    }

    @Test
    fun `header contains big endian lengths and request id in configured slots`() {
        val codec = MkcCodec()
        val request = Request.create(
            opcode = RequestOpcode.Once,
            version = 0xA5u,
            reqId = 0xFEDCBA98u,
            route = byteArrayOf(0x11, 0x22),
            payload = byteArrayOf(0x33, 0x44, 0x55),
            options = listOf(MkcOption(byteArrayOf(0x61), byteArrayOf(0x62, 0x63))),
        )

        val frame = codec.encodeRequest(request)
        assertContentEquals(byteArrayOf(0xFE.toByte(), 0xDC.toByte(), 0xBA.toByte(), 0x98.toByte()), frame.copyOfRange(5, 9))
        assertContentEquals(byteArrayOf(0, 0, 0, 7), frame.copyOfRange(9, 13))
        assertContentEquals(byteArrayOf(0, 0, 0, 3), frame.copyOfRange(13, 17))
    }
}
