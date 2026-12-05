package io.github.edestuss.mkc_codec

import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MkcCodecStreamTest {
    @Test
    fun `request stream decoder handles every possible two chunk split`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)

        for (split in 1 until frame.size) {
            val decoder = codec.newRequestStreamDecoder(initialCapacity = 1)
            val first = decoder.feed(frame.copyOfRange(0, split))
            assertTrue(first.isEmpty(), "first split=$split")
            assertEquals(split, decoder.bufferedBytes, "buffered split=$split")

            val second = decoder.feed(frame.copyOfRange(split, frame.size))
            assertEquals(listOf(request), second, "second split=$split")
            assertEquals(0, decoder.bufferedBytes, "remaining split=$split")
        }
    }

    @Test
    fun `response stream decoder handles every possible two chunk split`() {
        val codec = MkcCodec()
        val response = CodecTestFixtures.response()
        val frame = codec.encodeResponse(response)

        for (split in 1 until frame.size) {
            val decoder = codec.newResponseStreamDecoder(initialCapacity = 1)
            assertTrue(decoder.feed(frame.copyOfRange(0, split)).isEmpty(), "first split=$split")
            assertEquals(split, decoder.bufferedBytes)
            assertEquals(listOf(response), decoder.feed(frame.copyOfRange(split, frame.size)))
            assertEquals(0, decoder.bufferedBytes)
        }
    }

    @Test
    fun `request stream decoder accepts one byte at a time`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)
        val decoder = codec.newRequestStreamDecoder(initialCapacity = 1)
        val output = mutableListOf<io.github.edestuss.mkc_core.commands.request.Request>()

        frame.forEach { byte -> output += decoder.feed(byteArrayOf(byte)) }

        assertEquals(listOf(request), output)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `stream decoder emits multiple coalesced frames`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)
        val decoder = codec.newRequestStreamDecoder()

        val decoded = decoder.feed(frame + frame + frame)

        assertEquals(listOf(request, request, request), decoded)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `stream decoder emits complete frames and retains partial final frame`() {
        val codec = MkcCodec()
        val response = CodecTestFixtures.response()
        val frame = codec.encodeResponse(response)
        val decoder = codec.newResponseStreamDecoder()
        val partial = frame.copyOf(frame.size - 3)

        val decoded = decoder.feed(frame + partial)

        assertEquals(listOf(response), decoded)
        assertEquals(partial.size, decoder.bufferedBytes)
        assertEquals(listOf(response), decoder.feed(frame.copyOfRange(frame.size - 3, frame.size)))
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `stream decoder can use callback emission`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)
        val decoder = codec.newRequestStreamDecoder()
        val emitted = mutableListOf<io.github.edestuss.mkc_core.commands.request.Request>()

        decoder.feed(ByteBuffer.wrap(frame + frame), emitted::add)

        assertEquals(listOf(request, request), emitted)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `stream decoder consumes direct byte buffer input`() {
        val codec = MkcCodec()
        val response = CodecTestFixtures.response()
        val frame = codec.encodeResponse(response)
        val input = ByteBuffer.allocateDirect(frame.size + 4)
        input.put(byteArrayOf(1, 2, 3, 4))
        input.put(frame)
        input.flip()
        input.position(4)

        val decoder = codec.newResponseStreamDecoder(initialCapacity = 2)
        assertEquals(listOf(response), decoder.feed(input))
        assertFalse(input.hasRemaining())
    }

    @Test
    fun `reset discards a buffered partial frame`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)
        val decoder = codec.newRequestStreamDecoder()

        assertTrue(decoder.feed(frame.copyOf(8)).isEmpty())
        assertEquals(8, decoder.bufferedBytes)
        decoder.reset()
        assertEquals(0, decoder.bufferedBytes)
        assertEquals(listOf(request), decoder.feed(frame))
    }

    @Test
    fun `stream decoder grows for frames larger than its initial buffer`() {
        val config = MkcFramerConfig(maxMessageLength = 128 * 1024)
        val codec = MkcCodec(config)
        val request = CodecTestFixtures.request(
            route = "BULK".encodeToByteArray(),
            payload = ByteArray(96 * 1024) { (it and 0xFF).toByte() },
            options = emptyList(),
        )
        val frame = codec.encodeRequest(request)
        val decoder = codec.newRequestStreamDecoder(initialCapacity = 8)

        val decoded = decoder.feed(frame)

        assertEquals(1, decoded.size)
        assertEquals(request, decoded.single())
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `stream decoder handles deterministic random fragmentation`() {
        val codec = MkcCodec()
        val request = CodecTestFixtures.request()
        val frame = codec.encodeRequest(request)
        val joined = frame + frame + frame
        val random = Random(0x4D4D41)
        val decoder = codec.newRequestStreamDecoder(initialCapacity = 3)
        val decoded = mutableListOf<io.github.edestuss.mkc_core.commands.request.Request>()

        var offset = 0
        while (offset < joined.size) {
            val size = random.nextInt(1, 8).coerceAtMost(joined.size - offset)
            decoded += decoder.feed(joined.copyOfRange(offset, offset + size))
            offset += size
        }

        assertEquals(listOf(request, request, request), decoded)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `invalid initial stream decoder capacities are rejected`() {
        val codec = MkcCodec()
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            codec.newRequestStreamDecoder(initialCapacity = 0)
        }
    }

    @Test
    fun `stream decoder rejects a declared frame larger than configured maximum`() {
        val config = MkcFramerConfig(maxMessageLength = 16)
        val codec = MkcCodec(config)
        val frameHeaderOnly = CodecTestFixtures.rawFrame(
            opcode = 2,
            payloadLength = 17u,
            config = config,
        )
        val decoder = codec.newRequestStreamDecoder(initialCapacity = 1)

        kotlin.test.assertFailsWith<MkcCodecException.MessageTooLarge> {
            decoder.feed(frameHeaderOnly)
        }
    }

    @Test
    fun `a large coalesced stream is drained without treating total input as one frame`() {
        val codec = MkcCodec(MkcFramerConfig(maxMessageLength = 1024))
        val request = CodecTestFixtures.request(payload = ByteArray(256), options = emptyList())
        val frame = codec.encodeRequest(request)
        val count = 200
        val decoder = codec.newRequestStreamDecoder(initialCapacity = 32)

        val decoded = decoder.feed(ByteArray(count * frame.size).also { output ->
            repeat(count) { frame.copyInto(output, it * frame.size) }
        })

        assertEquals(count, decoded.size)
        assertTrue(decoded.all { it == request })
        assertEquals(0, decoder.bufferedBytes)
    }
}
