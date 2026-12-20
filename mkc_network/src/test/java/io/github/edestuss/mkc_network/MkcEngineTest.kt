package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.options.OptionsBuilder
import io.github.edestuss.mkc_core.request.ReservedRoutes
import io.github.edestuss.mkc_core.request.displayName
import io.github.edestuss.mkc_network.config.MkcTlsConfig
import io.github.edestuss.mkc_network.transport.connectTcpSocket
import io.github.edestuss.mkc_network.transport.connectTlsSocket
import io.github.edestuss.mkc_network.transport.openTcpSocket
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MkcEngineTest {

    @Test
    fun test() = runBlocking {
        val engine = MkcEngine.init(
            MkcConfig(
                requestTimeout = 5.seconds,
                socketConnectTimeout = 5.seconds,
                channelConnectTimeout = 5.seconds,
                framerConfig = MkcFramerConfig()
            )
        ).getOrThrow()
        val request = Request.create(
            RequestOpcode.Once,
            reqId = 2u,
            route = "TEST".toByteArray(),
            payload = "Pdsggsd".toByteArray(),
            options = OptionsBuilder().setOptionInt("POW", 12).setOptionBoolean("USER", true)
                .build()
        )
        var connect = false
        var send = false
        engine.registerChannelCallback("CONNECT") { response ->
            println("res1: ${response.payload.decodeToString()}");
            connect = true
        }
        engine.registerChannelCallback("SEND") { response ->
            println("res3: ${response.payload.decodeToString()}");
            send = true
        }

        val response = engine.once("127.0.0.1", 8080, request)
        print(response)

        val channel_request = Request.create(
            RequestOpcode.ChannelConnect,
            reqId = 3u,
            route = ReservedRoutes.ChannelConnect.displayName().toByteArray(),
            payload = "Pdsggsd".toByteArray(),
        )
        val channel_response = engine.registerChannel("127.0.0.1", 8080, channel_request)
        val send_request = Request.create(
            RequestOpcode.ChannelMessage,
            reqId = 3u,
            route = "SEND".toByteArray(),
            payload = "Pdsggsd".toByteArray(),
        )
        val change_request = Request.create(
            RequestOpcode.ChannelMessage,
            reqId = 4u,
            route = "CHANGE".toByteArray(),
            payload = "Pdsggsd".toByteArray(),
        )
        val channel = channel_response.getOrThrow().second
        channel.send(send_request)
        println("Channel result: ${channel_response.getOrNull()?.first}")
        println("Channel error: ${channel_response.exceptionOrNull()?.stackTraceToString()}")
        delay(1000.milliseconds)
        channel.send(change_request)
        delay(3.seconds)
        engine.changeConfig(MkcFramerConfig(headerLength = 35u))
        val request2 = Request.create(
            RequestOpcode.Once,
            reqId = 2u,
            route = "TEST".toByteArray(),
            payload = "Pdsggsd".toByteArray(),
        )
        val response2 = engine.once("127.0.0.1", 8080, request2)

        val raw = openTcpSocket(null)
        val conf = MkcTlsConfig()
        connectTcpSocket(raw, "tls-v1-2.badssl.com", 1012, 10.seconds).getOrThrow()
        val tls = connectTlsSocket(raw, "tls-v1-2.badssl.com", 1012, conf)

        assert(tls.isSuccess)
        assert(connect)
        assert(send)
        assert(request.payload.contentEquals(response.getOrThrow().payload))
        assert(request2.payload.contentEquals(response2.getOrThrow().payload))
        org.junit.Assert.assertTrue(
            "Channel registration failed: ${channel_response.exceptionOrNull()}",
            channel_response.isSuccess
        )

    }
}