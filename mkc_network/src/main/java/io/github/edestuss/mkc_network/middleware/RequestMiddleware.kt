package io.github.edestuss.mkc_network.middleware

import io.github.edestuss.mkc_core.commands.request.Request

typealias RequestMiddleware = (Request) -> Request