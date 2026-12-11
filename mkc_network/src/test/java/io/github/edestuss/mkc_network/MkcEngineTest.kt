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
                requestTimeout = 5000,
                socketConnectTimeout = 5000,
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
        println("Channel result: $channel_response")
        println("Channel error: ${channel_response.exceptionOrNull()?.stackTraceToString()}")

        assert(request.payload.contentEquals(response.getOrThrow().payload))
        org.junit.Assert.assertTrue(
            "Channel registration failed: ${channel_response.exceptionOrNull()}",
            channel_response.isSuccess
        )

    }
}