package io.github.edestuss.mkc_codec.config

data class PORConfig(
    val routeOrder: UByte = 1u,
    val optionsOrder: UByte = 2u,
    val payloadOrder: UByte = 3u,
) {
    fun validate(): Result<Unit> {
        val orders = listOf(routeOrder, optionsOrder, payloadOrder)
        if (orders.any { it !in 1u..3u }) {
            return Result.failure(
                IllegalArgumentException("Body-section orders must be in range 1..3")
            )
        }
        if (orders.toSet().size != orders.size) {
            return Result.failure(
                IllegalArgumentException("Body-section orders must be unique")
            )
        }
        return Result.success(Unit)
    }
}
