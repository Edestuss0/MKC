package io.github.edestuss.mkc_network.middleware

import io.github.edestuss.mkc_core.commands.response.Response

typealias ResponseMiddleware = (Response) -> Response