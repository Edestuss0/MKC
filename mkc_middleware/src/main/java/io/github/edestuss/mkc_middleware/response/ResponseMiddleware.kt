package io.github.edestuss.mkc_middleware.response

import io.github.edestuss.mkc_core.commands.response.Response

fun interface ResponseMiddleware {
    suspend fun intercept(context: ResponseMiddlewareContext): Response
}