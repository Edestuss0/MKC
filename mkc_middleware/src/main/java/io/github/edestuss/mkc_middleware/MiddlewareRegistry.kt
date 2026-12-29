package io.github.edestuss.mkc_middleware

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

class MiddlewareRegistry<T> {

    private data class Entry<T>(
        val id: Long,
        val value: T
    )

    @OptIn(ExperimentalAtomicApi::class)
    private val nextId = AtomicLong(1)
    private val entries = CopyOnWriteArrayList<Entry<T>>()

    @OptIn(ExperimentalAtomicApi::class)
    fun add(middleware: T): AutoCloseable {
        val entry = Entry(
            id = nextId.incrementAndFetch(),
            value = middleware
        )
        entries.add(entry)
        val closed = AtomicBoolean(false)
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) {
                entries.remove(entry)
            }
        }
    }

    fun snapshot(): List<T> = entries.map { it.value }

    fun clear() = entries.clear()
}