package io.github.edestuss.mkc_network.transport

import io.github.edestuss.mkc_network.config.MkcTlsConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.Socket
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket

internal suspend fun connectTlsSocket(
    socket: Socket,
    host: String,
    port: Int,
    config: MkcTlsConfig
): Result<SSLSocket> = withContext(Dispatchers.IO) {
    val context = config.sslContext ?: SSLContext.getDefault()

    val tlsSocket =
        context.socketFactory.createSocket(socket, host, port, true) as? SSLSocket ?: run {
            socket.close()
            return@withContext Result.failure(
                IOException(
                    "SSL provider did not create an SSLSocket"
                )
            )
        }

    try {
        tlsSocket.useClientMode = true
        val supportedProtocols = tlsSocket.supportedProtocols.toSet()
        val protocols = config.enabledProtocols.filter {
            it in supportedProtocols
        }
        if (protocols.isEmpty()) {
            throw SSLHandshakeException(
                "No configured TLS protocols are supported"
            )
        }
        tlsSocket.enabledProtocols = protocols.toTypedArray()

        val parameters = tlsSocket.sslParameters
        parameters.endpointIdentificationAlgorithm = "HTTPS"
        tlsSocket.sslParameters = parameters

        val handshakeJob = async(Dispatchers.IO) {
            tlsSocket.startHandshake()
        }

        runCatching {
            withTimeout(config.handshakeTimeout) {
                handshakeJob.await()
            }
        }.getOrElse {
            runCatching {
                tlsSocket.close()
            }
            handshakeJob.cancel()
            throw it
        }

        return@withContext Result.success(tlsSocket)
    } catch (e: Throwable) {
        runCatching {
            tlsSocket.close()
        }
        return@withContext Result.failure(e)
    }

}