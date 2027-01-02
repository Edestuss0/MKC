# Журнал изменений

Все значимые изменения MKC документируются в этом файле. Изменения, ещё не вошедшие в тегированный
релиз, находятся в разделе «Неопубликованные изменения».

[English](CHANGELOG.md) · Русский

## [0.2.3] - [0.2.2]

### Добавлено

- Добавлена возможность выполнения запросов в Response Middlewareå

## [0.2.2] - [0.2.0]

### Добавлено

- Добавлены настройки maven

### Изменено

- Исправлена ошибка конфигурации в корневом build.gradle.kts

## [0.2.0] — [0.1.0]

### Добавлено

- Выделен отдельный JVM-модуль `mkc_middleware`.
- Добавлены suspend-контракты `RequestMiddleware` и `ResponseMiddleware` с контекстом endpoint,
  транспорта, channel, opcode и request ID.
- Добавлены последовательные request/response pipelines. Каждый middleware получает результат
  предыдущего элемента; после каждого шага проверяются opcode, версия протокола и request ID.
- Регистрации middleware возвращают `AutoCloseable`, позволяя снять конкретный middleware без
  очистки всего реестра.
- Добавлены тесты typed-options API в `mkc_core`: граничные значения целых чисел, floating point,
  boolean, UTF-8, владение raw bytes, некорректные данные и проверка диапазонов 128-битных чисел.
- Добавлен сетевой regression-тест: timeout вызывающего coroutine сохраняется как cancellation, а не
  превращается в обычный `Result.failure`; после отмены пул соединений остаётся работоспособным.
- Добавлены unit-тесты порядка регистрации, snapshot-изоляции, удаления middleware, контекста,
  защиты протокольных полей, обработки исключений и propagation отмены coroutine.
- Добавлены loopback integration-тесты для Once request/response middleware, ChannelConnect и
  ChannelMessage middleware, маршрутизации request ID handshake и ограничения параллелизма
  callbacks.

### Изменено

- Middleware-типы, registry, contexts и pipeline вынесены из `mkc_network` в `mkc_middleware`.
- Зависимости `mkc_core`, `mkc_codec` и `mkc_middleware` переведены в `api` там, где их типы
  используются публичным API зависимого модуля.
- Удалена неиспользуемая обратная test-зависимость `mkc_core → mkc_codec`; тесты codec приведены к
  единой версии JUnit 4.13.2, используемой остальными модулями.
- Release ZIP расширен: помимо network AAR, core JAR и codec JAR в него включён
  `mkc_middleware.jar`.
- CI запускает тесты `mkc_middleware`, публикует их отчёты и собирает JAR модуля.

### Исправлено

- Once request middleware запускается после того, как `OnceConnection` назначает фактический wire
  request ID. Контекст middleware и ID в отправленном TCP-кадре теперь совпадают.
- После завершения handshake channel-ответы с тем же request ID больше не отбрасываются как
  повторный handshake.
- Timeout самого Once-запроса отделён от отмены вызывающей coroutine: внешний timeout теперь
  пробрасывается как cancellation и не превращается в обычный `Result.failure`.
- Backpressure для channel callbacks применяется до создания callback-задач, а не внутри уже
  созданных coroutine, ожидающих semaphore.
- Middleware не может изменить зарезервированный route `CHANNEL_CONNECT` после первичной проверки.
- Реестр сокетов заменён на concurrent set, а закрытые соединения удаляют свои сокеты из него.

## [0.1.0] — 2026-12-26

Первый тегированный baseline-релиз. В него вошли возможности, реализованные в истории проекта до
тега `v0.1.0`.

### Добавлено

- Kotlin/JVM-модели MMA v2 для запросов, ответов, заголовков, opcodes, routes и бинарных options.
- Типизированный доступ к raw values, UTF-8-строкам, boolean, знаковым и беззнаковым целым числам
  8/16/32/64/128 бит, float и double. Числа сериализуются в big-endian.
- Бинарное кодирование Request, декодирование Response и stream decoder для фрагментированных
  TCP-чтений и нескольких кадров в одном входном буфере.
- Runtime-конфигурация framer с проверкой параметров и фиксацией layout для незавершённого
  фрагментированного response.
- Разовые TCP-запросы Once, назначение request ID на уровне соединения, сопоставление response,
  повторное использование соединений, таймауты запросов и лимиты pending-запросов/соединений.
- Постоянные channel-соединения с handshake, исходящими channel messages и route-based callbacks
  для входящих сообщений.
- Управление жизненным циклом engine и соединений, отмена операций, idle timeouts и dispatch
  callbacks.
- Необязательный TLS-транспорт через Java/Android `SSLContext`, TLS 1.2 и TLS 1.3, проверка цепочки
  сертификатов и hostname.
- Замена конфигурации client framer во время работы через `MkcEngine.changeConfig()`.
- JVM-тесты codec и network, включая локальные TCP/TLS loopback peers, а также GitHub Actions для
  сборки, тестирования, lint и релизов по тегам.
- Английская и русская документация, инструкции подключения и описание конфигурации.

### Примечания

- MKC передаёт бинарный протокол MMA напрямую поверх TCP, опционально защищённого TLS. Это не HTTP-
  и
  не HTTPS-клиент.

[0.2.3]: https://github.com/Edestuss0/MKC/compare/v0.2.2...v0.2.3
[0.2.2]: https://github.com/Edestuss0/MKC/compare/v0.2.0...v0.2.2
[0.2.0]: https://github.com/Edestuss0/MKC/compare/v0.1.0...v0.2.0