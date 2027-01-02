# Changelog

All notable changes to MKC are documented here. The project follows a SemVer-like versioning
scheme; unreleased changes are listed separately from tagged releases.

[English](CHANGELOG.md) · [Русский](CHANGELOG.ru.md)

## [0.2.3] - [0.2.2]

### Added

- Added possibility of executing Once requests from Response's Middleware

## [0.2.2] - [0.2.0]

### Added

- Added the maven configuration

### Changed

- Fixed configuration bug in root build.gradle.kts

## [0.2.0] — [0.1.0]

### Added

- Introduced the standalone `mkc_middleware` JVM module.
- Added suspendable `RequestMiddleware` and `ResponseMiddleware` contracts with endpoint, transport,
  channel, opcode, and request-ID context.
- Added ordered request and response pipelines. Each middleware receives the result produced by the
  previous middleware; protocol opcode, version, and request ID are validated after every step.
- Added disposable middleware registrations (`AutoCloseable`) so callers can unregister individual
  middleware without clearing the entire registry.
- Added typed-options tests in `mkc_core` for integer boundaries, floating point, booleans, UTF-8,
  raw-byte ownership, malformed values, and 128-bit range validation.
- Added tests for middleware registration order, snapshots, removal, pipeline ordering, context
  metadata, invalid protocol mutations, exception conversion, and cancellation propagation.
- Added loopback integration coverage for Once request/response middleware, generated request IDs,
  caller-timeout cancellation, ChannelConnect and ChannelMessage middleware, handshake request-ID
  routing, reserved-route validation, and channel callback concurrency.

### Changed

- Moved middleware types, registry, contexts, and pipeline execution out of `mkc_network` into
  `mkc_middleware`.
- Exposed `mkc_core`, `mkc_codec`, and `mkc_middleware` as API dependencies of the modules whose
  public signatures use their types.
- Removed the unused reverse test dependency from `mkc_core` to `mkc_codec` and aligned codec tests
  on the JUnit 4.13.2 dependency already used by the rest of the project.
- Expanded the release bundle to contain `mkc_middleware.jar` alongside the network AAR, core JAR,
  and codec JAR.
- Added the middleware module test task and reports to CI.

### Fixed

- Run Once request middleware only after `OnceConnection` assigns the actual wire request ID, so the
  middleware context and the encoded request use the same ID.
- Keep post-handshake channel responses on the channel message path even when their request ID
  equals
  the channel handshake ID.
- Distinguish the connection's own response timeout from cancellation by the caller, so an outer
  timeout is propagated instead of being converted into an ordinary failed `Result`.
- Apply channel callback backpressure before creating callback jobs, rather than creating an
  unbounded number of jobs waiting on a semaphore.
- Revalidate the reserved `CHANNEL_CONNECT` route after request middleware has run.

## [0.1.0] - 2026-12-26

The first tagged baseline release included the following functionality, assembled in the repository
history before the `v0.1.0` tag.

### Added

- Kotlin/JVM core models for MMA v2 requests, responses, headers, opcodes, routes, and binary
  options.
- Typed option access for raw values, UTF-8 strings, booleans, signed and unsigned
  8/16/32/64/128-bit
  integers, floats, and doubles. Numeric values use big-endian byte order.
- Binary request encoding, response decoding, and a stream decoder supporting fragmented TCP reads
  and multiple frames in one input buffer.
- Runtime framer configuration with validation and preservation of the active frame layout while a
  fragmented response is being decoded.
- One-shot TCP requests, per-connection request-ID assignment, response correlation, connection
  reuse, request timeouts, and limits for pending requests and open connections.
- Persistent channel connections with a channel handshake, outbound channel messages, and
  route-based callbacks for incoming messages.
- Connection and engine lifecycle handling, cancellation paths, idle timeouts, and callback
  dispatch.
- Optional TLS transport using Java/Android `SSLContext`, supporting TLS 1.2 and TLS 1.3 with
  certificate-chain and hostname verification.
- Runtime replacement of the client framer configuration through `MkcEngine.changeConfig()`.
- JVM codec and network tests, including local TCP/TLS loopback peers, plus GitHub Actions build,
  test, lint, and tag-release automation.
- English and Russian project documentation, installation notes, and configuration references.

### Notes

- MKC implements the MMA binary protocol directly over TCP, optionally protected by TLS. It is not
  an HTTP or HTTPS client.

[0.2.3]: https://github.com/Edestuss0/MKC/compare/v0.2.2...v0.2.3
[0.2.2]: https://github.com/Edestuss0/MKC/compare/v0.2.0...v0.2.2
[0.2.0]: https://github.com/Edestuss0/MKC/compare/v0.1.0...v0.2.0
