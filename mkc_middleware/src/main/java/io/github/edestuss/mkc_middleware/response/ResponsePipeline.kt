package io.github.edestuss.mkc_middleware.response


import io.github.edestuss.mkc_core.commands.request.MMA_VERSION
import io.github.edestuss.mkc_core.commands.response.Response
import kotlin.coroutines.cancellation.CancellationException

suspend fun executeResponsePipeline(
    context: ResponseMiddlewareContext,
    middlewares: List<ResponseMiddleware>
): Result<Response> {
    val original = context.response
    var current = original

    middlewares.forEach { middleware ->
        current = try {
            middleware.intercept(context.copy(response = current))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }

        if (current.headers.opcode != original.headers.opcode) {
            return Result.failure(
                IllegalStateException(
                    "Middleware cannot change response opcode"
                )
            )
        }

        if (current.headers.version != MMA_VERSION.toUByte()) {
            return Result.failure(
                IllegalStateException(
                    "Middleware produced an invalid protocol version"
                )
            )
        }

        if (current.headers.reqId != context.requestId) {
            return Result.failure(
                IllegalStateException(
                    "Middleware cannot change request ID"
                )
            )
        }
    }

    return Result.success(current)

}