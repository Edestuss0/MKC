package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestHeaders
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class MkcCodecPropertyTest {
    @Test
    fun `deterministic randomized requests and responses round trip`() {
        val random = Random(0x4D4B43)
        val orders = CodecTestFixtures.permutations(listOf(1, 2, 3))

        repeat(500) { iteration ->
            val headerLength = listOf(17, 18, 24, 64, 255).random(random)
            val validPositions = (1..(headerLength - RESERVED_SUFFIX)).shuffled(random).take(4)
            val big = orders.random(random)
            val por = orders.random(random)
            val config = MkcFramerConfig(
                maxMessageLength = 16 * 1024,
                headerLength = headerLength.toUByte(),
                opcodePos = validPositions[0].toUByte(),
                versionPos = validPositions[1].toUByte(),
                routeLengthPos = validPositions[2].toUByte(),
                optionsCountPos = validPositions[3].toUByte(),
                optionsKeyFirst = random.nextBoolean(),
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
            val codec = MkcCodec(config)
            val route = ByteArray(random.nextInt(0, 256)) { random.nextInt(0, 256).toByte() }
            val payload = ByteArray(random.nextInt(0, 1025)) { random.nextInt(0, 256).toByte() }
            val options = List(random.nextInt(0, 13)) { index ->
                MkcOption(
                    key = ByteArray(random.nextInt(1, 65)) { random.nextInt(0, 256).toByte() }
                        .also { if (it.isEmpty()) it[0] = index.toByte() },
                    value = ByteArray(random.nextInt(1, 65)) { random.nextInt(0, 256).toByte() },
                )
            }

            val request = Request.create(
                opcode = RequestOpcode.values().random(random),
                version = random.nextInt(0, 256).toUByte(),
                reqId = random.nextLong().toUInt(),
                route = route,
                payload = payload,
                options = options,
            )
            val requestFrame = codec.encodeRequest(request)
            val decodedRequest = assertNotNull(codec.decodeRequest(ByteBuffer.wrap(requestFrame)))
            assertEquals(request, decodedRequest, "request iteration=$iteration config=$config")

            val response = Response(
                headers = ResponseHeaders(
                    opcode = ResponseOpcode.values().random(random),
                    version = random.nextInt(0, 256).toUByte(),
                    reqId = random.nextLong().toUInt(),
                ),
                payload = payload,
                options = options,
            )
            val responseFrame = codec.encodeResponse(response)
            val decodedResponse = assertNotNull(codec.decodeResponse(ByteBuffer.wrap(responseFrame)))
            assertEquals(response, decodedResponse, "response iteration=$iteration config=$config")
        }
    }

    @Test
    fun `u16 option length prefixes are big endian at maximum value`() {
        val codec = MkcCodec(MkcFramerConfig(maxMessageLength = 140_000))
        val option = MkcOption(ByteArray(65_535) { 0x11 }, ByteArray(65_535) { 0x22 })
        val request = CodecTestFixtures.request(
            route = byteArrayOf(),
            payload = byteArrayOf(),
            options = listOf(option),
        )

        val frame = codec.encodeRequest(request)
        assertContentEquals(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()), frame.copyOfRange(17, 21))
    }

    @Test
    fun `encoder derives request lengths instead of trusting stale header metadata`() {
        val codec = MkcCodec()
        val base = CodecTestFixtures.request(
            route = "actual-route".encodeToByteArray(),
            payload = "actual-payload".encodeToByteArray(),
            options = listOf(MkcOption("key".encodeToByteArray(), "value".encodeToByteArray())),
        )
        val stale = Request(
            headers = RequestHeaders(
                opcode = base.headers.opcode,
                version = base.headers.version,
                reqId = base.headers.reqId,
                payloadLength = 0u,
                routeLength = 0u,
                optionsLength = 0u,
                optionsCount = 0u,
            ),
            payload = base.payload,
            route = base.route,
            options = base.options,
        )

        val decoded = codec.decodeRequest(ByteBuffer.wrap(codec.encodeRequest(stale)))
        assertEquals(base, decoded)
        assertEquals(base.payload.size.toUInt(), decoded?.headers?.payloadLength)
        assertEquals(base.route.size.toUByte(), decoded?.headers?.routeLength)
        assertEquals(base.options.size.toUByte(), decoded?.headers?.optionsCount)
    }

    @Test
    fun `extremely large declared section lengths do not overflow body size arithmetic`() {
        val frame = CodecTestFixtures.rawFrame(
            opcode = 2,
            optionsLength = UInt.MAX_VALUE,
            payloadLength = UInt.MAX_VALUE,
            body = byteArrayOf(),
        )
        assertFailsForLargeFrame(frame)
    }

    private fun assertFailsForLargeFrame(frame: ByteArray) {
        kotlin.test.assertFailsWith<MkcCodecException.MessageTooLarge> {
            MkcCodec().decodeRequest(ByteBuffer.wrap(frame))
        }
    }
}
