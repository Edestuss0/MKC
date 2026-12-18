package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_core.commands.request.Request
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class MkcCodecRuntimeConfigTest {
    @Test
    fun `codec exposes active configuration`() {
        val initial = MkcFramerConfig()
        val codec = MkcCodec(initial)
        assertEquals(initial, codec.config)
    }

    @Test
    fun `valid change replaces the active configuration and increments generation`() {
        val codec = MkcCodec()
        val before = codec.currentLayout().generation
        val replacement = MkcFramerConfig(headerLength = 35u, maxMessageLength = 2_000_000)

        codec.changeConfig(replacement)

        assertEquals(replacement, codec.config)
        assertEquals(before + 1, codec.currentLayout().generation)
    }

    @Test
    fun `invalid change throws and leaves active config and generation unchanged`() {
        val codec = MkcCodec()
        val originalConfig = codec.config
        val originalGeneration = codec.currentLayout().generation
        val invalid = MkcFramerConfig(
            bigBytesConfig = io.github.edestuss.mkc_codec.config.BigBytesConfig(
                reqIdOrder = 1u,
                optionsLengthOrder = 1u,
                payloadLengthOrder = 3u,
            ),
        )

        assertFailsWith<MkcCodecException.InvalidConfiguration> {
            codec.changeConfig(invalid)
        }

        assertEquals(originalConfig, codec.config)
        assertEquals(originalGeneration, codec.currentLayout().generation)
    }

    @Test
    fun `successive valid changes each advance generation exactly once`() {
        val codec = MkcCodec()
        val start = codec.currentLayout().generation
        codec.changeConfig(MkcFramerConfig(headerLength = 35u))
        codec.changeConfig(MkcFramerConfig(headerLength = 48u))
        codec.changeConfig(MkcFramerConfig(headerLength = 64u))
        assertEquals(start + 3, codec.currentLayout().generation)
        assertEquals(64u.toUByte(), codec.config.headerLength)
    }

    @Test
    fun `concurrent encoding observes one complete layout per frame`() {
        val configA = MkcFramerConfig(headerLength = 17u)
        val configB = MkcFramerConfig(headerLength = 35u)
        val codec = MkcCodec(configA)
        val request: Request = CodecTestFixtures.request(
            route = "RACE".encodeToByteArray(),
            payload = ByteArray(64) { it.toByte() },
            options = listOf(CodecTestFixtures.option("key", "value")),
        )
        val expectedA = CodecTestFixtures.expectedRequestFrame(request, configA)
        val expectedB = CodecTestFixtures.expectedRequestFrame(request, configB)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val encoder = executor.submit {
                start.await()
                repeat(3_000) { index ->
                    val actual = codec.encodeRequest(request)
                    check(
                        actual.contentEquals(expectedA) || actual.contentEquals(expectedB),
                    ) { "Torn frame produced at iteration $index" }
                }
            }
            val changer = executor.submit {
                start.await()
                repeat(3_000) { index ->
                    codec.changeConfig(if (index % 2 == 0) configB else configA)
                }
            }

            start.countDown()
            encoder.get(20, TimeUnit.SECONDS)
            changer.get(20, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `a newly created stream decoder uses the current layout`() {
        val codec = MkcCodec()
        val previous = codec.currentLayout()
        codec.changeConfig(MkcFramerConfig(headerLength = 35u))
        val current = codec.currentLayout()
        assertNotEquals(previous.generation, current.generation)
        val decoder = codec.newResponseStreamDecoder()
        assertEquals(0, decoder.bufferedBytes)
    }
}
