package io.github.edestuss.mkc_codec

import io.github.edestuss.mkc_codec.config.BigBytesConfig
import io.github.edestuss.mkc_codec.config.PORConfig
import io.github.edestuss.mkc_core.commands.options.MkcOption
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MkcCodecPermutationTest {
    @Test
    fun `all valid header position big bytes body order and key value combinations round trip`() {
        val smallPositionSelections = CodecTestFixtures.orderedSelections((1..5).toList(), 4)
        val threeWayOrders = CodecTestFixtures.permutations(listOf(1, 2, 3))
        val keyOrders = listOf(true, false)

        assertEquals(120, smallPositionSelections.size)
        assertEquals(6, threeWayOrders.size)

        var combinations = 0
        for (small in smallPositionSelections) {
            for (big in threeWayOrders) {
                for (por in threeWayOrders) {
                    for (keyFirst in keyOrders) {
                        val config = MkcFramerConfig(
                            maxMessageLength = 4096,
                            headerLength = 17u,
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
                        assertTrue(config.validate().isSuccess)
                        val codec = MkcCodec(config)

                        val options = listOf(
                            MkcOption("alpha".encodeToByteArray(), byteArrayOf(0, 1, 2, 0xFF.toByte())),
                            MkcOption("βeta".encodeToByteArray(), "значение".encodeToByteArray()),
                        )
                        val request = Request.create(
                            opcode = RequestOpcode.ChannelMessage,
                            version = 0xFEu,
                            reqId = 0xFEDCBA98u,
                            route = "CHANNEL/SEND".encodeToByteArray(),
                            payload = byteArrayOf(0, 0x7F, 0x80.toByte(), 0xFF.toByte()),
                            options = options,
                        )
                        val decodedRequest = assertNotNull(
                            codec.decodeRequest(ByteBuffer.wrap(codec.encodeRequest(request)))
                        )
                        assertEquals(request, decodedRequest, "request config=$config")
                        assertEquals(request.route.size.toUByte(), decodedRequest.headers.routeLength)
                        assertEquals(request.payload.size.toUInt(), decodedRequest.headers.payloadLength)
                        assertEquals(options.size.toUByte(), decodedRequest.headers.optionsCount)

                        val response = Response(
                            headers = ResponseHeaders(ResponseOpcode.ChannelMessage, 0xFEu, 0xFEDCBA98u),
                            payload = byteArrayOf(9, 8, 7, 6),
                            options = options,
                        )
                        val decodedResponse = codec.decodeResponse(
                            ByteBuffer.wrap(codec.encodeResponse(response))
                        )
                        assertEquals(response, decodedResponse, "response config=$config")
                        combinations++
                    }
                }
            }
        }
        assertEquals(8_640, combinations)
    }

    @Test
    fun `all request opcodes encode and decode`() {
        val codec = MkcCodec()
        RequestOpcode.values().forEachIndexed { index, opcode ->
            val request = CodecTestFixtures.request(opcode = opcode, reqId = (index + 1).toUInt())
            assertEquals(request, codec.decodeRequest(ByteBuffer.wrap(codec.encodeRequest(request))))
        }
    }

    @Test
    fun `all response opcodes encode and decode`() {
        val codec = MkcCodec()
        ResponseOpcode.values().forEachIndexed { index, opcode ->
            val response = CodecTestFixtures.response(opcode = opcode, reqId = (index + 1).toUInt())
            assertEquals(response, codec.decodeResponse(ByteBuffer.wrap(codec.encodeResponse(response))))
        }
    }
}
