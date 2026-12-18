package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MkcResponseStreamDecoderTest {
    @Test
    fun `every possible two chunk split reconstructs a response`() {
        val codec = MkcCodec()
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)

        for (split in 1 until frame.size) {
            val decoder = codec.newResponseStreamDecoder(initialCapacity = 1)
            assertTrue(decoder.feed(frame.copyOfRange(0, split)).isEmpty(), "split=$split")
            assertEquals(split, decoder.bufferedBytes, "split=$split")
            assertEquals(
                listOf(response),
                decoder.feed(frame.copyOfRange(split, frame.size)),
                "split=$split"
            )
            assertEquals(0, decoder.bufferedBytes, "split=$split")
        }
    }

    @Test
    fun `one byte at a time input is supported`() {
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)
        val decoder = MkcCodec().newResponseStreamDecoder(initialCapacity = 1)
        val output = mutableListOf<io.github.edestuss.mkc_core.commands.response.Response>()
        frame.forEach { output += decoder.feed(byteArrayOf(it)) }
        assertEquals(listOf(response), output)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `multiple concatenated frames are emitted in order`() {
        val responses = (1u..5u).map { id ->
            CodecTestFixtures.response(reqId = id, payload = byteArrayOf(id.toByte()))
        }
        val input = responses.map { CodecTestFixtures.responseFrame(it) }
            .fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        val decoder = MkcCodec().newResponseStreamDecoder(initialCapacity = 2)
        assertEquals(responses, decoder.feed(input))
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `complete frames are emitted and partial trailing frame is retained`() {
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)
        val partial = frame.copyOf(frame.size - 3)
        val decoder = MkcCodec().newResponseStreamDecoder()

        assertEquals(listOf(response), decoder.feed(frame + partial))
        assertEquals(partial.size, decoder.bufferedBytes)
        assertEquals(listOf(response), decoder.feed(frame.copyOfRange(frame.size - 3, frame.size)))
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `callback emission produces every decoded response`() {
        val responses = listOf(
            CodecTestFixtures.response(reqId = 1u),
            CodecTestFixtures.response(reqId = 2u),
        )
        val bytes = responses.map { CodecTestFixtures.responseFrame(it) }
            .fold(ByteArray(0)) { acc, frame -> acc + frame }
        val emitted = mutableListOf<io.github.edestuss.mkc_core.commands.response.Response>()
        val decoder = MkcCodec().newResponseStreamDecoder()
        decoder.feed(ByteBuffer.wrap(bytes), emitted::add)
        assertEquals(responses, emitted)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `direct ByteBuffer with nonzero position is consumed`() {
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)
        val input = ByteBuffer.allocateDirect(frame.size + 4)
        input.put(byteArrayOf(1, 2, 3, 4))
        input.put(frame)
        input.flip()
        input.position(4)
        val decoder = MkcCodec().newResponseStreamDecoder(initialCapacity = 2)

        assertEquals(listOf(response), decoder.feed(input))
        assertFalse(input.hasRemaining())
    }

    @Test
    fun `empty input does not affect buffered state`() {
        val decoder = MkcCodec().newResponseStreamDecoder()
        val frame = CodecTestFixtures.responseFrame(CodecTestFixtures.response())
        assertTrue(decoder.feed(frame.copyOf(5)).isEmpty())
        assertEquals(5, decoder.bufferedBytes)
        assertTrue(decoder.feed(ByteArray(0)).isEmpty())
        assertEquals(5, decoder.bufferedBytes)
    }

    @Test
    fun `reset discards a partial frame`() {
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)
        val decoder = MkcCodec().newResponseStreamDecoder()
        assertTrue(decoder.feed(frame.copyOf(8)).isEmpty())
        assertEquals(8, decoder.bufferedBytes)
        decoder.reset()
        assertEquals(0, decoder.bufferedBytes)
        assertEquals(listOf(response), decoder.feed(frame))
    }

    @Test
    fun `buffer grows when frame is larger than initial capacity`() {
        val config = MkcFramerConfig(maxMessageLength = 128 * 1024)
        val response = CodecTestFixtures.response(
            route = "BULK".encodeToByteArray(),
            payload = ByteArray(96 * 1024) { (it and 0xFF).toByte() },
            options = emptyList(),
        )
        val frame = CodecTestFixtures.responseFrame(response, config)
        val decoder = MkcCodec(config).newResponseStreamDecoder(initialCapacity = 8)
        assertEquals(listOf(response), decoder.feed(frame))
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `deterministic random fragmentation preserves multiple frames`() {
        val responses = (1u..4u).map { id ->
            CodecTestFixtures.response(reqId = id, payload = ByteArray(id.toInt()) { it.toByte() })
        }
        val joined = responses.map { CodecTestFixtures.responseFrame(it) }
            .fold(ByteArray(0)) { acc, frame -> acc + frame }
        val random = Random(0x4D4D41)
        val decoder = MkcCodec().newResponseStreamDecoder(initialCapacity = 3)
        val decoded = mutableListOf<io.github.edestuss.mkc_core.commands.response.Response>()
        var offset = 0
        while (offset < joined.size) {
            val count = random.nextInt(1, 9).coerceAtMost(joined.size - offset)
            decoded += decoder.feed(joined.copyOfRange(offset, offset + count))
            offset += count
        }
        assertEquals(responses, decoded)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `invalid initial capacity is rejected`() {
        val codec = MkcCodec()
        assertFailsWith<IllegalArgumentException> { codec.newResponseStreamDecoder(0) }
        assertFailsWith<IllegalArgumentException> { codec.newResponseStreamDecoder(-1) }
    }

    @Test
    fun `stream rejects a frame whose declared body exceeds configured maximum`() {
        val config = MkcFramerConfig(maxMessageLength = 16)
        val header = CodecTestFixtures.rawFrame(
            opcode = ResponseOpcode.Ok.wireValue.toInt(),
            payloadLength = 17u,
            config = config,
        )
        val decoder = MkcCodec(config).newResponseStreamDecoder(initialCapacity = 1)
        assertFailsWith<MkcCodecException.MessageTooLarge> { decoder.feed(header) }
    }

    @Test
    fun `recursive feed from emit callback is rejected`() {
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)
        val decoder = MkcCodec().newResponseStreamDecoder()
        assertFailsWith<IllegalStateException> {
            decoder.feed(ByteBuffer.wrap(frame)) {
                decoder.feed(ByteArray(0))
            }
        }
        assertEquals(0, decoder.bufferedBytes)
        // The rejected nested call must not permanently poison the decoder.
        assertEquals(listOf(response), decoder.feed(frame))
    }

    @Test
    fun `decoder can resume after an emit callback throws`() {
        val response = CodecTestFixtures.response()
        val frame = CodecTestFixtures.responseFrame(response)
        val decoder = MkcCodec().newResponseStreamDecoder()
        var emitted = 0

        assertFailsWith<IllegalStateException> {
            decoder.feed(ByteBuffer.wrap(frame + frame)) {
                emitted++
                throw IllegalStateException("test callback failure")
            }
        }

        assertEquals(1, emitted)
        assertEquals(listOf(response), decoder.feed(ByteArray(0)))
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `malformed buffered frame can be discarded with reset`() {
        val codec = MkcCodec()
        val decoder = codec.newResponseStreamDecoder()
        val malformed = CodecTestFixtures.rawFrame(opcode = 0)

        assertFailsWith<MkcCodecException.InvalidFrame> { decoder.feed(malformed) }
        assertTrue(decoder.bufferedBytes > 0)
        decoder.reset()
        assertEquals(0, decoder.bufferedBytes)

        val valid = CodecTestFixtures.response()
        assertEquals(listOf(valid), decoder.feed(CodecTestFixtures.responseFrame(valid)))
    }

    @Test
    fun `frame config is pinned until a fragmented frame is complete`() {
        val oldConfig = MkcFramerConfig(headerLength = 17u)
        val newConfig = MkcFramerConfig(headerLength = 35u)
        val codec = MkcCodec(oldConfig)
        val decoder = codec.newResponseStreamDecoder(initialCapacity = 4)
        val oldResponse =
            CodecTestFixtures.response(reqId = 11u, payload = "old".encodeToByteArray())
        val newResponse =
            CodecTestFixtures.response(reqId = 12u, payload = "new".encodeToByteArray())
        val oldFrame = CodecTestFixtures.responseFrame(oldResponse, oldConfig)
        val newFrame = CodecTestFixtures.responseFrame(newResponse, newConfig)

        val firstPart = oldFrame.copyOf(10)
        assertTrue(decoder.feed(firstPart).isEmpty())
        assertEquals(firstPart.size, decoder.bufferedBytes)

        codec.changeConfig(newConfig)
        val decoded = decoder.feed(oldFrame.copyOfRange(10, oldFrame.size) + newFrame)

        assertEquals(listOf(oldResponse, newResponse), decoded)
        assertEquals(0, decoder.bufferedBytes)
    }

    @Test
    fun `reset releases pinned old config and subsequent frame uses current config`() {
        val oldConfig = MkcFramerConfig(headerLength = 17u)
        val newConfig = MkcFramerConfig(headerLength = 35u)
        val codec = MkcCodec(oldConfig)
        val decoder = codec.newResponseStreamDecoder(initialCapacity = 4)
        val oldFrame =
            CodecTestFixtures.responseFrame(CodecTestFixtures.response(reqId = 1u), oldConfig)
        val newResponse = CodecTestFixtures.response(reqId = 2u)
        val newFrame = CodecTestFixtures.responseFrame(newResponse, newConfig)

        assertTrue(decoder.feed(oldFrame.copyOf(8)).isEmpty())
        codec.changeConfig(newConfig)
        decoder.reset()
        assertEquals(0, decoder.bufferedBytes)
        assertEquals(listOf(newResponse), decoder.feed(newFrame))
    }
}
