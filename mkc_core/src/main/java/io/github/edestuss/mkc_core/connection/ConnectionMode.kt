package io.github.edestuss.mkc_core.connection

enum class ConnectionMode {
    Raw, Channel, Once
}

fun ConnectionMode.canBeOnce(): Boolean {
    return (this == ConnectionMode.Once || this == ConnectionMode.Raw)
}