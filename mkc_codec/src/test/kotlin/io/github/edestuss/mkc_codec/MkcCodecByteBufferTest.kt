package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.request.Request
import org.junit.Test
import java.nio.BufferOverflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MkcCodecByteBufferTest {
    @org.junit.Test
    fun `heap and direct destination buffers produce identical frames`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val expected = codec.encodeRequest(request)

        val heap = ByteBuffer.allocate(expected.size + 8)
        heap.position(3)
        assertEquals(expected.size, codec.encodeRequest(request, heap))
        assertEquals(3 + expected.size, heap.position())

        val direct = ByteBuffer.allocateDirect(expected.size + 8)
        direct.position(3)
        assertEquals(expected.size, codec.encodeRequest(request, direct))
        assertEquals(3 + expected.size, direct.position())

        heap.position(3)
        val heapBytes = ByteArray(expected.size).also(heap::get)
        direct.position(3)
        val directBytes = ByteArray(expected.size).also(direct::get)
        assertContentEquals(expected, heapBytes)
        assertContentEquals(expected, directBytes)
    }

    @Test
    fun `response can be encoded into a direct buffer`() {
        val codec = MkcCodec()
        val response = CodecTestFixtures.response()
        val expected = codec.encodeResponse(response)
        val direct = ByteBuffer.allocateDirect(expected.size + 5)
        direct.position(5)

        codec.encodeResponse(response, direct)

        direct.position(5)
        val actual = ByteArray(expected.size).also(direct::get)
        assertContentEquals(expected, actual)
    }

    @Test
    fun `encoding respects little endian caller buffer order`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val expected = codec.encodeRequest(request)
        val destination = ByteBuffer.allocate(expected.size).order(ByteOrder.LITTLE_ENDIAN)

        codec.encodeRequest(request, destination)

        assertContentEquals(expected, destination.array())
    }

    @Test
    fun `destination position and content remain unchanged when buffer is too small`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val destination = ByteBuffer.allocate(128)
        repeat(destination.capacity()) { destination.put(0x5A.toByte()) }
        destination.position(7)
        destination.limit(7 + codec.encodeRequest(request).size - 1)
        val initialPosition = destination.position()
        val initialBytes = destination.array().copyOf()

        assertFailsWith<BufferOverflowException> {
            codec.encodeRequest(request, destination)
        }

        assertEquals(initialPosition, destination.position())
        assertContentEquals(initialBytes, destination.array())
    }

    @Test
    fun `read only destination is rejected`() {
        val destination = ByteBuffer.allocate(256).asReadOnlyBuffer()
        assertFailsWith<IllegalArgumentException> {
            MkcCodec().encodeRequest(CodecTestFixtures.request(), destination)
        }
    }

    @Test
    fun `decode supports direct read only and sliced sources`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)

        val direct = ByteBuffer.allocateDirect(frame.size)
        direct.put(frame).flip()
        assertEquals(request, codec.decodeRequest(direct))

        val readOnly = ByteBuffer.wrap(frame).asReadOnlyBuffer()
        assertEquals(request, codec.decodeRequest(readOnly))

        val backing = ByteBuffer.allocate(frame.size + 12)
        backing.position(6)
        backing.put(frame)
        backing.position(6)
        backing.limit(6 + frame.size)
        val slice = backing.slice()
        assertEquals(request, codec.decodeRequest(slice))
    }

    @Test
    fun `decode uses current source position and consumes exactly one frame`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)
        val source = ByteBuffer.wrap(byteArrayOf(0x55, 0x66) + frame + frame + byteArrayOf(0x77))
        source.position(2)
        source.limit(2 + frame.size * 2)

        assertEquals(request, codec.decodeRequest(source))
        assertEquals(2 + frame.size, source.position())
        assertEquals(request, codec.decodeRequest(source))
        assertEquals(2 + frame.size * 2, source.position())
        assertNull(codec.decodeRequest(source))
    }

    @Test
    fun `decode incomplete header or body does not advance source`() {
        val codec = MkcCodec()
        val requestFrame = codec.encodeRequest(CodecTestFixtures.request())

        for (length in 0 until requestFrame.size) {
            val source = ByteBuffer.wrap(requestFrame.copyOf(length))
            assertNull(codec.decodeRequest(source), "length=$length")
            assertEquals(0, source.position(), "length=$length")
        }
    }

    @Test
    fun `decodeRequests and decodeResponses drain complete frames only`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val requestFrame = codec.encodeRequest(request)
        val requestSource = ByteBuffer.wrap(requestFrame + requestFrame + requestFrame.copyOf(4))
        assertEquals(listOf(request, request), codec.decodeRequests(requestSource))
        assertEquals(2 * requestFrame.size, requestSource.position())

        val response = CodecTestFixtures.response()
        val responseFrame = codec.encodeResponse(response)
        val responseSource = ByteBuffer.wrap(responseFrame + responseFrame + responseFrame.copyOf(5))
        assertEquals(listOf(response, response), codec.decodeResponses(responseSource))
        assertEquals(2 * responseFrame.size, responseSource.position())
    }
}
