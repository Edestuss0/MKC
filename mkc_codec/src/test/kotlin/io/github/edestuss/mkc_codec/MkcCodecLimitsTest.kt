package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.response.Response
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MkcCodecLimitsTest {
    @Test
    fun `empty route payload and options are valid`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request(
            route = byteArrayOf(),
            payload = byteArrayOf(),
            options = emptyList(),
        )
        assertEquals(request, codec.decodeRequest(java.nio.ByteBuffer.wrap(codec.encodeRequest(request))))

        val response = CodecTestFixtures.response(
            payload = byteArrayOf(),
            options = emptyList(),
        )
        assertEquals(response, codec.decodeResponse(java.nio.ByteBuffer.wrap(codec.encodeResponse(response))))
    }

    @Test
    fun `maximum 255 byte route is accepted`() {
        val route = ByteArray(255) { it.toByte() }
        val request = CodecTestFixtures.request(route = route, payload = byteArrayOf(), options = emptyList())
        val codec = MkcCodec()
        val decoded = codec.decodeRequest(java.nio.ByteBuffer.wrap(codec.encodeRequest(request)))
        assertEquals(request, decoded)
        assertEquals(255u.toUByte(), decoded?.headers?.routeLength)
    }

    @Test
    fun `route longer than 255 bytes is rejected`() {
        val request = Request(
            headers = CodecTestFixtures.request().headers,
            payload = byteArrayOf(),
            route = ByteArray(256),
            options = emptyList(),
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().encodeRequest(request)
        }
    }

    @Test
    fun `maximum 255 options are accepted`() {
        val options = List(255) { index ->
            MkcOption("k$index".encodeToByteArray(), byteArrayOf(index.toByte()))
        }
        val request = CodecTestFixtures.request(route = byteArrayOf(), payload = byteArrayOf(), options = options)
        val codec = MkcCodec()
        val decoded = codec.decodeRequest(java.nio.ByteBuffer.wrap(codec.encodeRequest(request)))
        assertEquals(request, decoded)
        assertEquals(255, decoded?.options?.size)
    }

    @Test
    fun `more than 255 options are rejected`() {
        val options = List(256) { index ->
            MkcOption("k$index".encodeToByteArray(), byteArrayOf(1))
        }
        val request = Request(
            headers = CodecTestFixtures.request().headers,
            payload = byteArrayOf(),
            route = byteArrayOf(),
            options = options,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().encodeRequest(request)
        }

        val response = Response(
            headers = CodecTestFixtures.response().headers,
            payload = byteArrayOf(),
            options = options,
        )
        assertFailsWith<MkcCodecException.InvalidFrame> {
            MkcCodec().encodeResponse(response)
        }
    }

    @Test
    fun `65535 byte option keys and values are accepted`() {
        val option = MkcOption(ByteArray(65_535) { 0x11 }, ByteArray(65_535) { 0x22 })
        val request = CodecTestFixtures.request(route = byteArrayOf(), payload = byteArrayOf(), options = listOf(option))
        val codec = MkcCodec(MkcFramerConfig(maxMessageLength = 140_000))
        val decoded = codec.decodeRequest(java.nio.ByteBuffer.wrap(codec.encodeRequest(request)))
        assertEquals(request, decoded)
        assertEquals(65_535, decoded?.options?.single()?.key?.size)
        assertEquals(65_535, decoded?.options?.single()?.value?.size)
    }

    @Test
    fun `option key or value larger than 65535 bytes is rejected`() {
        val oversizedKey = MkcOption(ByteArray(65_536) { 1 }, byteArrayOf(2))
        val keyRequest = CodecTestFixtures.request(route = byteArrayOf(), payload = byteArrayOf(), options = listOf(oversizedKey))
        assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().encodeRequest(keyRequest) }

        val oversizedValue = MkcOption(byteArrayOf(1), ByteArray(65_536) { 2 })
        val valueRequest = CodecTestFixtures.request(route = byteArrayOf(), payload = byteArrayOf(), options = listOf(oversizedValue))
        assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().encodeRequest(valueRequest) }
    }

    @Test
    fun `empty option keys and values are rejected during encoding`() {
        val invalidOptions = listOf(
            MkcOption(byteArrayOf(), byteArrayOf(1)),
            MkcOption(byteArrayOf(1), byteArrayOf()),
        )
        invalidOptions.forEach { option ->
            val request = CodecTestFixtures.request(route = byteArrayOf(), payload = byteArrayOf(), options = listOf(option))
            assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().encodeRequest(request) }

            val response = CodecTestFixtures.response(payload = byteArrayOf(), options = listOf(option))
            assertFailsWith<MkcCodecException.InvalidFrame> { MkcCodec().encodeResponse(response) }
        }
    }

    @Test
    fun `body exactly at maximum length is accepted`() {
        val config = MkcFramerConfig(maxMessageLength = 10)
        val codec = MkcCodec(config)
        val request = CodecTestFixtures.request(
            route = byteArrayOf(1),
            payload = ByteArray(9),
            options = emptyList(),
        )
        val decoded = codec.decodeRequest(java.nio.ByteBuffer.wrap(codec.encodeRequest(request)))
        assertEquals(request, decoded)

        val response = CodecTestFixtures.response(payload = ByteArray(10), options = emptyList())
        assertEquals(response, codec.decodeResponse(java.nio.ByteBuffer.wrap(codec.encodeResponse(response))))
    }

    @Test
    fun `body one byte above maximum is rejected for request and response`() {
        val codec = MkcCodec(MkcFramerConfig(maxMessageLength = 10))
        val request = CodecTestFixtures.request(
            route = byteArrayOf(1),
            payload = ByteArray(10),
            options = emptyList(),
        )
        assertFailsWith<MkcCodecException.MessageTooLarge> { codec.encodeRequest(request) }

        val response = CodecTestFixtures.response(payload = ByteArray(11), options = emptyList())
        assertFailsWith<MkcCodecException.MessageTooLarge> { codec.encodeResponse(response) }
    }

    @Test
    fun `max body counts route options and payload together`() {
        val option = MkcOption(byteArrayOf(1), byteArrayOf(2)) // 4-byte prefix + 2 bytes = 6
        val config = MkcFramerConfig(maxMessageLength = 10)
        val codec = MkcCodec(config)
        val fits = CodecTestFixtures.request(
            route = byteArrayOf(1, 2),
            payload = byteArrayOf(3, 4),
            options = listOf(option),
        )
        assertEquals(10, codec.encodeRequest(fits).size - config.headerLength.toInt())

        val tooLarge = CodecTestFixtures.request(
            route = byteArrayOf(1, 2, 3),
            payload = byteArrayOf(4, 5),
            options = listOf(option),
        )
        assertFailsWith<MkcCodecException.MessageTooLarge> { codec.encodeRequest(tooLarge) }
    }

    @Test
    fun `request factory rejects route and option counts outside u8`() {
        assertFailsWith<IllegalArgumentException> {
            Request.create(
                opcode = io.github.edestuss.mkc_core.commands.request.RequestOpcode.Once,
                version = 1u,
                reqId = 1u,
                route = ByteArray(256),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            Request.create(
                opcode = io.github.edestuss.mkc_core.commands.request.RequestOpcode.Once,
                version = 1u,
                reqId = 1u,
                route = byteArrayOf(),
                options = List(256) { MkcOption(byteArrayOf(1), byteArrayOf(1)) },
            )
        }
    }

    @Test
    fun `option count and length in decoded header are derived from actual frame`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val decoded = codec.decodeRequest(java.nio.ByteBuffer.wrap(codec.encodeRequest(request)))!!
        assertEquals(request.route.size.toUByte(), decoded.headers.routeLength)
        assertEquals(request.options.size.toUByte(), decoded.headers.optionsCount)
        assertEquals(request.payload.size.toUInt(), decoded.headers.payloadLength)
        val optionsLength = request.options.sumOf { 4 + it.key.size + it.value.size }
        assertEquals(optionsLength.toUInt(), decoded.headers.optionsLength)
        assertTrue(decoded.headers.reqId == request.headers.reqId)
    }
}
