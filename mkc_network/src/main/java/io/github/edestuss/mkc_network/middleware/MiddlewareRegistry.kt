package io.github.edestuss.mkc_network.middleware

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

internal class MiddlewareRegistry<T> {

    private data class Entry<T>(
        val id: Long,
        val value: T
    )

    @OptIn(ExperimentalAtomicApi::class)
    private val nextId = AtomicLong(1)
    private val entries = CopyOnWriteArrayList<Entry<T>>()

    @OptIn(ExperimentalAtomicApi::class)
    fun add(middleware: T) {
        val entry = Entry(
            id = nextId.incrementAndFetch(),
            value = middleware
        )
        entries.add(entry)
    }

    fun snapshot(): List<T> = entries.map { it.value }
}