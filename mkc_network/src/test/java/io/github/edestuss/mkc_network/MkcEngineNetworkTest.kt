package io.github.edestuss.mkc_network

import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_core.commands.response.ResponseOpcode
import io.github.edestuss.mkc_core.request.ReservedRoutes
import io.github.edestuss.mkc_core.request.displayName
import io.github.edestuss.mkc_network.config.MkcTlsConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MkcEngineNetworkTest {

    @Test
    fun onceRequestUsesARealLoopbackTcpSocket() = runBlocking {
        LocalMmaServer().use { server ->
            val engine = newEngine()
            try {
                val payload = "local-loopback-payload".encodeToByteArray()
                val request = request(RequestOpcode.Once, "ECHO", payload)

                val response = engine.once("127.0.0.1", server.port, request).getOrThrow()

                assertEquals(ResponseOpcode.Ok, response.headers.opcode)
                assertArrayEquals(payload, response.payload)
                assertArrayEquals("ECHO".encodeToByteArray(), response.route)
                assertEquals(1, server.acceptedConnectionCount)
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun sequentialOnceRequestsReuseTheSameTcpConnection() = runBlocking {
        LocalMmaServer().use { server ->
            val engine = newEngine()
            try {
                repeat(6) { index ->
                    val payload = "message-$index".encodeToByteArray()
                    val response = engine.once(
                        "127.0.0.1",
                        server.port,
                        request(RequestOpcode.Once, "ECHO", payload),
                    ).getOrThrow()
                    assertArrayEquals(payload, response.payload)
                }

                assertEquals(
                    "A healthy pooled connection should be reused",
                    1,
                    server.acceptedConnectionCount
                )
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun concurrentOnceRequestsAreMatchedToTheirOwnRequestIds() = runBlocking {
        val server = LocalMmaServer(requestHandler = { peer, socket, request ->
            val delayMs = if (request.payload.decodeToString().startsWith("slow")) 120L else 5L
            peer.scheduleReply(
                socket = socket,
                request = request,
                opcode = ResponseOpcode.Ok,
                route = request.route,
                payload = request.payload,
                delayMillis = delayMs,
            )
        })
        server.use {
            val engine = newEngine(maxPending = 64u)
            try {
                val payloads = (0 until 24).map { index ->
                    if (index == 0) "slow-first".encodeToByteArray()
                    else "fast-$index".encodeToByteArray()
                }

                val responses = payloads.map { payload ->
                    async(Dispatchers.IO) {
                        engine.once(
                            "127.0.0.1",
                            server.port,
                            request(RequestOpcode.Once, "PARALLEL", payload),
                        ).getOrThrow()
                    }
                }.awaitAll()

                assertEquals(payloads.size, responses.size)
                payloads.zip(responses).forEach { (expected, actual) ->
                    assertArrayEquals(expected, actual.payload)
                }
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun onceRequestTimeoutDoesNotPoisonThePooledConnection() = runBlocking {
        val server = LocalMmaServer(requestHandler = { peer, socket, request ->
            if (request.route.decodeToString() != "NO_REPLY") {
                peer.reply(
                    socket,
                    request,
                    ResponseOpcode.Ok,
                    request.route,
                    request.payload,
                    request.options,
                )
            }
        })
        server.use {
            val engine = newEngine(requestTimeout = 180.milliseconds)
            try {
                val timedOut = engine.once(
                    "127.0.0.1",
                    server.port,
                    request(RequestOpcode.Once, "NO_REPLY", byteArrayOf(1)),
                )

                assertTrue(timedOut.isFailure)
                assertTrue(timedOut.exceptionOrNull() is TimeoutException)

                val recovered = engine.once(
                    "127.0.0.1",
                    server.port,
                    request(RequestOpcode.Once, "AFTER_TIMEOUT", "still-works".encodeToByteArray()),
                ).getOrThrow()
                assertEquals("still-works", recovered.payload.decodeToString())
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun cancellingOnePendingRequestLeavesTheConnectionUsable() = runBlocking {
        val receivedHangingRequest = CountDownLatch(1)
        val server = LocalMmaServer(requestHandler = { peer, socket, request ->
            if (request.route.decodeToString() == "HANG") {
                receivedHangingRequest.countDown()
            } else {
                peer.reply(socket, request, ResponseOpcode.Ok, request.route, request.payload)
            }
        })
        server.use {
            val engine = newEngine(requestTimeout = 5.seconds)
            try {
                val pending = async(Dispatchers.IO) {
                    engine.once(
                        "127.0.0.1",
                        server.port,
                        request(RequestOpcode.Once, "HANG", byteArrayOf(9)),
                    )
                }

                assertTrue(withContext(Dispatchers.IO) {
                    receivedHangingRequest.await(2, TimeUnit.SECONDS)
                })
                pending.cancelAndJoin()

                val nextResponse = engine.once(
                    "127.0.0.1",
                    server.port,
                    request(RequestOpcode.Once, "AFTER_CANCEL", "alive".encodeToByteArray()),
                ).getOrThrow()
                assertEquals("alive", nextResponse.payload.decodeToString())
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun channelHandshakeAndIncomingMessageCallbackWorkOverLoopbackTcp() = runBlocking {
        LocalMmaServer().use { server ->
            val engine = newEngine()
            val incoming =
                CompletableDeferred<io.github.edestuss.mkc_core.commands.response.Response>()
            try {
                engine.registerChannelCallback("EVENT") { response ->
                    incoming.complete(response)
                }.getOrThrow()

                val connectRequest = request(
                    RequestOpcode.ChannelConnect,
                    ReservedRoutes.ChannelConnect.displayName(),
                    "open-channel".encodeToByteArray(),
                )
                val (connectResponse, channel) = engine.registerChannel(
                    "127.0.0.1",
                    server.port,
                    connectRequest,
                ).getOrThrow()

                try {
                    assertEquals(ResponseOpcode.ChannelConnected, connectResponse.headers.opcode)

                    channel.send(
                        request(
                            RequestOpcode.ChannelMessage,
                            "CLIENT_EVENT",
                            "channel-payload".encodeToByteArray(),
                            reqId = 900u,
                        ),
                    ).getOrThrow()

                    val callbackResponse = withTimeout(2.seconds) { incoming.await() }
                    assertEquals(ResponseOpcode.ChannelMessage, callbackResponse.headers.opcode)
                    assertEquals("EVENT", callbackResponse.route.decodeToString())
                    assertEquals("channel-payload", callbackResponse.payload.decodeToString())
                } finally {
                    channel.close()
                }
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun engineCloseUnblocksPendingOnceRequestAndIsIdempotent() = runBlocking {
        val receivedHangingRequest = CountDownLatch(1)
        val server = LocalMmaServer(requestHandler = { _, _, request ->
            if (request.route.decodeToString() == "HANG") {
                receivedHangingRequest.countDown()
            }
        })
        server.use {
            val engine = newEngine(requestTimeout = 10.seconds)
            val pending = async(Dispatchers.IO) {
                engine.once(
                    "127.0.0.1",
                    server.port,
                    request(RequestOpcode.Once, "HANG", byteArrayOf(1)),
                )
            }

            assertTrue(withContext(Dispatchers.IO) {
                receivedHangingRequest.await(2, TimeUnit.SECONDS)
            })

            engine.close()
            engine.close()

            val result = withTimeout(2.seconds) { pending.await() }
            assertTrue("Closing the engine must fail pending operations", result.isFailure)
            assertTrue(engine.isClosed)
            assertFalse(engine.isRunning)

            val afterClose = engine.once(
                "127.0.0.1",
                server.port,
                request(RequestOpcode.Once, "AFTER_CLOSE", byteArrayOf(2)),
            )
            assertTrue(afterClose.isFailure)
        }
    }

    @Test
    fun changeConfigAppliesToRequestsCreatedAfterTheChange() = runBlocking {
        LocalMmaServer().use { oldServer ->
            val nextConfig = MkcFramerConfig(headerLength = 35u)
            LocalMmaServer(initialConfig = nextConfig).use { newServer ->
                val engine = newEngine()
                try {
                    val first = engine.once(
                        "127.0.0.1",
                        oldServer.port,
                        request(RequestOpcode.Once, "OLD_LAYOUT", "old".encodeToByteArray()),
                    ).getOrThrow()
                    assertEquals("old", first.payload.decodeToString())

                    engine.changeConfig(nextConfig)

                    val second = engine.once(
                        "127.0.0.1",
                        newServer.port,
                        request(RequestOpcode.Once, "NEW_LAYOUT", "new".encodeToByteArray()),
                    ).getOrThrow()
                    assertEquals("new", second.payload.decodeToString())
                } finally {
                    engine.close()
                }
            }
        }
    }

    @Test
    fun streamDecoderKeepsTheOldLayoutForAFragmentedResponseDuringConfigChange() = runBlocking {
        val firstPartSent = CountDownLatch(1)
        val sendRemainder = CountDownLatch(1)
        val oldConfig = MkcFramerConfig()
        val nextConfig = MkcFramerConfig(headerLength = 35u)

        val server = LocalMmaServer(
            initialConfig = oldConfig,
            requestHandler = { peer, socket, request ->
                val response = io.github.edestuss.mkc_core.commands.response.Response(
                    headers = io.github.edestuss.mkc_core.commands.response.ResponseHeaders(
                        ResponseOpcode.Ok,
                        request.version,
                        request.reqId,
                    ),
                    payload = "fragmented-response".encodeToByteArray(),
                    route = request.route,
                )
                val frame = MmaTestWire.encodeResponse(response, request.config)
                val splitAt =
                    (frame.size / 2).coerceAtLeast(request.config.headerLength.toInt() + 1)
                peer.writeRaw(socket, frame.copyOfRange(0, splitAt))
                firstPartSent.countDown()
                if (!sendRemainder.await(3, TimeUnit.SECONDS)) {
                    throw IllegalStateException("Test did not release the second frame fragment")
                }
                peer.writeRaw(socket, frame.copyOfRange(splitAt, frame.size))
            },
        )

        server.use {
            val engine = newEngine(requestTimeout = 3.seconds)
            try {
                val pending = async(Dispatchers.IO) {
                    engine.once(
                        "127.0.0.1",
                        server.port,
                        request(RequestOpcode.Once, "FRAGMENT", byteArrayOf(7)),
                    )
                }

                assertTrue(withContext(Dispatchers.IO) {
                    firstPartSent.await(2, TimeUnit.SECONDS)
                })
                // Give the socket reader time to buffer the incomplete first fragment.
                delay(100.milliseconds)
                engine.changeConfig(nextConfig)
                sendRemainder.countDown()

                val response = withTimeout(3.seconds) { pending.await() }.getOrThrow()
                assertEquals("fragmented-response", response.payload.decodeToString())
            } finally {
                sendRemainder.countDown()
                engine.close()
            }
        }
    }

    @Test
    fun tlsEnabledOnceRequestWorksWithALocalTestCertificate() = runBlocking {
        val serverContext = TestTlsContexts.serverContext()
        val clientContext = TestTlsContexts.clientContext()
        val tlsServer = LocalMmaServer(
            serverSocketFactory = {
                serverContext.serverSocketFactory.createServerSocket(
                    0,
                    32,
                    InetAddress.getByName("127.0.0.1"),
                ) as ServerSocket
            },
        )
        tlsServer.use { server ->
            val engine = MkcEngine.init(
                MkcConfig(
                    framerConfig = MkcFramerConfig(),
                    requestTimeout = 2.seconds,
                    socketConnectTimeout = 1.seconds,
                    tlsConfig = MkcTlsConfig(sslContext = clientContext),
                ),
            ).getOrThrow()
            try {
                val response = engine.once(
                    "127.0.0.1",
                    server.port,
                    request(RequestOpcode.Once, "TLS_ECHO", "encrypted".encodeToByteArray()),
                    tls = true,
                ).getOrThrow()

                assertEquals("encrypted", response.payload.decodeToString())
                assertEquals(1, server.acceptedConnectionCount)
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun defaultTrustStoreRejectsTheSelfSignedLocalTestCertificate() = runBlocking {
        val serverContext = TestTlsContexts.serverContext()
        val tlsServer = LocalMmaServer(
            serverSocketFactory = {
                serverContext.serverSocketFactory.createServerSocket(
                    0,
                    32,
                    InetAddress.getByName("127.0.0.1"),
                ) as ServerSocket
            },
        )
        tlsServer.use { server ->
            val engine = newEngine()
            try {
                val result = engine.once(
                    "127.0.0.1",
                    server.port,
                    request(RequestOpcode.Once, "TLS_UNTRUSTED", byteArrayOf(1)),
                    tls = true,
                )
                assertTrue(result.isFailure)
            } finally {
                engine.close()
            }
        }
    }

    private fun newEngine(
        requestTimeout: kotlin.time.Duration = 2.seconds,
        maxPending: UInt = 32u,
    ): MkcEngine = MkcEngine.init(
        MkcConfig(
            framerConfig = MkcFramerConfig(),
            requestTimeout = requestTimeout,
            socketConnectTimeout = 1.seconds,
            channelConnectTimeout = 1.seconds,
            socketIdleTimeout = 30.seconds,
            channelIdleTimeout = 30.seconds,
            maxPendingRequestsPerConnection = maxPending,
            maxChannelHandlersInFlight = 4u,
            maxConnections = 8u,
            channelQueueCapacity = 32u,
        ),
    ).getOrThrow()

    private fun request(
        opcode: RequestOpcode,
        route: String,
        payload: ByteArray,
        reqId: UInt = 1u,
    ): Request = Request.create(
        opcode = opcode,
        reqId = reqId,
        route = route.encodeToByteArray(),
        payload = payload,
    )
}

private object TestTlsContexts {
    private const val STORE_PASSWORD = "mkc-test-only-password"

    fun serverContext(): SSLContext {
        val keyStore = KeyStore.getInstance("PKCS12")
        MkcEngineNetworkTest::class.java.getResourceAsStream("/mkc-test-server.p12")!!.use {
            keyStore.load(it, STORE_PASSWORD.toCharArray())
        }

        val keyManagers =
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore, STORE_PASSWORD.toCharArray())
            }

        return SSLContext.getInstance("TLS").apply {
            init(keyManagers.keyManagers, null, SecureRandom())
        }
    }

    fun clientContext(): SSLContext {
        val certificate = MkcEngineNetworkTest::class.java
            .getResourceAsStream("/mkc-test-server.crt")!!
            .use { CertificateFactory.getInstance("X.509").generateCertificate(it) }

        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("mkc-test-server", certificate)
        }
        val trustManagers = TrustManagerFactory.getInstance(
            TrustManagerFactory.getDefaultAlgorithm(),
        ).apply {
            init(trustStore)
        }

        return SSLContext.getInstance("TLS").apply {
            init(null, trustManagers.trustManagers, SecureRandom())
        }
    }
}

