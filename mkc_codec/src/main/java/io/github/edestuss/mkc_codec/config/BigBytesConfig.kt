package io.github.edestuss.mkc_codec.config

data class BigBytesConfig(
    val reqIdOrder: UByte = 1u,
    val optionsLengthOrder: UByte = 2u,
    val payloadLengthOrder: UByte = 3u,
) {
    fun validate(): Result<Unit> {
        val orders = listOf(reqIdOrder, optionsLengthOrder, payloadLengthOrder)
        if (orders.any { it !in 1u..3u }) {
            return Result.failure(
                IllegalArgumentException("Big-bytes orders must be in range 1..3")
            )
        }
        if (orders.toSet().size != orders.size) {
            return Result.failure(
                IllegalArgumentException("Big-bytes orders must be unique")
            )
        }
        return Result.success(Unit)
    }
}
