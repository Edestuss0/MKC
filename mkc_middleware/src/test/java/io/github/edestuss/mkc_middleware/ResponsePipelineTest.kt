package io.github.edestuss.mkc_middleware

import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_core.commands.response.ResponseHeaders
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_middleware.response.ResponseMiddleware
import io.github.edestuss.mkc_middleware.response.ResponseMiddlewareContext
import io.github.edestuss.mkc_middleware.response.executeResponsePipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class ResponsePipelineTest {
    private fun response(reqId: UInt = 41u): Response = Response(
        headers = ResponseHeaders(
            opcode = ResponseOpcode.Ok,
            version = MMA_VERSION.toUByte(),
            reqId = reqId,
        ),
        payload = byteArrayOf(1),
        route = "ECHO".encodeToByteArray(),
    )

    private fun context(response: Response = response()) = ResponseMiddlewareContext.build(
        response = response,
        address = InetSocketAddress("127.0.0.1", 8080),
        tls = true,
        channelId = null,
        execute = { _ -> Result.failure(IllegalArgumentException("X")) }
    )

    @Test
    fun middlewareRunsInOrderAndReceivesPreviousResult() = runBlocking {
        val calls = mutableListOf<String>()
        val middlewares = listOf(
            ResponseMiddleware { current ->
                calls += "first:${current.response.payload[0]}"
                current.response.copyPayload(current.response.payload + 2)
            },
            ResponseMiddleware { current ->
                calls += "second:${current.response.payload[1]}"
                current.response.copyPayload(current.response.payload + 3)
            },
        )

        val result = executeResponsePipeline(context(), middlewares).getOrThrow()

        assertEquals(listOf("first:1", "second:2"), calls)
        assertArrayEquals(byteArrayOf(1, 2, 3), result.payload)
    }

    @Test
    fun contextExposesEndpointTransportAndResponseMetadata() = runBlocking {
        var observed: ResponseMiddlewareContext? = null

        executeResponsePipeline(
            context(),
            listOf(ResponseMiddleware {
                observed = it
                it.response
            }),
        ).getOrThrow()

        assertEquals("127.0.0.1", observed?.host)
        assertEquals(8080, observed?.port)
        assertTrue(observed?.tls == true)
        assertEquals(null, observed?.channelId)
        assertEquals(ResponseOpcode.Ok, observed?.opcode)
        assertEquals(41u, observed?.requestId)
    }

    @Test
    fun pipelineRejectsOpcodeMutation() = runBlocking {
        val result = executeResponsePipeline(
            context(),
            listOf(ResponseMiddleware { current ->
                current.response.copyHeaders(
                    current.response.headers.copy(opcode = ResponseOpcode.BadRequest),
                )
            }),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("response opcode") == true)
    }

    @Test
    fun pipelineRejectsProtocolVersionMutation() = runBlocking {
        val result = executeResponsePipeline(
            context(),
            listOf(ResponseMiddleware { current ->
                current.response.copyHeaders(
                    current.response.headers.copy(version = (MMA_VERSION + 1).toUByte()),
                )
            }),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("protocol version") == true)
    }

    @Test
    fun pipelineRejectsRequestIdMutation() = runBlocking {
        val result = executeResponsePipeline(
            context(),
            listOf(ResponseMiddleware { current ->
                current.response.copyHeaders(
                    current.response.headers.copy(reqId = current.response.headers.reqId + 1u),
                )
            }),
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("request ID") == true)
    }

    @Test
    fun middlewareExceptionIsReturnedAsFailure() = runBlocking {
        val expected = IllegalArgumentException("bad response middleware")
        val result = executeResponsePipeline(
            context(),
            listOf(ResponseMiddleware { throw expected }),
        )
        assertSame(expected, result.exceptionOrNull())
    }

    @Test
    fun cancellationIsPropagatedInsteadOfConvertedToFailure() {
        val expected = CancellationException("cancel response pipeline")
        val actual = try {
            runBlocking {
                executeResponsePipeline(
                    context(),
                    listOf(ResponseMiddleware { throw expected }),
                )
            }
            null
        } catch (error: CancellationException) {
            error
        }
        assertSame(expected, actual)
    }

    private fun Response.copyPayload(payload: ByteArray) = Response(
        headers = headers,
        payload = payload,
        options = options,
        route = route,
    )

    private fun Response.copyHeaders(headers: ResponseHeaders) = Response(
        headers = headers,
        payload = payload,
        options = options,
        route = route,
    )
}
