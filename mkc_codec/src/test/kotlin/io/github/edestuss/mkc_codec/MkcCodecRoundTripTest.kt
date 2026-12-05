package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class MkcCodecRoundTripTest {
    @Test
    fun `request round trip preserves arbitrary binary content`() {
        val codec = MkcCodec()
        val request = Request.create(
            opcode = RequestOpcode.ChannelConnect,
            version = 255u,
            reqId = UInt.MAX_VALUE,
            route = byteArrayOf(0, 1, 2, 0x7F, 0x80.toByte(), 0xFF.toByte()),
            payload = ByteArray(4096) { (it * 31).toByte() },
            options = listOf(
                MkcOption(byteArrayOf(0, 0xFF.toByte()), byteArrayOf(1, 2, 3)),
                MkcOption("ключ".encodeToByteArray(), "значение".encodeToByteArray()),
            ),
        )

        val decoded = codec.decodeRequest(ByteBuffer.wrap(codec.encodeRequest(request)))

        assertEquals(request, decoded)
        assertEquals(UInt.MAX_VALUE, decoded?.headers?.reqId)
        assertEquals(255u, decoded?.headers?.version)
    }

    @Test
    fun `response round trip preserves arbitrary binary content and all headers`() {
        val codec = MkcCodec()
        val response = Response(
            headers = ResponseHeaders(
                opcode = ResponseOpcode.ChannelConnected,
                version = 0xFEu,
                reqId = UInt.MAX_VALUE,
            ),
            payload = byteArrayOf(0, 1, 2, 0x80.toByte(), 0xFF.toByte()),
            options = listOf(
                MkcOption("session".encodeToByteArray(), byteArrayOf(1, 2, 3, 4)),
            ),
        )

        val decoded = codec.decodeResponse(ByteBuffer.wrap(codec.encodeResponse(response)))

        assertEquals(response, decoded)
        assertEquals(UInt.MAX_VALUE, decoded?.headers?.reqId)
        assertEquals(ResponseOpcode.ChannelConnected, decoded?.headers?.opcode)
    }

    @Test
    fun `request and response are not equal when their content differs`() {
        val request = CodecTestFixtures.request()
        val changedRoute = CodecTestFixtures.request(route = "OTHER".encodeToByteArray())
        val changedPayload = CodecTestFixtures.request(payload = "different".encodeToByteArray())
        val changedOptions = CodecTestFixtures.request(
            options = listOf(MkcOption("x".encodeToByteArray(), "y".encodeToByteArray()))
        )

        assertNotEquals(request, changedRoute)
        assertNotEquals(request, changedPayload)
        assertNotEquals(request, changedOptions)
    }

    @Test
    fun `response equality compares payload and options by content`() {
        val first = CodecTestFixtures.response()
        val equal = CodecTestFixtures.response(
            payload = "world".encodeToByteArray(),
            options = CodecTestFixtures.sampleOptions.map {
                MkcOption(it.key.copyOf(), it.value.copyOf())
            },
        )
        val different = CodecTestFixtures.response(payload = "not world".encodeToByteArray())

        assertEquals(first, equal)
        assertNotEquals(first, different)
    }
}
