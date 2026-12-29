package io.github.edestuss.mkc_middleware.request


import io.github.edestuss.mkc_core.commands.request.Request

fun interface RequestMiddleware {
    suspend fun intercept(
        context: RequestMiddlewareContext
    ): Request
}