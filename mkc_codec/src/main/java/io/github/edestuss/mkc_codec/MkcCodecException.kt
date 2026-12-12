package io.github.edestuss.mkc_codec

sealed class MkcCodecException(
    message: String,
    val reqId: UInt? = null,
) : Exception(message) {
    class InvalidFrame(message: String, reqId: UInt? = null) : MkcCodecException(message, reqId)

    class MessageTooLarge(
        val messageLength: Long,
        reqId: UInt? = null,
    ) : MkcCodecException("Message body is too large: $messageLength bytes", reqId)

    class InvalidConfiguration(message: String) : MkcCodecException(message)

    class ConfigurationChanged(message: String) : MkcCodecException(message)
}
