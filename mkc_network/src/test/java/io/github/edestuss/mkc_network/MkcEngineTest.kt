package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.request.ReservedRoutes
import io.github.edestuss.mkc_core.request.displayName
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class MkcEngineTest {

    @Test
    fun test() = runBlocking {
        val engine = MkcEngine(
            MkcConfig(
                requestTimeout = 5000u,
                socketConnectTimeout = 5000u,
                channelConnectTimeout = 5000u,
                framerConfig = MkcFramerConfig()
            )
        )
        val request = Request.create(
            RequestOpcode.Once,
            version = 2u,
            reqId = 2u,
            route = "TEST".toByteArray(),
            payload = "Pdsggsd".toByteArray(),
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
            version = 2u,
            reqId = 3u,
            route = ReservedRoutes.ChannelConnect.displayName().toByteArray(),
            payload = "Pdsggsd".toByteArray(),
        )
        val channel_response = engine.registerChannel("127.0.0.1", 8080, channel_request)
        val send_request = Request.create(
            RequestOpcode.ChannelMessage,
            version = 2u,
            reqId = 3u,
            route = "SEND".toByteArray(),
            payload = "Pdsggsd".toByteArray(),
        )
        engine.sendToChannel(send_request, channel_response.getOrThrow().second)
        println("Channel result: ${channel_response.getOrNull()?.first}")
        println("Channel error: ${channel_response.exceptionOrNull()?.stackTraceToString()}")
        delay(1000.milliseconds)

        assert(connect)
        assert(send)
        assert(request.payload.contentEquals(response.getOrThrow().payload))
        org.junit.Assert.assertTrue(
            "Channel registration failed: ${channel_response.exceptionOrNull()}",
            channel_response.isSuccess
        )

    }
}