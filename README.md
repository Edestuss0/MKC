<div align="center">

# MKC — Kotlin Client for MMA

**A Kotlin client library for the MMA binary protocol over TCP and TLS.**

[English](README.md) · [Русский](README.ru.md)

</div>

MKC is a Kotlin client library for applications that communicate with
an [MMA](https://github.com/Edestuss0/MMA) server. It provides request/response models, binary
framing, TCP connection management, persistent channel connections, and optional TLS transport.

MMA is **not HTTP**. MKC sends the MMA binary protocol directly over TCP. When TLS is enabled, the
same protocol is carried over a TLS-protected TCP connection; no HTTP or HTTPS request layer is
involved.

## Contents

- [Capabilities](#capabilities)
- [Repository layout](#repository-layout)
- [Requirements](#requirements)
- [Installation](#installation)
- [Quick start](#quick-start)
- [Requests and options](#requests-and-options)
- [Persistent channels](#persistent-channels)
- [TLS](#tls)
- [Middleware](#middleware)
- [Framer configuration](#framer-configuration)
- [Engine configuration](#engine-configuration)
- [Runtime configuration changes](#runtime-configuration-changes)
- [Testing](#testing)

## Capabilities

- Kotlin API split into core models, binary codec, and network engine modules.
- MMA request and response models with typed option accessors.
- Binary request encoding and response decoding.
- Stream decoding that can process partial TCP reads and multiple frames from a stream.
- TCP connections for one-shot requests (`Once`) and long-lived channel connections.
- Request correlation using request IDs.
- Connection reuse for one-shot requests, keyed by endpoint, proxy, and TLS mode.
- Optional TLS 1.2 and TLS 1.3 through the Java/Android `SSLContext` APIs.
- Configurable connection, request, channel-handshake, idle, and TLS-handshake timeouts.
- Runtime replacement of the client framer configuration through `MkcEngine.changeConfig()`.
- Local JVM tests; the loopback network tests do not require a separate MMA server.

The library implements the client transport and protocol framing. It does not provide an MMA server,
authentication policy, application-level encryption, persistence, retry policy for business
operations, or application business logic.

## Repository layout

| Path                       | Purpose                                                                            |
|----------------------------|------------------------------------------------------------------------------------|
| `mkc_core/`                | Request/response models, opcodes, option values, and typed option accessors        |
| `mkc_codec/`               | Binary request encoder, response decoder, stream decoder, and framer configuration |
| `mkc_network/`             | `MkcEngine`, TCP/TLS transport, one-shot connections, and persistent channels      |
| `mkc_codec/src/test/`      | Encoder, decoder, stream decoder, and configuration tests                          |
| `mkc_network/src/test/`    | Network/runtime tests using local loopback peers                                   |
| `.github/workflows/ci.yml` | Unit-test, build, lint, and tag-release workflow                                   |

## Requirements

The versions below reflect the repository build configuration; update this table when the version
catalog or Android configuration changes.

| Component                        | Requirement                                |
|----------------------------------|--------------------------------------------|
| Android `minSdk`                 | API 25                                     |
| Android `compileSdk`             | API 37                                     |
| Android Gradle Plugin            | 9.5.3                                      |
| Gradle wrapper                   | 9.6.0                                      |
| Kotlin JVM plugin                | 2.2.10                                     |
| Gradle daemon JDK                | 25 (`gradle/gradle-daemon-jvm.properties`) |
| Java source/target compatibility | 11                                         |
| Coroutines Android               | 1.11.0                                     |

JDK 25 is the Gradle runtime selected by the repository's daemon JVM criteria. Java compatibility 11
is the target configured for the library modules; these settings describe different things.

Android applications using MKC must declare Internet access in their manifest:

```xml

<uses-permission android:name="android.permission.INTERNET" />
```

## Installation

### Include the source modules

The repository does not currently define Maven coordinates or publish MKC to Maven Central. For
development, include the three modules in the consuming Gradle build.

Add the modules to the application's `settings.gradle.kts`:

```kotlin
sourceControl {
    gitRepository(
        uri("https://github.com/Edestuss0/MKC.git")
    ) {
        producesModule("io.github.edestuss:mkc_network")
        producesModule("io.github.edestuss:mkc_core")
        producesModule("io.github.edestuss:mkc_codec")
    }
}
```

Then add the dependencies to the Android application module:

```kotlin
dependencies {
    implementation("io.github.edestuss:mkc_core:v0.1.0")
    implementation("io.github.edestuss:mkc_network:v0.1.0")
}
```

The core and codec dependencies are listed explicitly because their types are used by the public
network API (`Request`, `Response`, and `MkcFramerConfig`).

### Use a GitHub Release

A tag-triggered GitHub Release contains a ZIP with the Android AAR and the two companion JVM JARs.
See [Binary release contents](#binary-release-contents) before integrating these files manually. The
release ZIP is a binary bundle, not a Maven repository publication.

## Quick start

The following example sends a single `Once` request to an MMA server over plain TCP. The server must
have a matching route and compatible framer configuration.

```kotlin
import io.github.edestuss.mkc_codec.MkcFramerConfig
import io.github.edestuss.mkc_core.commands.request.Request
import io.github.edestuss.mkc_core.commands.request.RequestOpcode
import io.github.edestuss.mkc_network.MkcConfig
import io.github.edestuss.mkc_network.MkcEngine

suspend fun sendEchoRequest() {
    val engine = MkcEngine.init(
        MkcConfig(framerConfig = MkcFramerConfig())
    ).getOrThrow()

    try {
        val request = Request.create(
            opcode = RequestOpcode.Once,
            reqId = 1u,
            route = "echo".encodeToByteArray(),
            payload = "hello from MKC".encodeToByteArray(),
        )

        val response = engine.once(
            host = "127.0.0.1",
            port = 8080,
            request = request,
            tls = false,
        ).getOrThrow()

        println("Response: ${response.payloadString()}")
    } finally {
        engine.close()
    }
}
```

`MkcEngine.init()` validates the configuration and returns `Result<MkcEngine>`. `once()` is a
suspending function and returns `Result<Response>`. Always close the engine when its owner is
finished with it; closing the engine also closes its managed connections.

## Requests and options

`Request.create()` constructs a request with the current MMA protocol version (`MMA_VERSION`,
currently `2`) and the supplied opcode, request ID, route, payload, and options.

Supported request opcodes:

| Opcode                         | Purpose                                       |
|--------------------------------|-----------------------------------------------|
| `RequestOpcode.Once`           | A request that expects an ordinary response   |
| `RequestOpcode.ChannelConnect` | Establish a persistent channel connection     |
| `RequestOpcode.ChannelMessage` | Send a message through an established channel |

The `Request` and `Response` models expose raw payload and route byte arrays. Use
`payloadString()` / `routeString()` on requests and `payloadString()` on responses when the contents
are valid UTF-8.

Options are binary key/value pairs. The models provide typed setters and getters for raw bytes,
UTF-8 strings, booleans, signed and unsigned integers (8/16/32/64/128-bit), floats, and doubles.
Numeric values are encoded in big-endian byte order. A setter replaces an existing option with the
same key rather than appending a duplicate.

```kotlin
val request = Request.create(
    opcode = RequestOpcode.Once,
    reqId = 2u,
    route = "calculate".encodeToByteArray(),
    payload = byteArrayOf(),
).apply {
    setOptionInt("left", 20)
    setOptionInt("right", 22)
    setOptionString("format", "decimal")
}
```

The corresponding response can be read with typed accessors, for example
`response.getOptionInt("result")` or `response.getOptionString("status")`. Getters return `null`
when the key is absent or the stored value has an incompatible representation/length.

For `Once` requests, `OnceConnection` assigns its own per-connection request ID when the request is
sent. The `reqId` passed to `Request.create()` is therefore not preserved by `engine.once()`.
Channel handshake and channel-message requests retain the request ID supplied in their headers.

## Persistent channels

A channel is a long-lived TCP connection established with `RequestOpcode.ChannelConnect`. The route
must be the reserved `CHANNEL_CONNECT` route expected by the MMA server. A successful handshake
returns a `MkcChannel`.

Register callbacks by response route before opening the channel:

```kotlin
engine.registerChannelCallback("EVENT") { response ->
    println("Event: ${response.payloadString()}")
}.getOrThrow()
```

Then create the connection:

```kotlin
val connectRequest = Request.create(
    opcode = RequestOpcode.ChannelConnect,
    reqId = 100u,
    route = "CHANNEL_CONNECT".encodeToByteArray(),
)

val (handshakeResponse, channel) = engine.registerChannel(
    host = "127.0.0.1",
    port = 8080,
    request = connectRequest,
    tls = false,
).getOrThrow()
```

Send a message through the returned channel:

```kotlin
val message = Request.create(
    opcode = RequestOpcode.ChannelMessage,
    reqId = 101u,
    route = "SEND".encodeToByteArray(),
    payload = "hello".encodeToByteArray(),
)

channel.send(message).getOrThrow()
```

`MkcChannel.send()` accepts only `RequestOpcode.ChannelMessage`. Incoming channel responses are
dispatched to the callback registered for their route. Close a channel with `channel.close()` or
close the owning engine to close all managed channels.

The channel queue and maximum number of concurrently executing callbacks are configurable through
`MkcConfig`. A bounded queue provides backpressure; it is not durable message storage.

## TLS

TLS is optional and disabled by default (`tlsByDefault = false`). The client supports TLS 1.2 and
TLS 1.3. MKC uses a Java/Android `SSLContext`; provide a correctly configured context when the
application needs a private CA or custom trust store.

```kotlin
import io.github.edestuss.mkc_network.config.MkcTlsConfig

val config = MkcConfig(
    framerConfig = MkcFramerConfig(),
    tlsByDefault = true,
    tlsConfig = MkcTlsConfig(
        sslContext = sslContext, // Build this with the trust anchors your app accepts.
        enabledProtocols = listOf("TLSv1.3", "TLSv1.2"),
    ),
)
```

The `sslContext` must trust the server certificate chain. Do not use a trust manager that accepts
every certificate in production. MKC enables endpoint/hostname verification for TLS sockets. The
JSSE endpoint-identification algorithm is named `HTTPS`; this is only the Java TLS
hostname-verification mechanism and does **not** turn the MMA transport into HTTP or HTTPS.

When `tlsByDefault` is `false`, TLS can still be selected per call using `tls = true` on `once()` or
`registerChannel()`. The TLS mode is part of the one-shot connection-pool key, so a plain TCP
connection is not reused as a TLS connection or vice versa.

## Middleware

Middleware is provided by the `mkc_middleware` module and integrated by `MkcEngine`. The contracts
are suspendable, so a middleware can perform coroutine-based work such as reading a token from an
application store. Middleware executes sequentially in registration order. Each item receives the
request or response returned by the previous item.

`RequestMiddleware` is available for both `Once` requests and channel requests. The channel pipeline
runs for the initial `ChannelConnect` handshake and for every later `ChannelMessage`. The
`ResponseMiddleware` pipeline currently runs for responses returned by `MkcEngine.once()` only. It
does not process the channel handshake response or unsolicited incoming channel messages; those
messages continue to be delivered through `registerChannelCallback()`.

### Registering request middleware

```kotlin
import io.github.edestuss.mkc_middleware.request.RequestMiddleware

val authRegistration = engine.registerOnceRequestMiddleware(
    RequestMiddleware { context ->
        // context.host, context.port, context.tls, context.channelId,
        // context.opcode and context.requestId describe this operation.
        context.request.copy().apply {
            setOptionString("authorization", "Bearer $accessToken")
        }
    }
).getOrThrow()

try {
    val response = engine.once(host, port, request).getOrThrow()
} finally {
    authRegistration.close()
}
```

For persistent channels, register `RequestMiddleware` with
`registerChannelRequestMiddleware()`. The middleware receives a non-null `channelId` for both the
handshake and channel messages. It must preserve the opcode, protocol version, and request ID.
The channel handshake must also retain the reserved `CHANNEL_CONNECT` route.

### Registering response middleware

```kotlin
import io.github.edestuss.mkc_core.commands.response.Response
import io.github.edestuss.mkc_middleware.response.ResponseMiddleware

val responseRegistration = engine.registerOnceResponseMiddleware(
    ResponseMiddleware { context ->
        val current = context.response
        Response(
            headers = current.headers,
            payload = current.payload,
            options = current.options,
            route = current.route,
        )
    }
).getOrThrow()
```

A response middleware may transform payload, options, or route, but it must preserve response
opcode,
protocol version, and request ID. The example above is a pass-through middleware; replace the body
with the application's response mapping or instrumentation.

### Ordering, failures, and lifecycle

- Registration order is execution order. Middleware B receives the object returned by middleware A.
- A middleware exception stops that pipeline and is returned as a failed `Result` from the engine
  operation. Cancellation exceptions are rethrown and are not converted into ordinary failures.
- Opcode, protocol version, and request ID are validated after every middleware. A violating
  middleware is rejected before the request is written or the response is returned.
- Every registration call returns `Result<AutoCloseable>`. Call `close()` on the returned handle to
  unregister only that middleware. Registrations are also cleared when the engine closes.
- A pipeline uses a snapshot of the registered middleware list. Adding or removing middleware does
  not alter a pipeline that is already executing.
- Middleware is application code: do not block a coroutine thread, log secrets, or put credentials
  into unprotected payload fields. Use TLS and the application's authentication policy as required.

## Framer configuration

`MkcFramerConfig` describes the MMA binary frame layout. It must match the corresponding server-side
MMA framer configuration. The default client configuration is:

| Setting                   |                   Default |
|---------------------------|--------------------------:|
| Maximum message length    |        `10,000,000` bytes |
| Header length             |                `17` bytes |
| Opcode position           |                       `1` |
| Protocol version position |                       `2` |
| Route length position     |                       `3` |
| Options count position    |                       `4` |
| Options key before value  |                    `true` |
| Request ID byte order     |                       `3` |
| Options-length byte order |                       `1` |
| Payload-length byte order |                       `2` |
| Body section order        | route → options → payload |

These values are protocol-layout settings, not HTTP headers. Do not change them independently on the
client and server.

## Engine configuration

`MkcConfig` requires a `framerConfig`. The remaining fields currently use these defaults:

| Setting                           |  Default |
|-----------------------------------|---------:|
| `requestTimeout`                  |    `10s` |
| `channelConnectTimeout`           |     `5s` |
| `socketConnectTimeout`            |     `5s` |
| `socketIdleTimeout`               |     `5m` |
| `channelIdleTimeout`              |    `10m` |
| `maxPendingRequestsPerConnection` |  `1,024` |
| `maxChannelHandlersInFlight`      |  `1,024` |
| `maxConnections`                  |    `512` |
| `channelQueueCapacity`            | `65,535` |
| `defaultProxy`                    |   `null` |
| `tlsByDefault`                    |  `false` |

All configured timeouts must be finite and positive. The connection, pending-request, and callback
limits must be between `1` and `65,535`; channel queue capacity must be between `1` and `1,048,576`.
`MkcConfig.validate()` returns a failure for invalid settings.

## Runtime configuration changes

The engine exposes `changeConfig()` to replace the codec/framer configuration while the engine is
running:

```kotlin
engine.changeConfig(
    MkcFramerConfig(
        headerLength = 35u,
        // Set every other layout field to values compatible with the server.
    )
)
```

This updates the **client codec only**. MKC does not negotiate the new layout with the server.
Coordinate the change with the server and avoid changing layouts while peers are exchanging frames
under different configurations. A stream decoder that has already started reading a fragmented frame
must finish that frame using the layout with which it began.

`MkcConfig` also controls request/connect/idle timeouts, maximum connections, pending requests per
one-shot connection, channel callback concurrency, channel queue capacity, proxy configuration, and
TLS defaults. Call `MkcConfig.validate()` (or use `MkcEngine.init()`, which validates it) before
starting the engine.

## Testing

Run the JVM tests from the repository root:

```bash
./gradlew --no-daemon :mkc_core:test :mkc_codec:test :mkc_network:testDebugUnitTest
```

On Windows PowerShell:

```powershell
.\gradlew.bat :mkc_core:test :mkc_codec:test :mkc_network:testDebugUnitTest
```

The loopback network tests use local TCP/TLS peers and do not require a separately running MMA
server. `src/androidTest` tests, if added, are instrumentation tests and require an Android device
or emulator; the JVM test task does not run them.
