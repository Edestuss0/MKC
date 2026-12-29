<div align="center">

# MKC — Kotlin-клиент для MMA

**Kotlin-библиотека клиента бинарного протокола MMA поверх TCP и TLS.**

[English](README.md) · [Русский](README.ru.md)

</div>

MKC — Kotlin-библиотека клиента для приложений, которые взаимодействуют с
сервером [MMA](https://github.com/Edestuss0/MMA). Она предоставляет модели запросов и ответов,
бинарное фреймирование, управление TCP-соединениями, постоянные channel-соединения и необязательный
TLS-транспорт.

MMA **не является HTTP**. MKC передаёт бинарный протокол MMA напрямую поверх TCP. При включённом TLS
тот же протокол передаётся по защищённому TLS TCP-соединению; HTTP- или HTTPS-слоя запросов здесь
нет.

## Содержание

- [Возможности](#возможности)
- [Структура репозитория](#структура-репозитория)
- [Требования](#требования)
- [Подключение](#подключение)
- [Быстрый старт](#быстрый-старт)
- [Запросы и options](#запросы-и-options)
- [Постоянные каналы](#постоянные-каналы)
- [TLS](#tls)
- [Middleware](#middleware)
- [Конфигурация фреймера](#конфигурация-фреймера)
- [Конфигурация движка](#конфигурация-движка)
- [Изменение конфигурации во время работы](#изменение-конфигурации-во-время-работы)
- [Тестирование](#тестирование)

## Возможности

- Разделение Kotlin API на модули моделей, бинарного кодека и сетевого движка.
- Модели MMA Request/Response с типизированным доступом к options.
- Бинарное кодирование запросов и декодирование ответов.
- Потоковый декодер, обрабатывающий неполные TCP-чтения и несколько кадров в одном потоке.
- TCP-соединения для разовых запросов (`Once`) и долгоживущих channel-соединений.
- Сопоставление запросов и ответов по request ID.
- Повторное использование соединений для `Once` с ключом, учитывающим endpoint, proxy и TLS-режим.
- Необязательный TLS 1.2 и TLS 1.3 через Java/Android API `SSLContext`.
- Настраиваемые таймауты подключения, запроса, channel-handshake, простоя и TLS-handshake.
- Замена конфигурации фреймера клиента во время работы через `MkcEngine.changeConfig()`.
- Локальные JVM-тесты; loopback-сетевые тесты не требуют отдельного запущенного MMA-сервера.

Библиотека реализует клиентский транспорт и протокольное фреймирование. Она не предоставляет
MMA-сервер, политики аутентификации, прикладное шифрование, хранение данных, retry-политику
бизнес-операций или бизнес-логику приложения.

## Структура репозитория

| Путь                       | Назначение                                                                         |
|----------------------------|------------------------------------------------------------------------------------|
| `mkc_core/`                | Модели запросов/ответов, opcodes, значения options и типизированный доступ к ним   |
| `mkc_codec/`               | Бинарный encoder запросов, decoder ответов, stream decoder и конфигурация фреймера |
| `mkc_network/`             | `MkcEngine`, TCP/TLS-транспорт, разовые соединения и постоянные каналы             |
| `mkc_codec/src/test/`      | Тесты encoder, decoder, stream decoder и конфигурации                              |
| `mkc_network/src/test/`    | Сетевые/runtime-тесты с локальными loopback-пирами                                 |
| `.github/workflows/ci.yml` | Workflow тестов, сборки, lint и релизов по тегам                                   |

## Требования

Версии ниже соответствуют текущей конфигурации репозитория. Обновляй таблицу вместе с version
catalog и Android-конфигурацией.

| Компонент                        | Требование                                 |
|----------------------------------|--------------------------------------------|
| Android `minSdk`                 | API 25                                     |
| Android `compileSdk`             | API 37                                     |
| Android Gradle Plugin            | 9.5.3                                      |
| Gradle wrapper                   | 9.6.0                                      |
| Kotlin JVM plugin                | 2.2.10                                     |
| JDK для Gradle daemon            | 25 (`gradle/gradle-daemon-jvm.properties`) |
| Совместимость Java source/target | 11                                         |
| Coroutines Android               | 1.11.0                                     |

JDK 25 выбран как runtime Gradle в критериях daemon JVM репозитория. Совместимость с Java 11 —
целевая настройка библиотечных модулей; это разные параметры.

Android-приложение, использующее MKC, должно объявить доступ к Интернету в манифесте:

```xml

<uses-permission android:name="android.permission.INTERNET" />
```

## Подключение

### Подключение исходных модулей

Добавьте модули в `settings.gradle.kts` приложения:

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

Затем добавь зависимости в Android-модуль приложения:

```kotlin
dependencies {
    implementation("io.github.edestuss:mkc_core:v0.1.0")
    implementation("io.github.edestuss:mkc_network:v0.1.0")
}
```

### Использование GitHub Release

GitHub Release, создаваемый по тегу, содержит ZIP с Android AAR и двумя вспомогательными JVM JAR.
Перед ручным подключением бинарных файлов прочитай
раздел [Содержимое бинарного релиза](#содержимое-бинарного-релиза). ZIP релиза — это бинарный
bundle, а не публикация в Maven-репозитории.

## Быстрый старт

Пример отправляет один запрос `Once` на MMA-сервер по обычному TCP. На сервере должен быть
зарегистрирован соответствующий route, а конфигурация фреймера должна совпадать.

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

`MkcEngine.init()` проверяет конфигурацию и возвращает `Result<MkcEngine>`. `once()` —
suspend-функция, возвращающая `Result<Response>`. Когда владелец движка завершает работу, всегда
закрывай его; при закрытии движок закрывает управляемые им соединения.

## Запросы и options

`Request.create()` создаёт запрос с текущей версией протокола MMA (`MMA_VERSION`, сейчас `2`) и
переданными opcode, request ID, route, payload и options.

Поддерживаемые request opcodes:

| Opcode                         | Назначение                                   |
|--------------------------------|----------------------------------------------|
| `RequestOpcode.Once`           | Разовый запрос, ожидающий обычный ответ      |
| `RequestOpcode.ChannelConnect` | Установка постоянного channel-соединения     |
| `RequestOpcode.ChannelMessage` | Отправка сообщения через установленный канал |

Модели `Request` и `Response` предоставляют raw byte arrays для payload и route. Используй
`payloadString()` / `routeString()` у запросов и `payloadString()` у ответов, если данные являются
корректным UTF-8.

Options — бинарные пары ключ/значение. Модели предоставляют типизированные setters/getters для raw
bytes, UTF-8-строк, boolean, знаковых и беззнаковых целых чисел (8/16/32/64/128 бит), float и
double. Числа кодируются в big-endian. Setter заменяет существующую option с тем же ключом, а не
добавляет дубликат.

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

Ответ можно прочитать через типизированные методы, например `response.getOptionInt("result")` или
`response.getOptionString("status")`. Getters возвращают `null`, если ключ отсутствует или значение
имеет несовместимое представление/длину.

Для запросов `Once` класс `OnceConnection` назначает собственный request ID на каждое отправляемое
сообщение. Поэтому `reqId`, переданный в `Request.create()`, не сохраняется при вызове
`engine.once()`. Запросы handshake канала и сообщения канала сохраняют request ID из своих headers.

## Постоянные каналы

Канал — долгоживущее TCP-соединение, устанавливаемое через `RequestOpcode.ChannelConnect`. Route
должен быть зарезервированным `CHANNEL_CONNECT`, который ожидает MMA-сервер. При успешном handshake
возвращается `MkcChannel`.

До открытия канала зарегистрируй callback по route входящего response:

```kotlin
engine.registerChannelCallback("EVENT") { response ->
    println("Event: ${response.payloadString()}")
}.getOrThrow()
```

Затем создай соединение:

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

Отправка сообщения через полученный канал:

```kotlin
val message = Request.create(
    opcode = RequestOpcode.ChannelMessage,
    reqId = 101u,
    route = "SEND".encodeToByteArray(),
    payload = "hello".encodeToByteArray(),
)

channel.send(message).getOrThrow()
```

`MkcChannel.send()` принимает только `RequestOpcode.ChannelMessage`. Входящие channel responses
передаются callback, зарегистрированному для их route. Закрыть канал можно через `channel.close()`;
закрытие владеющего движка также закрывает все управляемые каналы.

Размер очереди канала и максимальное количество одновременно выполняемых callbacks настраиваются
через `MkcConfig`. Ограниченная очередь обеспечивает backpressure, но не является постоянным
хранилищем сообщений.

## TLS

TLS необязателен и по умолчанию отключён (`tlsByDefault = false`). Клиент поддерживает TLS 1.2 и TLS
1.3. MKC использует Java/Android `SSLContext`; передай корректно настроенный context, если
приложению нужен приватный CA или собственное trust store.

```kotlin
import io.github.edestuss.mkc_network.config.MkcTlsConfig

val config = MkcConfig(
    framerConfig = MkcFramerConfig(),
    tlsByDefault = true,
    tlsConfig = MkcTlsConfig(
        sslContext = sslContext, // Создай context с доверенными для приложения CA.
        enabledProtocols = listOf("TLSv1.3", "TLSv1.2"),
    ),
)
```

`sslContext` должен доверять цепочке сертификатов сервера. Не используй в production trust manager,
который принимает любые сертификаты. MKC включает проверку endpoint/hostname для TLS-сокетов. В JSSE
механизм идентификации endpoint называется `HTTPS`; это только механизм проверки имени хоста в Java
TLS и **не превращает** транспорт MMA в HTTP или HTTPS.

Если `tlsByDefault = false`, TLS всё равно можно включить для отдельного вызова через `tls = true` в
`once()` или `registerChannel()`. TLS-режим входит в ключ пула Once-соединений, поэтому обычное
TCP-соединение не переиспользуется как TLS-соединение и наоборот.

## Middleware

Middleware вынесен в отдельный JVM-модуль `mkc_middleware` и интегрирован в `MkcEngine`. Контракты
являются `suspend`, поэтому middleware может выполнять coroutine-based операции, например получать
токен из хранилища приложения. Middleware выполняются последовательно в порядке регистрации.
Каждый следующий элемент получает Request или Response, который вернул предыдущий элемент.

`RequestMiddleware` применяется и к `Once`, и к channel-запросам. Для канала он запускается при
первоначальном handshake `ChannelConnect`, а затем при каждом `ChannelMessage`. Pipeline
`ResponseMiddleware` сейчас применяется только к ответам, возвращаемым `MkcEngine.once()`. Он не
обрабатывает ответ handshake и входящие push-сообщения канала: они по-прежнему передаются через
`registerChannelCallback()`.

### Регистрация request middleware

```kotlin
import io.github.edestuss.mkc_middleware.request.RequestMiddleware

val authRegistration = engine.registerOnceRequestMiddleware(
    RequestMiddleware { context ->
        // context.host, context.port, context.tls, context.channelId,
        // context.opcode и context.requestId описывают текущую операцию.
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

Для постоянных каналов используй `registerChannelRequestMiddleware()`. В context будет
`channelId != null` как для handshake, так и для отправляемых сообщений. Middleware обязано
сохранять opcode, версию протокола и request ID. Для handshake также должен сохраняться
зарезервированный route `CHANNEL_CONNECT`.

### Регистрация response middleware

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

Response middleware может преобразовывать payload, options и route, но обязан сохранять response
opcode, версию протокола и request ID. Пример выше ничего не меняет — он показывает pass-through
реализацию; в теле можно разместить маппинг ответа или instrumentation.

### Порядок, ошибки и жизненный цикл

- Порядок выполнения совпадает с порядком регистрации. Middleware B получает результат middleware A.
- Исключение middleware прекращает pipeline и возвращается как failure из операции движка.
  CancellationException пробрасывается дальше и не превращается в обычную ошибку.
- После каждого шага проверяются opcode, версия протокола и request ID. Нарушивший контракт
  middleware отклоняется до отправки запроса или возврата ответа.
- Каждый метод регистрации возвращает `Result<AutoCloseable>`. Вызови `close()` на handle, чтобы
  удалить только соответствующий middleware. При закрытии движка все регистрации очищаются.
- Pipeline использует snapshot списка middleware. Изменение реестра не меняет pipeline, который уже
  выполняется.
- Middleware — код приложения: не блокируй coroutine thread, не записывай секреты в логи и не
  передавай credentials в незащищённых полях payload. Используй TLS и политику аутентификации
  приложения там, где это необходимо.

## Конфигурация фреймера

`MkcFramerConfig` описывает бинарный формат кадров MMA. Он должен соответствовать конфигурации
фреймера на стороне MMA-сервера. Конфигурация клиента по умолчанию:

| Параметр                     |     Значение по умолчанию |
|------------------------------|--------------------------:|
| Максимальная длина сообщения |         `10,000,000` байт |
| Длина заголовка              |                 `17` байт |
| Позиция opcode               |                       `1` |
| Позиция версии протокола     |                       `2` |
| Позиция длины route          |                       `3` |
| Позиция количества options   |                       `4` |
| Ключ option перед значением  |                    `true` |
| Порядок байтов request ID    |                       `3` |
| Порядок байтов длины options |                       `1` |
| Порядок байтов длины payload |                       `2` |
| Порядок секций тела          | route → options → payload |

Это настройки бинарного формата протокола, а не HTTP-заголовки. Не меняй их независимо на клиенте и
сервере.

## Конфигурация движка

В `MkcConfig` обязательно передать `framerConfig`. Остальные поля сейчас имеют следующие значения по
умолчанию:

| Параметр                          | Значение по умолчанию |
|-----------------------------------|----------------------:|
| `requestTimeout`                  |                 `10s` |
| `channelConnectTimeout`           |                  `5s` |
| `socketConnectTimeout`            |                  `5s` |
| `socketIdleTimeout`               |                  `5m` |
| `channelIdleTimeout`              |                 `10m` |
| `maxPendingRequestsPerConnection` |               `1,024` |
| `maxChannelHandlersInFlight`      |               `1,024` |
| `maxConnections`                  |                 `512` |
| `channelQueueCapacity`            |              `65,535` |
| `defaultProxy`                    |                `null` |
| `tlsByDefault`                    |               `false` |

Все таймауты должны быть конечными и положительными. Лимиты соединений, ожидающих запросов и
callback должны находиться в диапазоне от `1` до `65,535`; размер очереди канала — от `1` до
`1,048,576`. `MkcConfig.validate()` возвращает ошибку для некорректных значений.

## Изменение конфигурации во время работы

Движок предоставляет `changeConfig()` для замены конфигурации codec/framer во время работы:

```kotlin
engine.changeConfig(
    MkcFramerConfig(
        headerLength = 35u,
        // Остальные параметры layout также должны соответствовать серверу.
    )
)
```

Метод обновляет **только клиентский codec**. MKC не согласовывает новый формат с сервером
автоматически. Синхронизируй изменение с сервером и не допускай обмена кадрами, когда стороны
используют разные конфигурации. Stream decoder, который уже начал читать фрагментированный кадр,
должен завершить его с конфигурацией, с которой начал обработку этого кадра.

`MkcConfig` также управляет таймаутами запросов/подключений/простоя, максимальным количеством
соединений, числом ожидающих запросов в одном Once-соединении, параллелизмом channel callbacks,
размером очереди канала, proxy и настройками TLS по умолчанию. Вызови `MkcConfig.validate()` или
используй `MkcEngine.init()`, который проверяет конфигурацию перед созданием движка.

## Тестирование

Запуск JVM-тестов из корня репозитория:

```bash
./gradlew --no-daemon :mkc_core:test :mkc_codec:test :mkc_network:testDebugUnitTest
```

В Windows PowerShell:

```powershell
.\gradlew.bat :mkc_core:test :mkc_codec:test :mkc_network:testDebugUnitTest
```

Loopback-сетевые тесты используют локальные TCP/TLS-пиры и не требуют отдельно запущенного
MMA-сервера. Тесты в `src/androidTest`, если они добавлены, являются instrumentation-тестами и
требуют Android-устройство или эмулятор; JVM test task их не запускает.
