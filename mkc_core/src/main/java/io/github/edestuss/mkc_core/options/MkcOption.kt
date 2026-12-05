package io.github.edestuss.mkc_core.commands.options

class MkcOption(
    val key: ByteArray,
    val value: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is MkcOption &&
            key.contentEquals(other.key) && value.contentEquals(other.value))

    override fun hashCode(): Int =
        31 * key.contentHashCode() + value.contentHashCode()

    override fun toString(): String =
        "MkcOption(key=${key.contentToString()}, value=${value.contentToString()})"
}
