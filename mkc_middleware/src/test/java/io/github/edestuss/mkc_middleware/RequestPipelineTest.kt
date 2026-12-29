package io.github.edestuss.mkc_middleware

import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_middleware.request.RequestMiddleware
import io.github.edestuss.mkc_middleware.request.RequestMiddlewareContext
import io.github.edestuss.mkc_middleware.request.executeRequestPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class RequestPipelineTest {
    private fun request(reqId: UInt = 41u): Request = Request.create(
        opcode = RequestOpcode.Once,
        reqId = reqId,
        route = "ECHO".encodeToByteArray(),
        payload = byteArrayOf(1),
    )

    private fun context(request: Request = request()) = RequestMiddlewareContext.build(
        request = request,
        address = InetSocketAddress("127.0.0.1", 8080),
        tls = true,
        channelId = null,
    )

    @Test
    fun middlewareRunsInOrderAndReceivesPreviousResult() = runBlocking {
        val calls = mutableListOf<String>()
        val middlewares = listOf(
            RequestMiddleware { current ->
                calls += "first:${current.request.payload[0]}"
                current.request.copy(payload = current.request.payload + 2)
            },
            RequestMiddleware { current ->
                calls += "second:${current.request.payload[1]}"
                current.request.copy(payload = current.request.payload + 3)
            },
        )

        val result = executeRequestPipeline(context(), middlewares).getOrThrow()

        assertEquals(listOf("first:1", "second:2"), calls)
        assertArrayEquals(byteArrayOf(1, 2, 3), result.payload)
    }

    @Test
    fun contextExposesEndpointTransportAndRequestMetadata() = runBlocking {
        var observed: RequestMiddlewareContext? = null
        val middleware = RequestMiddleware {
            observed = it
            it.request
        }

        executeRequestPipeline(context(), listOf(middleware)).getOrThrow()

        assertEquals("127.0.0.1", observed?.host)
        assertEquals(8080, observed?.port)
        assertTrue(observed?.tls == true)
        assertEquals(null, observed?.channelId)
        assertEquals(RequestOpcode.Once, observed?.opcode)
        assertEquals(41u, observed?.requestId)
    }

    @Test
    fun pipelineRejectsOpcodeMutation() = runBlocking {
        val result = executeRequestPipeline(
            context(),
            listOf(RequestMiddleware { current ->
                current.request.copy(
                    headers = current.request.headers.copy(opcode = RequestOpcode.ChannelMessage),
                )
            }),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun pipelineRejectsProtocolVersionMutation() = runBlocking {
        val result = executeRequestPipeline(
            context(),
            listOf(RequestMiddleware { current ->
                current.request.copy(
                    headers = current.request.headers.copy(version = (MMA_VERSION + 1).toUByte()),
                )
            }),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("protocol version") == true)
    }

    @Test
    fun pipelineRejectsRequestIdMutation() = runBlocking {
        val result = executeRequestPipeline(
            context(),
            listOf(RequestMiddleware { current ->
                current.request.copy(
                    headers = current.request.headers.copy(reqId = current.request.headers.reqId + 1u),
                )
            }),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("request ID") == true)
    }

    @Test
    fun middlewareExceptionIsReturnedAsFailure() = runBlocking {
        val expected = IllegalArgumentException("bad middleware")

        val result = executeRequestPipeline(
            context(),
            listOf(RequestMiddleware { throw expected }),
        )

        assertSame(expected, result.exceptionOrNull())
    }

    @Test
    fun cancellationIsPropagatedInsteadOfConvertedToFailure() {
        val expected = CancellationException("cancel middleware pipeline")
        val actual = try {
            runBlocking {
                executeRequestPipeline(
                    context(),
                    listOf(RequestMiddleware { throw expected }),
                )
            }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(expected, actual)
    }
}
