package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_core.commands.response.Response

typealias ChannelCallback = suspend (response: Response) -> Unit